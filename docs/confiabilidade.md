# Confiabilidade e concorrência

Este guia explica o motivo de cada mecanismo, o comportamento em caso de falha e onde a implementação está coberta por testes.

## Transactional outbox

O problema de *dual write* ocorre quando a aplicação precisa gravar no banco e publicar no Kafka: se uma operação funcionar e a outra falhar, os sistemas discordam.

```mermaid
flowchart LR
    UseCase[Use case] --> Tx[Uma transação PostgreSQL]
    Tx --> Payment[(payments)]
    Tx --> Outbox[(outbox_events)]
    Outbox --> Relay[Outbox relay]
    Relay --> Kafka[(Kafka)]
```

O pagamento e seu evento são persistidos juntos. Um worker separado publica eventos pendentes. Se Kafka estiver indisponível, o registro permanece no banco para uma tentativa posterior.

Isso não cria uma transação atômica entre PostgreSQL e Kafka. Se Kafka aceitar o evento e o processo falhar antes de marcar a outbox como `PROCESSED`, uma nova tentativa pode publicar a mesma mensagem. É uma duplicata possível e esperada em uma entrega *at-least-once*.

## Claim, lock pessimista e `SKIP LOCKED`

O relay consulta eventos `PENDING` cujo horário de próxima tentativa chegou ou eventos `PROCESSING` cujo lease expirou. A consulta também impede que um evento posterior do mesmo agregado ultrapasse um predecessor ainda não processado.

```mermaid
sequenceDiagram
    participant R1 as Relay 1
    participant DB as PostgreSQL
    participant R2 as Relay 2

    R1->>DB: SELECT ... FOR UPDATE SKIP LOCKED
    DB-->>R1: Reserva evento A
    R2->>DB: Executa a mesma consulta
    DB-->>R2: Pula A, retorna outro evento disponível
```

- `FOR UPDATE` bloqueia as linhas selecionadas durante a transação de claim.
- `SKIP LOCKED` permite que outro relay pule essas linhas em vez de esperar por elas.
- O lock do banco é liberado quando a transação de claim termina; ele não fica mantido durante a chamada ao Kafka.

## Lease: reserva temporária com vencimento

Depois de selecionar o evento, o claim grava `status = PROCESSING` e `claim_expires_at = agora + duração do lease`. O lease não é um timer que muda o estado sozinho. Em um polling posterior, o SQL compara a data gravada com o horário atual; se ela venceu, o evento pode ser reclamado.

```mermaid
flowchart LR
    Pending[PENDING] -->|Claim transacional| Processing[PROCESSING<br/>claim_expires_at = agora + 90s]
    Processing -->|Publicação confirmada e banco atualizado| Done[PROCESSED]
    Processing -->|Expiração e novo polling| Reclaim[Elegível para novo claim]
    Reclaim --> Processing
    Processing -->|Tentativas da outbox esgotadas| Failed[FAILED]
```

O lease é um mecanismo de recuperação para uma reserva abandonada, por exemplo, se o processo cair. Ele não detecta se o relay antigo morreu e não o interrompe. Se o lease vencer enquanto aquele relay ainda está ativo, outro relay pode tentar publicar o evento; por isso, duplicatas são possíveis.

O relay envia grupos de agregados distintos em paralelo usando Java 21 Virtual Threads limitadas por um `Semaphore(maxConcurrency)`. Para não violar a ordem por pagamento, a consulta SQL garante no máximo um evento não-`PROCESSED` por `(aggregate_type, aggregate_id)` no lote, e o `OutboxRelayScheduler` agrupa os eventos por `aggregateType:aggregateId`, processando cada grupo sequencialmente (interrompendo o grupo se houver falha).

Configuração atual nos perfis `local` e `prod`: polling de `500 ms` (`OUTBOX_POLLING_INTERVAL_MS`), lote de `50` eventos (`OUTBOX_BATCH_SIZE`), concorrência máxima de `10` (`OUTBOX_MAX_CONCURRENCY`), timeout individual Kafka de `5s` (`OUTBOX_KAFKA_TIMEOUT_SECONDS`) e lease de `60s` (`OUTBOX_CLAIM_LEASE_SECONDS`). No pior caso de lote (`50 / 10 * 5s = 25s`), o tempo fica abaixo do lease de `60s`. Esses valores precisam ser reavaliados juntos se tamanho do lote, timeout ou paralelismo mudarem.

## Inbox e deduplicação

O `eventId` identifica uma mensagem de forma única. O consumidor tenta registrá-lo em `processed_events` antes de atualizar o pagamento. Se a chave já existe, a mensagem é reconhecida como duplicata e não reaplica a mudança.

O registro da inbox e a atualização do pagamento ficam na mesma transação. Assim:

- commit bem-sucedido: estado e chave de deduplicação persistem juntos;
- falha antes do commit: ambos são revertidos e o broker pode entregar novamente;
- mensagem duplicada: a inbox reconhece o ID e evita reaplicação.

Inbox não impede o broker de entregar duplicatas; impede que este serviço aplique repetidamente o mesmo evento identificado.

## Lock otimista em pagamentos

`@Version` adiciona uma versão ao registro do pagamento. Duas requisições podem ler a versão 4, mas, depois que uma grava e avança para 5, a outra não consegue salvar usando a versão 4. A operação concorrente falha com conflito em vez de sobrescrever silenciosamente o estado novo.

```mermaid
sequenceDiagram
    participant A as Operação A
    participant DB as PostgreSQL
    participant B as Operação B

    A->>DB: Lê Payment versão 4
    B->>DB: Lê Payment versão 4
    A->>DB: Salva usando versão 4
    DB-->>A: Sucesso, versão agora 5
    B->>DB: Tenta salvar usando versão 4
    DB-->>B: Conflito, nenhuma linha atualizada
```

O handler REST converte esse conflito para `409 Conflict` e recomenda recarregar o pagamento antes de tentar novamente. É diferente do lock pessimista: o otimista não reserva a linha durante a leitura; detecta a disputa na gravação.

## Retentativas: duas falhas diferentes

Há dois caminhos que não devem ser confundidos:

| Caminho              | O que falhou                                       | Recuperação automática                   | Estado/resultado final                                   |
| -------------------- | -------------------------------------------------- | ---------------------------------------- | -------------------------------------------------------- |
| Publicação da outbox | Relay não conseguiu publicar no Kafka              | Outbox agenda nova tentativa com backoff | Após o limite, evento fica `FAILED`; pode exigir redrive |
| Consumo de resultado | Consumer não conseguiu processar mensagem recebida | `@RetryableTopic` usa tópicos de retry   | Após tentativas, mensagem vai para o tópico `.dlt`       |

Na outbox, os perfis configuram 3 tentativas localmente e 5 em produção; cada falha agenda backoff exponencial (2, 4, 8 segundos, etc.) até o limite. No consumer, o código configura até 4 tentativas e backoff começando em 1 segundo, multiplicador 2 e máximo 10 segundos.

DLT significa *Dead Letter Topic*: preserva mensagens que esgotaram as tentativas do consumidor. Não é a mesma coisa que evento `FAILED` da outbox, e o redrive da outbox não reprocessa uma mensagem que já chegou à DLT.

## Idempotência da API

Na criação de pagamento, `Idempotency-Key` é escopada por cliente. Repetir a mesma chave e os mesmos dados retorna a intenção existente; reutilizar a chave com dados divergentes resulta em `409 Conflict`. Isso protege clientes que repetem uma chamada HTTP após timeout. É uma proteção distinta da inbox Kafka.

## Testes que demonstram os mecanismos

- [Teste de fluxo com PostgreSQL e Kafka](../src/test/java/com/pedroonietoo/pymt_srv_stream_payments/PaymentEventFlowIntegrationTest.java): claim, expiração e retomada do lease (`shouldReclaimOutboxEventAfterClaimLeaseExpires`), ordem por agregado, lock otimista e consumo/deduplicação.
- [Testes do scheduler e concorrência da outbox](../src/test/java/com/pedroonietoo/pymt_srv_stream_payments/infrastructure/adapters/out/messaging/OutboxRelaySchedulerTest.java) e [Testes de claim](../src/test/java/com/pedroonietoo/pymt_srv_stream_payments/infrastructure/adapters/out/persistence/outbox/OutboxClaimServiceTest.java): concorrência limitada, parada em falha por agregado e expiração de lease.
- [Testes do caso de uso de resultado](../src/test/java/com/pedroonietoo/pymt_srv_stream_payments/application/usecases/ApplyPaymentStatusServiceTest.java): evento duplicado, evento não suportado e falha que permite retry.
- [Teste da entidade de outbox](../src/test/java/com/pedroonietoo/pymt_srv_stream_payments/infrastructure/adapters/out/persistence/outbox/OutboxEventJpaEntityTest.java): claim, liberação do claim após falha de publicação, limite de tentativas e redrive.
- [Testes do redrive operacional](../src/test/java/com/pedroonietoo/pymt_srv_stream_payments/infrastructure/adapters/in/ops/OutboxRedriveControllerTest.java): token válido (`204`), ausente (`401`) e inválido (`401`).

Veja [Testes e performance](testes-e-performance.md) para comandos e limites de validação.

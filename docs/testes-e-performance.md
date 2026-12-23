# Testes e performance

## Pirâmide de validação existente

O projeto combina testes unitários de domínio/casos de uso e testes de integração com PostgreSQL e Kafka em containers.

```mermaid
flowchart BT
    Unit[Unitários<br/>regras, casos de uso, entidades]
    Integration[Integração<br/>PostgreSQL + Kafka via Testcontainers]
    Load[Carga HTTP<br/>k6 contra ambiente local]
    Unit --> Integration --> Load
```

Cada nível responde a uma pergunta diferente:

- **Unitários:** as regras de domínio e casos de uso se comportam como esperado?
- **Integração:** transações, constraints, claims concorrentes, inbox e integração Kafka funcionam juntos?
- **Carga:** como API e infraestrutura respondem a uma taxa concorrente de chamadas HTTP?

## Executar testes

```bash
./mvnw test
```

Os testes de integração que usam Testcontainers precisam de Docker disponível. Para executar o ciclo de verificação Maven e gerar o relatório JaCoCo:

```bash
./mvnw verify
```

Relatório de cobertura: `target/site/jacoco/`. O `pom.xml` executa `jacoco:check` na fase `verify` exigindo cobertura mínima de 90% (`LINE`).

Os testes de fluxo e contrato relevantes incluem:

- `shouldReclaimOutboxEventAfterClaimLeaseExpires`: garante que um segundo claim imediato não recebe o evento já reservado e comprova a retomada após o vencimento do `claim_expires_at`.
- `OutboxRelaySchedulerTest` e `OutboxClaimServiceTest`: validam concorrência limitada por Virtual Threads, parada em falha por agregado e lease.
- `shouldPreserveEventOrderWithinTheSamePaymentAggregate`: preserva ordem dos eventos do mesmo pagamento.
- `shouldRejectStalePaymentUpdates`: detecta escrita concorrente obsoleta.
- `shouldConsumeKafkaResultAndDeduplicateItTransactionally`: integra consumo do resultado e deduplicação.
- `shouldIgnoreDuplicateEventWithoutLoadingPayment`: duplicata não reaplica resultado.
- `KafkaEventSchemaContractTest` e `PaymentResultKafkaConsumerContractTest`: validam contratos v1 (`PAYMENT_INITIATED`, `PAYMENT_CANCELLATION_REQUESTED`, `PAYMENT_STATUS_CHANGED`), *forward compatibility* com campos desconhecidos e rejeição de `schemaVersion` não suportada.
- testes do controller de redrive validam token válido (`204`), ausente (`401`) e inválido (`401`).

Os nomes dos testes descrevem cenários que a suíte verifica; não são garantia de que todos os comportamentos de falha ou condições de produção estejam simulados.

## Carga HTTP com k6

Suba o ambiente local e execute:

```bash
k6 run -e BASE_URL=http://localhost:8080 -e VUS=10 -e DURATION=60s performance/k6-payment-api.js
```

Variáveis úteis:

| Variável | Padrão | Significado |
| --- | ---: | --- |
| `BASE_URL` | `http://localhost:8080` | URL base da API |
| `VUS` | `10` | Usuários virtuais concorrentes |
| `DURATION` | `60s` | Duração do cenário |
| `THINK_TIME` | `0.25` | Pausa por iteração, em segundos |
| `CUSTOMER_ID` | `load-test-customer` | Cliente usado no teste |
| `SERVICE_AUTH_TOKEN` | `local-dev-service-token` | Token Bearer enviado em `Authorization` |
| `METRICS_URL` | `${BASE_URL}/actuator/prometheus` | Endpoint Prometheus (ex.: `:8081/actuator/prometheus` em prod) |
| `VERIFY_OUTBOX_DRAIN` | `true` | Habilita verificação de drenagem da outbox no `teardown` |
| `DRAIN_TIMEOUT_SECONDS` | `60` | Tempo máximo de espera pela drenagem pós-carga |
| `DRAIN_POLL_INTERVAL_SECONDS` | `1` | Intervalo de polling de métricas durante a drenagem |

O script cria um pagamento, verifica `202` e consulta o recurso criado usando `Authorization: Bearer` e uma chave de idempotência nova por iteração. No `teardown()`, quando `VERIFY_OUTBOX_DRAIN=true`, ele consulta `METRICS_URL` até que `payments_outbox_pending == 0`, `payments_outbox_processing == 0` e não haja novos eventos `FAILED`. Os thresholds exigem taxa de erro HTTP < 1%, p95 < 500 ms e `outbox_drained == 1`.

### O que este teste não mede

Embora o k6 agora valide a drenagem da outbox para o Kafka, ele não valida o consumo pelo microsserviço externo de gateway nem a chegada do evento `PAYMENT_STATUS_CHANGED`, pois o serviço de gateway fica em outro repositório.

Para avaliar o comportamento completo durante a execução, acompanhe também:

- quantidade e idade dos eventos pendentes (`payments_outbox_pending`, `payments_outbox_oldest_pending_age`);
- eventos publicados por segundo e falhas do relay (`payments_outbox_published_total`, `payments_outbox_publish_duration_seconds`);
- recursos e limites de PostgreSQL, Kafka e aplicação.

## Evidência e interpretação

Histórico de execuções locais em Compose isolado (medem a camada HTTP + drenagem da outbox em ambiente local, não um SLO certificado de produção):

- **Baseline inicial (pré-otimização do relay):** `5 VUs` por `10s` — `195` iterações / `390` requisições HTTP, ~`38,5 req/s`, `p95` de `10,76 ms` e `0%` de falhas (sem verificação automática de drenagem da outbox).
- **Validação pós-otimização do relay (`10 VUs`, `30s`, `THINK_TIME=250ms`):** `1120` iterações / `2243` requisições HTTP (~`70,99 req/s`), `p95` de `16,93 ms`, `0%` de falhas (`5604/5604` checks) e `1120` eventos publicados no Kafka com drenagem completa da outbox em `1,06 s` (`pending=0`, `processing=0`, `failed=0`).
- **Estresse e saturação local (`20`, `50` e `100 VUs` por `20s`, `THINK_TIME=0`, `PAYMENT_API_RATE_LIMIT=10000`, `DRAIN_TIMEOUT_SECONDS=60`):**

| Degrau | Duração | Iterações | Requisições HTTP | Taxa HTTP (janela total / ativa 20s) | `p95` HTTP | Falhas HTTP | Eventos publicados no teardown (`publishedDelta`) | Tempo de drenagem / backlog pós-`60s` |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| `20 VUs` | `20s` | `13.017` | `26.094` | `319,65 req/s` (~`1.302 req/s` ativos) | `43,59 ms` | `0,00%` (`0/26.094`) | `6.234` | `61,04 s` (timeout; `pending=6.783`, `processing=0`, `failed=0`, `oldestPendingAgeSec=69`) |
| `50 VUs` | `20s` | `16.324` | `32.707` | `404,65 req/s` (~`1.632 req/s` ativos) | `63,27 ms` | `0,00%` (`0/32.707`) | `5.950` | `60,74 s` (timeout; `pending=10.374`, `processing=0`, `failed=0`, `oldestPendingAgeSec=73`) |
| `100 VUs` | `20s` | `16.971` | `34.001` | `423,16 req/s` (~`1.697 req/s` ativos) | `128,95 ms` | `0,00%` (`0/34.001`) | `5.900` | `60,22 s` (timeout; `pending=11.071`, `processing=0`, `failed=0`, `oldestPendingAgeSec=73`) |

Interpretação dos degraus de saturação:

- A camada HTTP + PostgreSQL absorveu até `~1.697 req/s` ativos (`100 VUs`, `THINK_TIME=0`) com `0,00%` de falhas e `p95` abaixo de `130 ms`, apresentando platô de vazão entre `50` e `100 VUs` (ganho de apenas `+4%` nas iterações enquanto o `p95` dobrou de `63,27 ms` para `128,95 ms`).
- Sob rajada contínua sem pausa (`THINK_TIME=0`), o gargalo desloca-se para o throughput de drenagem da outbox: o relay sustentou ~`75–80 eventos/s` (`5.900–6.234` eventos publicados na janela de ~`80s` entre carga e `teardown`), acumulando backlog crescente sem perda ou falha de eventos (`newFailed=0`), e drenando integralmente os eventos residuais após o término da carga (verificado entre degraus: `13.017` publicados após `20 VUs` e `29.341` acumulados após `50 VUs`).

Ao comparar execuções, registre versão do código, configuração, duração, VUs, limites do Docker/host e métricas de API, banco, Kafka e outbox. Faça ramp-up controlado e use somente ambientes isolados autorizados. Os limites do script são referências de estudo, não alvos automáticos para produção.

## Próximas validações úteis

- Repetir o teste de carga com a nova concorrência do relay e validação de drenagem pós-carga.
- Testar cenários de indisponibilidade temporária do Kafka, duplicatas e replay de eventos em DLT em `staging`.
- Definir SLOs finais em `staging` antes de promover para produção (veja [SLOs, alertas e retenção](slos-e-retencao.md)).

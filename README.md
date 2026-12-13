# pymt-srv-stream-payments

Serviço de intenções de pagamento com arquitetura hexagonal, API assíncrona, Apache Kafka e transactional outbox. Este repositório é o serviço dono do registro e estado canônico do pagamento; a integração com o gateway ficará em um segundo microsserviço consumidor, a ser desenvolvido separadamente.

## Fluxo e limites de responsabilidade

```mermaid
flowchart LR
    BFF -->|POST /v1/payments| API[Payment API]
    API -->|mesma transação| DB[(PostgreSQL: payments + outbox)]
    DB -->|claim com SKIP LOCKED| Relay[Outbox relay]
    Relay -->|PAYMENT_INITIATED / PAYMENT_CANCELLATION_REQUESTED| Topic[(Kafka: pymt-srv.payment-events)]
    Topic --> GatewaySvc[Segundo microsserviço futuro]
    GatewaySvc -->|chamada idempotente| Gateway[Gateway de pagamento]
    GatewaySvc -->|PAYMENT_STATUS_CHANGED| ResultTopic[(Kafka: pymt-srv.payment-result-events)]
    ResultTopic --> Consumer[Payment result consumer]
    Consumer -->|inbox + atualização na mesma transação| DB
    BFF -->|GET /v1/payments/{id}| API
    Analytics[Outros consumidores] -. consumer groups independentes .-> Topic
```

O serviço responde sem esperar o gateway. Kafka é tratado como *at-least-once*: pode haver duplicatas, então cada evento tem `eventId`, o consumidor registra a inbox no mesmo commit da alteração de pagamento e o serviço futuro deve usar uma chave idempotente na chamada ao gateway. Não há promessa de *exactly-once* entre banco, broker e gateway.

## API

Todas as rotas têm prefixo `/v1`.

| Operação | Resultado |
|---|---|
| `POST /v1/payments` | Requer `X-Customer-Id`, `Idempotency-Key` e corpo `{ "amount": 150.00, "currency": "BRL", "method": "PIX" }`. Persiste pagamento e evento atomicamente; responde `202 Accepted`, `Location` e estado `PENDING`. |
| `GET /v1/payments/{id}` | Requer `X-Customer-Id`; retorna o pagamento do cliente ou `404`. |
| `POST /v1/payments/{id}/cancel` | Requer `X-Customer-Id`; publica pedido de cancelamento e responde `202 Accepted` com estado `CANCELLATION_REQUESTED`. O cancelamento final depende do resultado do serviço de gateway. |

A chave de idempotência é única por cliente. Repetir a mesma chave e os mesmos dados retorna a intenção existente; reutilizá-la com outro valor, moeda ou método responde `409 Conflict`. `X-Customer-Id` é uma identidade propagada pelo BFF, não uma credencial: o MVP deve ficar atrás de uma fronteira interna confiável; não exponha diretamente esta API à internet sem autenticação e autorização.

Atualizações concorrentes usam optimistic locking (`@Version`); uma gravação baseada em estado obsoleto é rejeitada em vez de sobrescrever silenciosamente uma alteração mais recente.

## Contrato de eventos

O JSON de cada evento contém um envelope versionado:

```json
{
  "eventId": "uuid",
  "eventType": "PAYMENT_INITIATED",
  "schemaVersion": 1,
  "aggregateType": "PAYMENT",
  "aggregateId": "payment-uuid",
  "occurredAt": "2026-12-12T12:00:00Z",
  "payload": {}
}
```

O produtor publica `PAYMENT_INITIATED` e `PAYMENT_CANCELLATION_REQUESTED` em `pymt-srv.payment-events`, usando `aggregateId` como chave Kafka. O segundo serviço deve publicar `PAYMENT_STATUS_CHANGED` em `pymt-srv.payment-result-events`; o payload contém `paymentId`, `status` (`PROCESSING`, `APPROVED`, `FAILED` ou `CANCELLED`) e `failureReason` opcional. Adições futuras devem ser compatíveis com consumidores da versão anterior; mudanças incompatíveis exigem nova versão/schema e testes de contrato.

Falhas transitórias de consumo passam por tópicos de retry. Falhas persistentes vão para o tópico `.dlt`; monitore `payments.kafka.dlt.messages` e faça triagem antes de reproduzir. A outbox usa claim com lease, `FOR UPDATE SKIP LOCKED` e impede que um evento posterior do mesmo pagamento ultrapasse outro ainda não publicado. O lote está limitado a 10 para manter o lease acima do pior tempo sequencial de publicação configurado. Eventos com tentativas esgotadas ficam `FAILED` com `last_error`. A recuperação local autenticada usa `POST /v1/internal/ops/outbox/{eventId}/redrive` e `X-Operations-Token`. Configure `OUTBOX_REDRIVE_TOKEN` fora do código; em produção o endpoint fica desativado por padrão.

## Executar localmente

Requisitos: Java 21, Docker e Docker Compose.

```bash
docker compose up --build
```

Serviços locais (portas vinculadas a `127.0.0.1`): API/Swagger UI em `http://localhost:8080/swagger-ui.html`, Kafka UI em `http://localhost:8085`, Prometheus em `http://localhost:9090` e Grafana em `http://localhost:3000` (credenciais locais `admin`/`admin`). Se alguma porta padrão estiver ocupada, `POSTGRES_PORT`, `PROMETHEUS_PORT` e `GRAFANA_PORT` permitem escolher portas locais alternativas no Compose. Não reutilize credenciais de exemplo fora de um ambiente local.

O perfil local roda migrations Flyway e mostra detalhes de health. A imagem Docker seleciona `prod` por padrão; esse perfil exige `DB_URL`, `DB_USER`, `DB_PASSWORD` e `KAFKA_BROKERS`, e mantém management na porta `8081`. O Compose local seleciona `local` explicitamente. Verifique a porta do management e restrinja-a à rede operacional no deploy.

## Métricas e saúde

O Actuator expõe métricas Prometheus e liveness/readiness. Métricas próprias incluem backlog e idade do evento pendente (`payments.outbox.pending`, `payments.outbox.oldest.pending.age`), eventos `FAILED`, publicações e tentativas falhas da outbox, e mensagens entregues à DLT. O dashboard local de Grafana já acompanha essas séries; use dashboards e alertas de produção adaptados ao volume e SLOs reais.

## Testes

```bash
./mvnw test
```

A suíte de integração usa Testcontainers (PostgreSQL e Kafka) e requer Docker; `./mvnw verify` também gera o relatório JaCoCo em `target/site/jacoco/`. Ela cobre atomicidade pagamento/outbox, escopo e concorrência de idempotência, ordenação e claim da outbox, locking otimista e consumo/deduplicação de resultado Kafka.

Para uma execução de carga controlada contra o ambiente local isolado, use k6:

```bash
k6 run -e BASE_URL=http://localhost:8080 -e VUS=10 -e DURATION=60s performance/k6-payment-api.js
```

O profile local permite 100 operações por segundo por padrão para não limitar prematuramente uma execução de estudo; ajuste `PAYMENT_API_RATE_LIMIT` e `PAYMENT_API_RATE_REFRESH` no Compose conforme a carga pretendida. O script mede criação e consulta, usa uma chave de idempotência por iteração, aplica pacing configurável (`THINK_TIME`, 250 ms por padrão) e limites iniciais de erro e p95. Esses limites são referências para estudo, não SLOs de produção; não execute contra ambientes compartilhados ou externos sem autorização.

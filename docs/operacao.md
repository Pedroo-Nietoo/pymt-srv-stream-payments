# Operação, métricas e recuperação

## Ambiente local

Requisitos: Java 21, Docker e Docker Compose.

```bash
docker compose up --build
```

| Serviço          | URL local                               |
| ---------------- | --------------------------------------- |
| API e Swagger UI | `http://localhost:8080/swagger-ui.html` |
| Kafka UI         | `http://localhost:8085`                 |
| Prometheus       | `http://localhost:9090`                 |
| Loki             | `http://localhost:3100`                 |
| Grafana          | `http://localhost:3000`                 |

O Grafana local usa credenciais de exemplo `admin`/`admin`; elas são apenas para desenvolvimento e não devem ser reutilizadas fora dele. As portas são publicadas em `127.0.0.1` pelo Compose.

## Dashboard e métricas

O dashboard provisionado é **Payments | Request Observability & Debug**. Ele organiza logs individuais primeiro e usa Prometheus para sinais agregados:

| Área/painel | O que indica |
| --- | --- |
| Requests e resumo do payload | Uma linha por request com método, rota, status, duração, requestId, recurso e `payloadSummary` permitido |
| Application warnings e errors | Logs `WARN`/`ERROR` do container da aplicação |
| Requests no intervalo | Contagem dos logs Loki no período selecionado |
| HTTP 5xx e latência | Erros HTTP e histogramas p50/p95, quando há amostras suficientes |
| Requests agregados por método/rota/status | Contadores Prometheus acumulados desde o boot |
| Outbox/Kafka e recursos | Backlog (`pending`, `processing`, `failed`), idade, throughput (`eventos/s`), DLT, CPU, heap e pool Hikari |
| Latência de Claim & Publicação (p50 / p95) | Histogramas de `payments_outbox_claim_duration_seconds` e `payments_outbox_publish_duration_seconds` |
| Tamanho do lote (Batch Size) | Média e máximo de `payments_outbox_batch_size` |
| SLO · Taxa de erro API 5xx & Relay | Percentual de erro `5xx` da API e percentual de falha do relay |

Gauges como `payments_outbox_pending` e `payments_outbox_processing` representam valores atuais. Counters como `payments_outbox_published_total`, `payments_outbox_failed_attempts_total` e `payments_kafka_dlt_messages_total` são cumulativos desde o início do processo; use `rate` ou `increase` para observar variações em uma janela.

O painel da DLT não mostra o conteúdo nem o tamanho atual do tópico. Ele mostra quantas mensagens o handler registrou como entregues à DLT. Para inspecionar payload, headers e offsets, consulte o tópico `.dlt` pela Kafka UI e correlacione com os logs.

### Requisições individuais

O Alloy lê os logs estruturados do container `app` e os envia ao Loki. Cada request `/v1` recebe um `X-Request-ID` na resposta e registra método, rota, status, duração e `Location`. Para `POST /v1/payments`, somente `amount`, `currency` e `method` entram no `payloadSummary`; o body completo e os headers `Authorization`, `X-Customer-Id`, `Idempotency-Key` e `X-Operations-Token` não são registrados.

Use o intervalo de tempo do dashboard para localizar chamadas. Expanda uma linha para inspecionar os campos JSON e copie o `requestId` para correlação no Loki. Logs anteriores à ativação do pipeline não podem ser reconstruídos; o Loki local retém até sete dias. Alloy coleta apenas o container da aplicação, não os dados do PostgreSQL ou mensagens Kafka.

## Alertas versionados

As regras em `observability/alerts.yml` estão organizadas em três grupos:

- **`payment-service-outbox`:** `PaymentOutboxBacklogHigh` (`> 500` por 5m), `PaymentOutboxBacklogCritical` (`> 2000` por 5m), `PaymentOutboxEventStale` (`> 60s` por 3m), `PaymentOutboxEventsFailed` (`> 0` por 1m), `PaymentOutboxPublishLatencyHigh` (p95 `> 1.0s` por 5m), `PaymentOutboxClaimLatencyHigh` (p95 `> 0.5s` por 5m) e `PaymentOutboxPublishFailureRateHigh` (`> 5%` por 3m).
- **`payment-service-kafka`:** `PaymentKafkaDeadLetterMessages` (`increase(payments_kafka_dlt_messages_total[5m]) > 0`).
- **`payment-service-api-slo`:** `PaymentApiHighErrorRate` (`5xx > 1%` por 5m) e `PaymentApiHighLatency` (p95 `> 500ms` por 5m).

Veja os SLOs por ambiente, destinos de escalonamento e políticas de retenção em [SLOs, alertas e retenção](slos-e-retencao.md), e os procedimentos de resposta a incidentes em [Runbooks operacionais](runbooks.md).

## Diagnóstico por tipo de falha

### Outbox em `FAILED`

1. Verifique `payments_outbox_failed`, idade do backlog e logs do relay.
2. Consulte `last_error` do evento no PostgreSQL e confirme se o Kafka voltou a ficar disponível.
3. Corrija a causa antes de redrive; a operação provoca nova tentativa de publicação.
4. Após autorização operacional, use o endpoint de redrive.

O endpoint tem o caminho `POST /v1/internal/ops/outbox/{eventId}/redrive`, exige o header `X-Operations-Token` e só é registrado quando `app.outbox.redrive.enabled=true`. No perfil prod fica desabilitado por padrão; o token deve vir de configuração externa e nunca deve ser registrado em logs.

### Mensagem em DLT

1. Verifique o alerta `PaymentKafkaDeadLetterMessages` e os logs do consumer.
2. Inspecione payload e metadados no tópico `.dlt`; identifique erro de schema, pagamento ausente, falha transitória persistente ou bug.
3. Corrija a causa e decida um procedimento explícito de replay, verificando idempotência e estado atual do pagamento.

O endpoint de redrive da outbox não é um replay da DLT. O projeto registra a métrica e o log do handler da DLT; não oferece neste endpoint uma operação de replay de mensagens DLT.

## Segurança e limites de exposição

- O acesso a `/v1/payments/**` exige `Authorization: Bearer <token>` validado por `ServiceAuthenticationFilter` (comparação em tempo constante). Em `prod`, `SERVICE_AUTH_ENABLED=true` é *fail-closed* se `SERVICE_AUTH_TOKEN` estiver vazio; em `local`, há fallback `local-dev-service-token`. Token ausente ou inválido retorna `401 Unauthorized` e registra `event=http.server.auth.failed`.
- `X-Customer-Id` é uma identidade do cliente propagada pelo BFF autenticado.
- O endpoint de redrive (`POST /v1/internal/ops/outbox/{eventId}/redrive`) exige `X-Operations-Token` (`OUTBOX_REDRIVE_TOKEN`), retornando `401 Unauthorized` para token ausente ou inválido, e fica desabilitado por padrão em `prod` (`OUTBOX_REDRIVE_ENABLED=false`).
- A porta de management (`8081` em `prod`) expõe apenas `health` e `prometheus` com `show-details: never` e deve permanecer restrita à rede interna/VPC.
- Não exponha API e ferramentas locais de observabilidade diretamente à internet sem controles de autenticação e autorização apropriados.

## Referências

- [Dashboard Grafana](../observability/grafana/dashboards/payment-operations.json)
- [Provisionamento e scrape Prometheus](../observability/prometheus.yml)
- [Regras de alerta](../observability/alerts.yml)
- [Docker Compose](../docker-compose.yml)
- [Controller de redrive](../src/main/java/com/pedroonietoo/pymt_srv_stream_payments/infrastructure/adapters/in/ops/OutboxRedriveController.java)

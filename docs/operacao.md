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
O dashboard provisionado é **Payments | Request Observability & Debug**. Ele organiza logs individuais primeiro e usa Prometheus para sinais agregados:

O Grafana local usa credenciais de exemplo `admin`/`admin`; elas são apenas para desenvolvimento e não devem ser reutilizadas fora dele. As portas são publicadas em `127.0.0.1` pelo Compose.

## Dashboard e métricas

O dashboard provisionado é **Payment service operations**. Ele mostra:

| Painel                      | O que indica                                             |
| Área/painel | O que indica |
|---|---|
| Requests e resumo do payload | Uma linha por request com método, rota, status, duração, requestId, recurso e payloadSummary permitido |
| Application warnings e errors | Logs WARN/ERROR do container da aplicação |
| Requests no intervalo | Contagem dos logs Loki no período selecionado |
| HTTP 5xx e latência | Erros HTTP e histogramas p50/p95, quando há amostras suficientes |
| Requests agregados por método/rota/status | Contadores Prometheus acumulados desde o boot |
| Outbox/Kafka e recursos | Backlog, falhas, DLT, CPU, heap e pool Hikari |

Gauge como `payments_outbox_pending` representa o valor atual. Counter como `payments_outbox_published_total` e `payments_kafka_dlt_messages_total` é cumulativo desde o início do processo/coleta; use `rate` ou `increase` para observar variações em uma janela.

O painel da DLT não mostra o conteúdo nem o tamanho atual do tópico. Ele mostra quantas mensagens o handler registrou como entregues à DLT. Para inspecionar payload, headers e offsets, consulte o tópico `.dlt` pela Kafka UI e correlacione com os logs.

### Requisições individuais
### Requisições individuais

O Alloy lê os logs estruturados do container `app` e os envia ao Loki. Cada request `/v1` recebe um `X-Request-ID` na resposta e registra método, rota, status, duração e `Location`. Para `POST /v1/payments`, somente `amount`, `currency` e `method` entram no `payloadSummary`; o body completo e os headers `X-Customer-Id`, `Idempotency-Key` e `X-Operations-Token` não são registrados.
Use o intervalo de tempo do dashboard para localizar chamadas. A linha já mostra método, rota, status, duração, payload resumo, `requestId` e `Location`; expanda para ver os campos JSON completos. Pesquise pelo `requestId` em Loki para correlacionar eventos. Logs anteriores à ativação do pipeline não podem ser reconstruídos; Loki local retém até sete dias. Alloy coleta apenas o container da aplicação, não os headers HTTP, dados do PostgreSQL ou mensagens Kafka.

Use o intervalo de tempo do dashboard para localizar chamadas. Expanda uma linha para inspecionar os campos JSON e copie o `requestId` para correlação. Logs anteriores à ativação do Loki não podem ser reconstruídos; o backend local retém até sete dias.

## Alertas versionados

As regras em `observability/alerts.yml` incluem:

| Alerta                           | Condição                                               |
| -------------------------------- | ------------------------------------------------------ |
| `PaymentOutboxBacklogHigh`       | Mais de 100 eventos pendentes por 5 minutos            |
| `PaymentOutboxEventStale`        | Evento pendente mais antigo acima de 60s por 5 minutos |
| `PaymentOutboxEventsFailed`      | Pelo menos um evento `FAILED` por 1 minuto             |
| `PaymentKafkaDeadLetterMessages` | Aumento do contador DLT nos últimos 5 minutos          |

Os limites são valores iniciais do projeto, não SLOs universais. Antes de produção, alinhe-os ao volume, latência aceitável, plantão e destinos de notificação.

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

- `X-Customer-Id` é identidade propagada pelo BFF e não autentica quem chama a API.
- O endpoint de redrive pode provocar republicação e efeitos em consumidores downstream; restrinja sua rede e proteja o token.
- O perfil prod usa variáveis externas para banco e Kafka e desabilita redrive por padrão.
- Restrinja a porta de management (`8081`) à rede operacional e exponha apenas os endpoints necessários.
- Não exponha API e ferramentas locais de observabilidade diretamente à internet sem controles de autenticação e autorização apropriados.

## Referências

- [Dashboard Grafana](../observability/grafana/dashboards/payment-operations.json)
- [Provisionamento e scrape Prometheus](../observability/prometheus.yml)
- [Regras de alerta](../observability/alerts.yml)
- [Docker Compose](../docker-compose.yml)
- [Controller de redrive](../src/main/java/com/pedroonietoo/pymt_srv_stream_payments/infrastructure/adapters/in/ops/OutboxRedriveController.java)

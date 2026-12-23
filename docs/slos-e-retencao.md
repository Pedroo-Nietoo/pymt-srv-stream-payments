# SLOs, Alertas e Política de Retenção

Este documento define os alvos operacionais (SLOs) por ambiente, a matriz de escalonamento de alertas e as políticas de retenção para Kafka, tabelas de outbox/inbox e logs antes do rollout em produção.

> **Nota:** Os valores abaixo são o baseline recomendado para rollout inicial. Ajuste-os após medir o tráfego real em `staging` e revisar capacidade de PostgreSQL e Kafka.

## SLOs por ambiente

| Indicador (SLI) | Local | Staging | Produção (Alvo) | Observação |
| --- | --- | --- | --- | --- |
| Disponibilidade da API (`/v1/**`, exceto `4xx`) | Best-effort | 99,0% (mensal) | 99,9% (mensal) | Medido por respostas não-`5xx` |
| Latência HTTP `POST /v1/payments` e `GET /v1/payments/{id}` (p95) | < 500 ms | < 300 ms | < 200 ms | Apenas persistência + resposta síncrona (`202` / `200`) |
| Taxa de erro HTTP `5xx` | < 1% | < 0,5% | < 0,1% | Exclui `400`, `401`, `403`, `404`, `409` e `429` |
| Idade do evento pendente mais antigo na outbox (`payments.outbox.oldest.pending.age`) | < 120 s | < 30 s | < 10 s (p95) / < 60 s (máx) | Mede atraso entre commit no banco e publicação no Kafka |
| Taxa de eventos `FAILED` na outbox (`payments.outbox.failed`) | 0 após drenagem | 0 | 0 | Qualquer valor > 0 por 1 min dispara alerta crítico |
| Mensagens entregues à DLT (`payments.kafka.dlt.messages`) | 0 | 0 | 0 | Qualquer aumento exige triagem antes de replay |

## Destinos e escalonamento de alertas

As regras versionadas em [`observability/alerts.yml`](../observability/alerts.yml) são classificadas em dois níveis de severidade:

| Severidade | Destino primário | Escalonamento | SLA de reconhecimento | Ação esperada |
| --- | --- | --- | --- | --- |
| `warning` | Canal operacional (ex: Slack `#pymt-ops-alerts`) | Escalar para on-call se persistir > 30 min | 30 min em horário comercial | Investigar tendência de backlog, recursos e latência |
| `critical` | Pager / On-call primário + canal `#pymt-incidents` | Escalar para on-call secundário / tech lead após 15 min sem ack | 5 min (24x7 em produção) | Executar imediatamente o [runbook correspondente](runbooks.md) |

### Mapeamento dos alertas atuais (`observability/alerts.yml`)

| Grupo | Alerta | Severidade | Condição atual | Runbook |
| --- | --- | --- | --- | --- |
| `payment-service-outbox` | `PaymentOutboxBacklogHigh` | `warning` | `payments_outbox_pending > 500` por 5m | [Backlog alto na Outbox](runbooks.md#runbook-backlog-alto-na-outbox) |
| `payment-service-outbox` | `PaymentOutboxBacklogCritical` | `critical` | `payments_outbox_pending > 2000` por 5m | [Backlog alto na Outbox](runbooks.md#runbook-backlog-alto-na-outbox) |
| `payment-service-outbox` | `PaymentOutboxEventStale` | `critical` | `payments_outbox_oldest_pending_age > 60` por 3m | [Backlog alto na Outbox](runbooks.md#runbook-backlog-alto-na-outbox) |
| `payment-service-outbox` | `PaymentOutboxEventsFailed` | `critical` | `payments_outbox_failed > 0` por 1m | [Evento FAILED na Outbox](runbooks.md#runbook-evento-failed-na-outbox) |
| `payment-service-outbox` | `PaymentOutboxPublishLatencyHigh` | `warning` | p95 de `payments_outbox_publish_duration_seconds_bucket` > 1.0s por 5m | [Backlog alto na Outbox](runbooks.md#runbook-backlog-alto-na-outbox) |
| `payment-service-outbox` | `PaymentOutboxClaimLatencyHigh` | `warning` | p95 de `payments_outbox_claim_duration_seconds_bucket` > 0.5s por 5m | [Indisponibilidade de PostgreSQL](runbooks.md#runbook-indisponibilidade-de-postgresql) |
| `payment-service-outbox` | `PaymentOutboxPublishFailureRateHigh` | `critical` | Taxa de falha de publicação > 5% por 3m | [Indisponibilidade de Kafka](runbooks.md#runbook-indisponibilidade-de-kafka) |
| `payment-service-kafka` | `PaymentKafkaDeadLetterMessages` | `critical` | `increase(payments_kafka_dlt_messages_total[5m]) > 0` | [Mensagem em DLT e Replay](runbooks.md#runbook-mensagem-em-dlt-e-replay-operacional) |
| `payment-service-api-slo` | `PaymentApiHighErrorRate` | `critical` | Taxa de `5xx` em `/v1/payments.*` > 1% por 5m | [Indisponibilidade de PostgreSQL](runbooks.md#runbook-indisponibilidade-de-postgresql) |
| `payment-service-api-slo` | `PaymentApiHighLatency` | `warning` | p95 HTTP em `/v1/payments.*` > 500ms por 5m | [Indisponibilidade de PostgreSQL](runbooks.md#runbook-indisponibilidade-de-postgresql) |

Antes de produção, configure o Alertmanager (ou equivalente gerenciado) para rotear `warning` e `critical` aos destinos reais e validar alertas sintéticos em `staging`.

## Retenção no Apache Kafka

| Tópico | Finalidade | Retenção recomendada (`retention.ms`) | Política de limpeza | Observação |
| --- | --- | --- | --- | --- |
| `pymt-srv.payment-events` | Eventos publicados pela outbox (`PAYMENT_INITIATED`, `PAYMENT_CANCELLATION_REQUESTED`) | 7 dias (`604800000` ms) | `delete` | Permite reprocessamento por consumidores downstream dentro de uma semana |
| `pymt-srv.payment-result-events` | Resultados consumidos do gateway (`PAYMENT_STATUS_CHANGED`) | 7 dias (`604800000` ms) | `delete` | Deve ser menor que a retenção da inbox (`processed_events`) |
| `pymt-srv.payment-result-events-retry-*` | Tópicos de retry do `@RetryableTopic` | 3 dias (`259200000` ms) | `delete` | Cobre janelas de backoff e indisponibilidade temporária |
| `pymt-srv.payment-result-events.dlt` (`.dlt`) | Dead Letter Topic de falhas persistentes no consumer | 30 dias (`2592000000` ms) | `delete` | Janela ampla para triagem, correção de bug e replay operacional |

Em produção, configure `replication.factor >= 3` e `min.insync.replicas >= 2` para evitar perda de mensagens em falhas de broker.

## Retenção e limpeza das tabelas Outbox e Inbox (PostgreSQL)

As tabelas `outbox_events` e `processed_events` crescem continuamente com o volume de pagamentos e precisam de rotina periódica de expurgo para manter índices pequenos e evitar degradação de *vacuum*.

| Tabela | Critério de elegibilidade para limpeza | Retenção mínima recomendada | Frequência do expurgo |
| --- | --- | --- | --- |
| `outbox_events` | `status = 'PROCESSED'` e `processed_at < NOW() - INTERVAL '7 days'` | 7 dias | Diária (em lotes de até 5.000 linhas) |
| `outbox_events` (`FAILED`) | **Nunca remover automaticamente** | Indefinida até triagem/redrive | Manual após resolução do incidente |
| `processed_events` (Inbox) | `processed_at < NOW() - INTERVAL '35 days'` | 35 dias | Semanal (em lotes de até 5.000 linhas) |
| `payments` | Dados canônicos de negócio | Conforme política fiscal/regulatória | Sem expurgo automático neste serviço |

> [!IMPORTANT]
> A retenção da tabela `processed_events` (35 dias) **deve ser estritamente maior** que a retenção do tópico `pymt-srv.payment-result-events` (7 dias) e do tópico `.dlt` (30 dias). Se um `eventId` for apagado da inbox enquanto a mensagem ainda existir no Kafka ou na DLT, um replay ou reentrega poderá reaplicar o evento.

### Exemplo de limpeza segura em lote

Execute expurgos em lotes pequenos fora do horário de pico para evitar locks longos e pressão no WAL:

```sql
-- Limpeza em lote da outbox já processada (PostgreSQL)
DELETE FROM outbox_events
WHERE id IN (
    SELECT id
    FROM outbox_events
    WHERE status = 'PROCESSED'
      AND processed_at < NOW() - INTERVAL '7 days'
    ORDER BY processed_at ASC
    LIMIT 5000
);

-- Limpeza em lote da inbox após expirar janela de replay/DLT
DELETE FROM processed_events
WHERE event_id IN (
    SELECT event_id
    FROM processed_events
    WHERE processed_at < NOW() - INTERVAL '35 days'
    ORDER BY processed_at ASC
    LIMIT 5000
);
```

## Backup, restauração e efeitos sobre Outbox/Inbox

- **PostgreSQL:** snapshots diários automatizados + arquivamento contínuo de WAL (*Point-in-Time Recovery*) em produção.
- **Efeito sobre `outbox_events` após restore:** se o banco for restaurado para um ponto anterior à publicação de eventos que já haviam sido enviados ao Kafka, esses eventos voltarão ao estado `PENDING` e serão republicados pelo relay. Consumidores downstream devem suportar entrega *at-least-once* e deduplicar por `eventId`.
- **Efeito sobre `processed_events` após restore:** eventos consumidos após o ponto de restore não estarão na inbox; se o offset do consumer Kafka estiver à frente ou se houver reprocessamento, a transição de estado em `payments` é protegida pelas regras de domínio e pelo `@Version`, mas recomenda-se validar o lag do consumer group após qualquer restore.

## Retenção de logs de observabilidade

- **Local (Loki):** até 7 dias (`observability/loki-config.yml`).
- **Produção:** mínimo de 30 dias em storage centralizado, sem registrar headers sensíveis (`X-Customer-Id`, `Idempotency-Key`, `X-Operations-Token`, credenciais de serviço) nem payload completo de pagamento.

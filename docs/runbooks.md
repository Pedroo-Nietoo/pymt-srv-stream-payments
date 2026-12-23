# Runbooks Operacionais

Este guia reúne procedimentos práticos de diagnóstico, mitigação e recuperação para incidentes em `pymt-srv-stream-payments`.

## Visão geral: Redrive da Outbox vs. Replay da DLT

Antes de executar qualquer recuperação manual, não confunda os dois mecanismos de falha assíncrona do serviço:

| Aspecto | Redrive da Outbox (`FAILED`) | Replay da DLT (`.dlt`) |
| --- | --- | --- |
| **Onde falhou** | Publicação no Kafka (lado produtor / relay) | Consumo de resultado (lado consumidor Kafka) |
| **Tópico / Tabela** | Tabela `outbox_events` (`status = 'FAILED'`) | Tópico `pymt-srv.payment-result-events.dlt` |
| **Quando ocorre** | Relay esgotou tentativas de envio ao Kafka | Consumer esgotou tentativas do `@RetryableTopic` |
| **Mecanismo de recuperação** | `POST /v1/internal/ops/outbox/{eventId}/redrive` | Triagem + verificação de idempotência + republicação controlada no tópico de entrada |
| **O redrive da outbox resolve?** | **Sim** | **Não** (o redrive não lê tópicos Kafka nem DLT) |

---

## Runbook: Indisponibilidade de PostgreSQL

### Sintomas e alertas
- `/actuator/health/readiness` retorna `503 Service Unavailable` (componente `db` `DOWN`).
- API retorna `5xx` em `POST /v1/payments`, `GET /v1/payments/{id}` e `POST /v1/payments/{id}/cancel`.
- Logs da aplicação mostram erros de conexão HikariCP (`SQLTransientConnectionException`, `Connection refused`, timeout de pool).
- Relay e consumer param de persistir progresso.

### Diagnóstico
1. Verifique o endpoint de readiness na porta de management (em produção `8081`, em local `8080`):
   ```bash
   curl -s http://localhost:8080/actuator/health/readiness | jq
   ```
2. Verifique métricas do pool Hikari e conectividade:
   - `hikaricp_connections_pending`, `hikaricp_connections_timeout_total`.
   - Confirme status do serviço PostgreSQL, espaço em disco, CPU, limite de `max_connections` e rede/DNS.

### Mitigação e recuperação
1. Restaure a disponibilidade ou conectividade do PostgreSQL (failover, liberação de disco, reinício ou ajuste de `max_connections`).
2. Se o pool de conexões ficar degradado após retorno do banco, reinicie as réplicas da aplicação de forma escalonada (rolling restart).
3. Após o readiness voltar a `UP`:
   - Eventos criados antes da queda continuam em `outbox_events` e serão retomados automaticamente pelo relay.
   - O consumer Kafka retomará o consumo a partir dos últimos offsets commitados; eventuais mensagens reentregues serão deduplicadas por `processed_events`.
4. Verifique se `payments_outbox_pending` e `payments_outbox_oldest_pending_age` estão drenando normalmente.

---

## Runbook: Indisponibilidade de Kafka

### Sintomas e alertas
- Alertas `PaymentOutboxBacklogHigh` (`warning`) ou `PaymentOutboxEventStale` (`critical`).
- Posteriormente, `PaymentOutboxEventsFailed` (`critical`) se a indisponibilidade durar mais que a janela de retries da outbox.
- Logs do `OutboxRelayScheduler` mostram timeout/erro de envio ao broker.
- **Comportamento esperado:** a API HTTP (`POST /v1/payments` e `POST /v1/payments/{id}/cancel`) **continua aceitando requisições normalmente** e gravando em `payments` + `outbox_events`, desde que o PostgreSQL esteja saudável.

### Diagnóstico
1. Verifique a saúde dos brokers Kafka, rede/TLS e tópicos (`pymt-srv.payment-events`, `pymt-srv.payment-result-events`).
2. Verifique `payments_outbox_pending`, `payments_outbox_failed` e `last_error` em `outbox_events`:
   ```sql
   SELECT status, COUNT(*), MIN(created_at) AS oldest_event
   FROM outbox_events
   GROUP BY status;
   ```

### Mitigação e recuperação
1. Restaure os brokers Kafka ou a conectividade de rede.
2. Eventos ainda em `PENDING` serão publicados automaticamente pelo relay conforme `next_attempt_at` vencer.
3. Eventos que esgotaram tentativas durante a queda estarão em `FAILED`. Após confirmar que o Kafka está saudável, execute o procedimento de [Evento FAILED na Outbox](#runbook-evento-failed-na-outbox) para fazer o redrive controlado.
4. Monitore `payments_outbox_oldest_pending_age` até retornar ao SLO normal.

---

## Runbook: Backlog alto na Outbox

### Sintomas e alertas
- `PaymentOutboxBacklogHigh` (`warning`): `payments_outbox_pending > 500` por 5 minutos.
- `PaymentOutboxBacklogCritical` (`critical`): `payments_outbox_pending > 2000` por 5 minutos.
- `PaymentOutboxEventStale` (`critical`): `payments_outbox_oldest_pending_age > 60` por 3 minutos.
- `PaymentOutboxPublishLatencyHigh` (`warning`): p95 de `payments_outbox_publish_duration_seconds_bucket` > 1.0s por 5 minutos.

### Diagnóstico
1. Verifique se a causa é **taxa de entrada maior que a vazão do relay**, **latência do Kafka** ou **eventos presos em `PROCESSING`**:
   ```sql
   SELECT status,
          COUNT(*) AS total,
          MIN(created_at) AS oldest_created_at,
          COUNT(*) FILTER (WHERE status = 'PROCESSING' AND claim_expires_at < NOW()) AS expired_leases
   FROM outbox_events
   GROUP BY status;
   ```
2. Verifique logs do relay e métricas de publicação/duração do lote e erro de envio.
3. Verifique se há concentração em um único `aggregate_id` (a ordem por pagamento impede que um evento posterior do mesmo pagamento seja publicado enquanto o anterior não concluir).

### Mitigação
- **Kafka lento:** verifique latência de broker, `acks`, discos e rede.
- **Muitos eventos `PROCESSING` com `claim_expires_at` vencido:** um worker pode ter caído; os próximos ciclos de polling farão reclaim automático após o vencimento do lease.
- **Pico legítimo de tráfego:** acompanhe a drenagem após o pico. Se o backlog continuar crescendo em regime normal, avalie ajustar `batch-size`, `poll-interval`, timeout Kafka e concorrência do relay em conjunto com o lease.

---

## Runbook: Evento `FAILED` na Outbox

### Sintomas e alertas
- `PaymentOutboxEventsFailed`: `payments_outbox_failed > 0` por 1 minuto.

### Diagnóstico
1. Liste os eventos `FAILED` e inspecione `last_error` e `redrive_count`:
   ```sql
   SELECT id, aggregate_id, event_type, attempts, redrive_count, last_error, created_at
   FROM outbox_events
   WHERE status = 'FAILED'
   ORDER BY created_at ASC
   LIMIT 50;
   ```
2. Identifique a causa raiz em `last_error` (ex.: broker indisponível, erro de serialização, tópico ausente/ACL negada).
3. **Corrija a causa raiz antes de executar o redrive.** Fazer redrive sem corrigir o problema apenas consumirá novas tentativas e voltará o evento para `FAILED`.

### Procedimento de Redrive
O endpoint `POST /v1/internal/ops/outbox/{eventId}/redrive` só fica ativo quando `app.outbox.redrive.enabled=true` (`OUTBOX_REDRIVE_ENABLED=true`). Em produção ele fica desabilitado por padrão.

1. Garanta que o endpoint esteja habilitado apenas na janela operacional ou acessível exclusivamente pela rede interna com `OUTBOX_REDRIVE_TOKEN` válido.
2. Execute o redrive para o `eventId` desejado:
   ```bash
   curl --include --request POST "http://localhost:8080/v1/internal/ops/outbox/${EVENT_ID}/redrive" \
     --header "X-Operations-Token: ${OUTBOX_REDRIVE_TOKEN}"
   ```
3. Resposta esperada: `204 No Content`. O evento volta para `PENDING`, `attempts` é zerado, `next_attempt_at` é atualizado e `redrive_count` é incrementado.
4. Monitore os logs e `payments_outbox_pending` / `payments_outbox_published_total` para confirmar a publicação.

---

## Runbook: Mensagem em DLT e Replay Operacional

### Sintomas e alertas
- `PaymentKafkaDeadLetterMessages`: aumento em `payments_kafka_dlt_messages_total` nos últimos 5 minutos.
- Logs do consumer registram entrada no handler de DLT com `eventId`, tópico e exceção.

### 1. Triagem da mensagem na DLT
1. Inspecione a mensagem no tópico `pymt-srv.payment-result-events.dlt` (via Kafka UI em `http://localhost:8085` em local, ou CLI Kafka autenticada em staging/prod):
   ```bash
   kafka-console-consumer \
     --bootstrap-server "${KAFKA_BROKERS}" \
     --topic pymt-srv.payment-result-events.dlt \
     --from-beginning \
     --property print.key=true \
     --property print.headers=true \
     --max-messages 20
   ```
2. Classifique a causa raiz:
   - **Payload inválido / erro de contrato (`schemaVersion`, campos obrigatórios, enum desconhecido):** falha do produtor (`gateway`) ou necessidade de atualização de contrato.
   - **Pagamento não encontrado (`aggregateId` inexistente):** verificar se houve atraso/falha na origem ou ambiente trocado.
   - **Transição de estado inválida ou erro transitório persistente (ex.: banco indisponível por mais tempo que os retries):** verificar estado atual do pagamento.

### 2. Verificação obrigatória de idempotência e estado antes do replay
**Nunca reproduza uma mensagem da DLT sem antes checar o PostgreSQL:**

1. Verifique se o `eventId` já foi registrado na inbox (`processed_events`):
   ```sql
   SELECT event_id, event_type, aggregate_id, processed_at
   FROM processed_events
   WHERE event_id = '<EVENT_ID_UUID>';
   ```
   - Se **já existir** em `processed_events`, o consumer vai ignorar o replay como duplicata (comportamento idempotente). Não há risco de dupla aplicação, mas o replay é desnecessário.
2. Verifique o estado atual do pagamento em `payments`:
   ```sql
   SELECT id, customer_id, status, failure_reason, version, updated_at
   FROM payments
   WHERE id = '<AGGREGATE_ID_UUID>';
   ```
   - Confirme se o pagamento já atingiu um estado mais recente/terminal (ex.: `APPROVED` ou `CANCELLED`) por outro evento posterior. Se já avançou, avalie se o replay deve ser descartado em vez de republicado.
3. Se a falha foi causada por bug no código do consumer, **faça o deploy da correção antes do replay**.

### 3. Procedimento de Replay Controlado
1. Teste primeiro em `staging` ou com **1 única mensagem** em produção para confirmar que o consumer processa sem retornar à DLT.
2. Extraia o JSON original (chave = `aggregateId`, valor = envelope JSON completo) da mensagem triada na DLT e republique no tópico `pymt-srv.payment-result-events`:
   ```bash
   kafka-console-producer \
     --bootstrap-server "${KAFKA_BROKERS}" \
     --topic pymt-srv.payment-result-events \
     --property parse.key=true \
     --property key.separator="|"
   # Cole uma linha no formato: <aggregateId>|<json_do_evento>
   ```
3. Confirme após o replay:
   - O `eventId` apareceu em `processed_events`.
   - O status em `payments` foi atualizado conforme esperado.
   - `payments_kafka_dlt_messages_total` não voltou a subir.

---

## Runbook: Rollback de Deploy / Versão

### Critérios para acionar rollback
- Taxa de erro `5xx` acima do SLO após deploy.
- Falha no readiness (`/actuator/health/readiness`) impedindo subida das novas réplicas.
- Regressão no relay ou no consumer causando aumento contínuo de `FAILED` ou mensagens em DLT.

### Procedimento
1. **Pare o rollout** da nova versão no orquestrador/runtime de deploy.
2. **Avalie o estado das migrations Flyway antes de voltar a imagem:**
   - O Flyway **não executa rollback automático** de schema.
   - Se a versão nova aplicou uma migration *backward-compatible* (ex.: nova coluna nullable ou novo índice), a versão anterior pode subir imediatamente apontando para a tag de imagem anterior (`<registry>/pymt-srv-stream-payments:<sha-anterior>`).
   - Se houver incompatibilidade de schema, **não faça downgrade cego**: restaure compatibilidade via migration corretiva forward ou, em último caso, execute restore do PostgreSQL conforme [SLOs e Retenção](slos-e-retencao.md#backup-restauração-e-efeitos-sobre-outboxinbox).
3. Suba a imagem anterior validada e acompanhe:
   - `/actuator/health/readiness` (`UP` em todas as réplicas).
   - Taxa de HTTP `5xx` e latência p95.
   - Drenagem de `payments_outbox_pending` e ausência de novos `FAILED`/DLT.
4. Registre a tag revertida e abra incidente com logs (`requestId`) e métricas do período.

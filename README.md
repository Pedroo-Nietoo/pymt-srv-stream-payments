# pymt-srv-stream-payments

[![Quality Gate Status](https://sonarcloud.io/api/project_badges/measure?project=pymt-srv-stream-payments&metric=alert_status&token=f1da3cd52a64d51580b14d883d15fa4a97f74e09)](https://sonarcloud.io/summary/new_code?id=pymt-srv-stream-payments)
[![Coverage](https://sonarcloud.io/api/project_badges/measure?project=pymt-srv-stream-payments&metric=coverage&token=f1da3cd52a64d51580b14d883d15fa4a97f74e09)](https://sonarcloud.io/summary/new_code?id=pymt-srv-stream-payments)
[![Reliability Rating](https://sonarcloud.io/api/project_badges/measure?project=pymt-srv-stream-payments&metric=reliability_rating&token=f1da3cd52a64d51580b14d883d15fa4a97f74e09)](https://sonarcloud.io/summary/new_code?id=pymt-srv-stream-payments)
[![Security Rating](https://sonarcloud.io/api/project_badges/measure?project=pymt-srv-stream-payments&metric=security_rating&token=f1da3cd52a64d51580b14d883d15fa4a97f74e09)](https://sonarcloud.io/summary/new_code?id=pymt-srv-stream-payments)
[![Maintainability Rating](https://sonarcloud.io/api/project_badges/measure?project=pymt-srv-stream-payments&metric=sqale_rating&token=f1da3cd52a64d51580b14d883d15fa4a97f74e09)](https://sonarcloud.io/summary/new_code?id=pymt-srv-stream-payments)

Serviço de intenções de pagamento com arquitetura hexagonal, API assíncrona, Apache Kafka e transactional outbox. Este repositório é o serviço dono do registro e estado canônico do pagamento; a integração com o gateway ficará em um segundo microsserviço consumidor, a ser desenvolvido separadamente.

> **Status:** MVP para estudo e evolução. O serviço de gateway de pagamento ainda não faz parte deste repositório, portanto a aprovação/recusa real depende de um consumidor externo.

## Índice

- [Visão geral](#fluxo-e-limites-de-responsabilidade)
- [Tecnologias e arquitetura](#tecnologias-e-arquitetura)
- [Executar localmente](#executar-localmente)
- [Acessos locais](#acessos-locais)
- [API REST](#api-rest)
- [Eventos Kafka](#eventos-kafka)
- [Configuração](#configuração)
- [Testes e carga](#testes-e-carga)
- [CI/CD](#cicd)
- [Estrutura do repositório](#estrutura-do-repositório)
- [Documentação técnica](#documentação-técnica)
- [Licença](#licença)

## Documentação técnica

Toda a documentação técnica, diagramas e runbooks está centralizada na **[Wiki do repositório](https://github.com/Pedroo-Nietoo/pymt-srv-stream-payments/wiki)**:

- [Arquitetura e responsabilidades](https://github.com/Pedroo-Nietoo/pymt-srv-stream-payments/wiki/Arquitetura)
- [Fluxos de pagamento e eventos](https://github.com/Pedroo-Nietoo/pymt-srv-stream-payments/wiki/Fluxos-de-Pagamento-e-Eventos)
- [Confiabilidade: outbox, inbox, locks e retries](https://github.com/Pedroo-Nietoo/pymt-srv-stream-payments/wiki/Confiabilidade)
- [Operação, métricas e recuperação](https://github.com/Pedroo-Nietoo/pymt-srv-stream-payments/wiki/Operacao-e-Metricas)
- [SLOs, alertas e retenção](https://github.com/Pedroo-Nietoo/pymt-srv-stream-payments/wiki/SLOs-e-Retencao)
- [Runbooks operacionais](https://github.com/Pedroo-Nietoo/pymt-srv-stream-payments/wiki/Runbooks-Operacionais)
- [Testes e performance](https://github.com/Pedroo-Nietoo/pymt-srv-stream-payments/wiki/Testes-e-Performance)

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
    BFF -->|"GET /v1/payments/{id}"| API
    Analytics[Outros consumidores] -. consumer groups independentes .-> Topic
```

O serviço responde sem esperar o gateway. Kafka é tratado como *at-least-once*: pode haver duplicatas, então cada evento tem `eventId`, o consumidor registra a inbox no mesmo commit da alteração de pagamento e o serviço futuro deve usar uma chave idempotente na chamada ao gateway. Não há promessa de *exactly-once* entre banco, broker e gateway.

## Tecnologias e arquitetura

- Java 21 e Spring Boot.
- Spring MVC, Bean Validation e Springdoc OpenAPI.
- Spring Data JPA, PostgreSQL e Flyway.
- Apache Kafka com Spring for Apache Kafka.
- Actuator, Micrometer, Prometheus e Grafana.
- JUnit, JaCoCo e Testcontainers para validação.
- Docker Compose para desenvolvimento local e k6 para teste de carga HTTP.

O código segue arquitetura hexagonal, separando domínio, casos de uso, portas e adaptadores. A outbox publica eventos de forma assíncrona; a inbox registra resultados consumidos para deduplicação. Veja [docs/arquitetura.md](docs/arquitetura.md) e [docs/fluxos.md](docs/fluxos.md) para os diagramas.

## API REST

Todas as rotas REST da aplicação têm prefixo `/v1`.

| Operação | Resultado |
| --- | --- |
| `POST /v1/payments` | Requer `Authorization: Bearer <token>`, `X-Customer-Id`, `Idempotency-Key` e corpo `{ "amount": 150.00, "currency": "BRL", "method": "PIX" }`. Persiste pagamento e evento atomicamente; responde `202 Accepted`, `Location` e estado `PENDING`. |
| `GET /v1/payments/{id}` | Requer `Authorization: Bearer <token>` e `X-Customer-Id`; retorna o pagamento do cliente ou `404`. |
| `POST /v1/payments/{id}/cancel` | Requer `Authorization: Bearer <token>` e `X-Customer-Id`; publica pedido de cancelamento e responde `202 Accepted` com estado `CANCELLATION_REQUESTED`. O cancelamento final depende do resultado do serviço de gateway. |
| `POST /v1/internal/ops/outbox/{eventId}/redrive` | Requer `X-Operations-Token`; disponível somente quando redrive está habilitado. Retorna `204` ao recolocar um evento `FAILED` para publicação, ou `401` se o token estiver ausente/inválido. |

A chave de idempotência é única por cliente. Repetir a mesma chave e os mesmos dados retorna a intenção existente; reutilizá-la com outro valor, moeda ou método responde `409 Conflict`. As rotas `/v1/payments/**` exigem autenticação de serviço via `Authorization: Bearer <token>` (`ServiceAuthenticationFilter`, *fail-closed* em `prod`); token ausente ou inválido retorna `401 Unauthorized`. `X-Customer-Id` é a identidade do cliente propagada pelo BFF autenticado.

Atualizações concorrentes usam optimistic locking (`@Version`); uma gravação baseada em estado obsoleto é rejeitada em vez de sobrescrever silenciosamente uma alteração mais recente.

### Exemplo de criação

```bash
curl --include --request POST http://localhost:8080/v1/payments \
  --header 'Content-Type: application/json' \
  --header 'Authorization: Bearer local-dev-service-token' \
  --header 'X-Customer-Id: customer-demo' \
  --header 'Idempotency-Key: demo-payment-001' \
  --data '{"amount":12.34,"currency":"BRL","method":"PIX"}'
```

A resposta esperada é `202 Accepted`, com o identificador do pagamento e o header `Location`. Consulte o recurso usando esse ID:

```bash
curl --include http://localhost:8080/v1/payments/{paymentId} \
  --header 'Authorization: Bearer local-dev-service-token' \
  --header 'X-Customer-Id: customer-demo'
```

Solicite cancelamento com `POST /v1/payments/{paymentId}/cancel` e o mesmo header `X-Customer-Id`. Os endpoints e schemas também estão disponíveis no Swagger UI local.

O redrive é uma operação interna. Em local, use o token configurado em `OUTBOX_REDRIVE_TOKEN`; em produção ele fica desabilitado por padrão. Não exponha essa rota publicamente.

## Eventos Kafka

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

Falhas transitórias de consumo passam por tópicos de retry. Falhas persistentes vão para o tópico `.dlt`; monitore `payments.kafka.dlt.messages` e faça triagem antes de reproduzir. A outbox usa claim com lease, `FOR UPDATE SKIP LOCKED` e preserva a ordem dos eventos do mesmo pagamento. Eventos com tentativas esgotadas ficam `FAILED` com `last_error`. A recuperação autenticada usa `POST /v1/internal/ops/outbox/{eventId}/redrive` e `X-Operations-Token`. Configure `OUTBOX_REDRIVE_TOKEN` fora do código; em produção o endpoint fica desativado por padrão. Detalhes em [docs/confiabilidade.md](docs/confiabilidade.md).

## Executar localmente

Requisitos: Java 21, Docker e Docker Compose.

```bash
docker compose up --build
```

Serviços locais (portas vinculadas a `127.0.0.1`): API/Swagger UI em `http://localhost:8080/swagger-ui.html`, Kafka UI em `http://localhost:8085`, Prometheus em `http://localhost:9090`, Loki em `http://localhost:3100` e Grafana em `http://localhost:3000` (credenciais locais `admin`/`admin`). O Alloy coleta os logs do container da aplicação e os envia ao Loki. Se alguma porta padrão estiver ocupada, `POSTGRES_PORT`, `PROMETHEUS_PORT` e `GRAFANA_PORT` permitem escolher portas locais alternativas no Compose. Não reutilize credenciais de exemplo fora de um ambiente local.

O perfil local roda migrations Flyway e mostra detalhes de health. A imagem Docker seleciona `prod` por padrão; esse perfil exige `DB_URL`, `DB_USER`, `DB_PASSWORD` e `KAFKA_BROKERS`, e mantém management na porta `8081`. O Compose local seleciona `local` explicitamente. Verifique a porta do management e restrinja-a à rede operacional no deploy.

## Acessos locais

| Serviço             | Endereço local                                    | Observações                               |
| ------------------- | ------------------------------------------------- | ----------------------------------------- |
| API                 | `http://localhost:8080`                           | Prefixo REST `/v1`                        |
| Swagger UI          | `http://localhost:8080/swagger-ui.html`           | Desabilitado no perfil prod               |
| OpenAPI JSON        | `http://localhost:8080/v3/api-docs`               | Desabilitado no perfil prod               |
| Health              | `http://localhost:8080/actuator/health`           | Inclui readiness e liveness               |
| Readiness           | `http://localhost:8080/actuator/health/readiness` | Usado pelo health check do Compose        |
| Métricas Prometheus | `http://localhost:8080/actuator/prometheus`       | Scrape da aplicação                       |
| Kafka UI            | `http://localhost:8085`                           | Inspecione tópicos e mensagens locais     |
| Prometheus          | `http://localhost:9090`                           | Consultas e regras de alerta              |
| Loki                | `http://localhost:3100`                           | Backend local de logs                     |
| Grafana             | `http://localhost:3000`                           | Login local de exemplo: `admin` / `admin` |

No perfil prod, o management é servido na porta `8081` e expõe health e Prometheus. Restrinja essa porta à rede operacional.

## Configuração

O Compose fornece valores locais de desenvolvimento. No perfil prod, configure pelo ambiente:

| Variável | Uso |
| --- | --- |
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | Conexão PostgreSQL obrigatória |
| `KAFKA_BROKERS` | Endereço dos brokers Kafka obrigatório |
| `SERVICE_AUTH_ENABLED`, `SERVICE_AUTH_TOKEN` | Autenticação Bearer em `/v1/payments/**` (`true` e *fail-closed* em `prod`) |
| `PAYMENT_RESULT_TOPIC` | Sobrescreve o tópico de resultados consumido |
| `OUTBOX_REDRIVE_ENABLED` | Habilita redrive; `false` por padrão em prod |
| `OUTBOX_REDRIVE_TOKEN` | Token secreto exigido pelo endpoint de redrive |
| `OUTBOX_POLLING_INTERVAL_MS`, `OUTBOX_BATCH_SIZE`, `OUTBOX_MAX_CONCURRENCY` | Parâmetros de polling, lote (`50`) e Virtual Threads (`10`) do relay |
| `OUTBOX_KAFKA_TIMEOUT_SECONDS`, `OUTBOX_CLAIM_LEASE_SECONDS`, `OUTBOX_MAX_ATTEMPTS` | Timeout Kafka (`5s`), lease (`60s`) e tentativas máximas (`5` em prod) |
| `PAYMENT_API_RATE_LIMIT` | Limite de requisições da API por período |
| `PAYMENT_API_RATE_REFRESH` | Duração do período do rate limiter |
| `POSTGRES_PORT`, `PROMETHEUS_PORT`, `GRAFANA_PORT` | Portas locais alternativas do Compose |

Não versione segredos nem reutilize credenciais do Compose em ambientes externos.

## Métricas e saúde

O Actuator expõe métricas Prometheus e liveness/readiness. Métricas próprias incluem backlog (`payments.outbox.pending`, `payments.outbox.processing`), idade do evento pendente (`payments.outbox.oldest.pending.age`), duração de claim e publicação (`payments.outbox.claim.duration`, `payments.outbox.publish.duration`), tamanho do lote (`payments.outbox.batch.size`), eventos `FAILED`, publicações e tentativas falhas da outbox, além de mensagens entregues à DLT.

O dashboard **Payments | Request Observability & Debug** combina métricas agregadas com logs individuais consultados do Loki. Cada request `/v1` tem `requestId`, método, rota, status e duração; para `POST /v1/payments`, apenas `amount`, `currency` e `method` são incluídos em `payloadSummary`. O body completo e headers de autenticação, cliente, idempotência e operações não são registrados. Logs são locais, retidos por até sete dias e não existem retroativamente para requests anteriores à ativação do pipeline.

## Testes e carga

```bash
./mvnw test
```

A suíte de integração usa Testcontainers (PostgreSQL e Kafka) e requer Docker; `./mvnw verify` também gera o relatório JaCoCo em `target/site/jacoco/` e exige cobertura mínima de 90% (`LINE`). Ela cobre atomicidade pagamento/outbox, escopo e concorrência de idempotência, ordenação, concorrência e expiração de lease da outbox, contratos v1 de eventos Kafka, locking otimista e consumo/deduplicação de resultado Kafka.

Para uma execução de carga controlada contra o ambiente local isolado, use k6:

```bash
k6 run -e BASE_URL=http://localhost:8080 -e VUS=10 -e DURATION=60s performance/k6-payment-api.js
```

O profile local permite 100 operações por segundo por padrão para não limitar prematuramente uma execução de estudo; ajuste `PAYMENT_API_RATE_LIMIT` e `PAYMENT_API_RATE_REFRESH` no Compose conforme a carga pretendida. O script envia `Authorization: Bearer local-dev-service-token`, mede criação e consulta, usa uma chave de idempotência por iteração, aplica pacing configurável (`THINK_TIME`, 250 ms por padrão) e valida thresholds iniciais de erro (< 1%), p95 (< 500 ms) e drenagem da outbox pós-carga (`outbox_drained == 1`). Esses limites são referências para estudo, não SLOs de produção; não execute contra ambientes compartilhados ou externos sem autorização.

O script valida a drenagem da outbox para o Kafka via `/actuator/prometheus`, mas não valida o processamento pelo microsserviço externo de gateway. Acompanhe backlog, idade dos eventos e taxa de publicação no Grafana durante o teste. Um plano de validação mais completo está em [docs/testes-e-performance.md](docs/testes-e-performance.md).

## CI/CD

O workflow atual em `.github/workflows/cicd-sandbox.yml` usa permissões de menor privilégio por job e executa em `push` para `main` / tags `v*.*.*`, `pull_request` para `main` e `workflow_dispatch`. O job `quality` executa `./mvnw verify -B` (com `jacoco:check >= 90%`), scan Trivy de vulnerabilidades em dependências (`fs`), geração de SBOM CycloneDX (`sbom.cdx.json`), build da imagem Docker e scan Trivy da imagem. O job `sonar` chama o workflow reutilizável `Pedroo-Nietoo/reusable-workflows/.github/workflows/reusable-quality-sonarcloud.yml@main` quando `vars.SONAR_PROJECT_KEY` está configurado. O job `publish` envia a imagem ao GHCR com `provenance: true`, `sbom: true` e tags por `github.sha`, semver e `latest` (apenas em `main`). **O workflow não executa deploy**.

## Estrutura do repositório

```text
src/main/java/       Aplicação, domínio e adaptadores
src/main/resources/  Configuração e migrações Flyway
src/test/java/       Testes unitários e de integração
observability/       Prometheus, Loki/Alloy, alertas e dashboards Grafana
performance/         Cenário k6 para a API HTTP
docs/                Guias de arquitetura, fluxos e operação
```

## Licença

Este projeto está sob a licença [MIT](LICENSE).
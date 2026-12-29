# Arquitetura e responsabilidades

## Contexto

O serviço é dono do registro e do estado canônico de cada intenção de pagamento. Ele recebe comandos HTTP, persiste pagamentos no PostgreSQL e publica eventos no Kafka. O processamento junto ao provedor/gateway de pagamento pertence a outro microsserviço, ainda fora deste repositório.

```mermaid
flowchart LR
    Client[Cliente ou BFF] -->|HTTP| API[Payment API]
    API -->|criar, consultar, cancelar| Service[Payment service]
    Service --> DB[(PostgreSQL<br/>payments, outbox, inbox)]
    DB --> Relay[Outbox relay]
    Relay -->|payment-events| Kafka[(Apache Kafka)]
    Kafka --> Gateway[Microsserviço de gateway<br/>futuro / externo]
    Gateway -->|payment-result-events| Kafka
    Kafka --> Consumer[Payment result consumer]
    Consumer --> DB
    API -. métricas e saúde .-> Metrics[Actuator / Prometheus]
    Metrics --> Grafana[Grafana]
```

O cliente recebe `202 Accepted` ao criar ou solicitar cancelamento. Isso confirma que a intenção foi registrada, não que o pagamento já foi aprovado ou cancelado pelo provedor.

## Organização em camadas

O código segue arquitetura hexagonal: adaptadores de entrada chamam casos de uso através de portas; os casos de uso aplicam regras de aplicação e usam portas de saída para persistência e mensageria.

```mermaid
flowchart TB
    subgraph Inbound["Adaptadores de entrada"]
        AuthFilter["ServiceAuthFilter<br/>Bearer token"]
        REST["Controllers REST"]
        KafkaConsumer["Kafka result<br/>consumer"]
        Ops["Outbox redrive<br/>controller"]
    end

    subgraph App["Aplicação"]
        UseCases["Use cases"]
        PortsIn["Input ports"]
        PortsOut["Output ports"]
    end

    Domain["Domínio<br/>Payment, Money,<br/>status e eventos"]
    subgraph Outbound["Adaptadores de saída"]
        Persistence["JPA / PostgreSQL"]
        Relay["Outbox relay<br/>Kafka producer"]
    end

    AuthFilter --> REST
    REST --> PortsIn
    KafkaConsumer --> PortsIn
    Ops --> RedriveSvc["Outbox redrive<br/>service"]
    RedriveSvc --> DB
    PortsIn --> UseCases
    UseCases --> Domain
    UseCases --> PortsOut
    PortsOut --> Persistence
    Persistence --> DB[(PostgreSQL)]
    Relay --> DB
    Relay --> Kafka[(Kafka)]
```

| Área                          | Responsabilidade                                                          |
| ----------------------------- | ------------------------------------------------------------------------- |
| `domain`                      | Regras e estados do pagamento, valor monetário e eventos de domínio.      |
| `application/ports/in`        | Operações que os adaptadores podem solicitar.                             |
| `application/usecases`        | Orquestração de criação, cancelamento, consulta e aplicação de resultado. |
| `application/ports/out`       | Contratos de persistência e integração usados pelos casos de uso.         |
| `infrastructure/adapters/in`  | API REST, consumidor Kafka e endpoint operacional.                        |
| `infrastructure/adapters/out` | Persistência JPA, outbox/inbox e publicação Kafka.                        |

## Tecnologias

- Java 21 e Spring Boot.
- Spring MVC e Bean Validation para a API HTTP.
- Spring Data JPA e PostgreSQL para estado e eventos de outbox/inbox.
- Flyway para migrações do banco.
- Spring for Apache Kafka para publicação e consumo.
- Actuator, Micrometer, Prometheus e Grafana para saúde e observabilidade.
- JUnit e Testcontainers para testes, incluindo PostgreSQL e Kafka reais em containers.
- Docker Compose para a stack local; k6 para carga HTTP controlada.

## Dados e mensagens

O PostgreSQL é a fonte de verdade do pagamento. A tabela `payments` representa o estado atual; `outbox_events` guarda eventos que ainda precisam ser publicados ou cujo processamento de saída falhou; `processed_events` registra eventos de resultado já aplicados.

Os eventos usam um envelope versionado com `eventId`, `eventType`, `schemaVersion`, `aggregateType`, `aggregateId`, `occurredAt` e `payload`. Para pagamentos, `aggregateType` é `PAYMENT` e `aggregateId` identifica o pagamento relacionado.

O serviço publica `PAYMENT_INITIATED` e `PAYMENT_CANCELLATION_REQUESTED` no tópico `pymt-srv.payment-events`. Ele consome `PAYMENT_STATUS_CHANGED` de `pymt-srv.payment-result-events`. O contrato completo e a sequência estão em [Fluxos](fluxos.md).

## Limites e garantias

- A API é síncrona na entrada; o processamento com o gateway é assíncrono.
- Este repositório não implementa a chamada ao provedor de pagamentos.
- A publicação e o consumo são tratados como *at-least-once*; não há garantia de *exactly-once* envolvendo PostgreSQL, Kafka e gateway.
- Cada consumidor externo deve aplicar idempotência para efeitos que não podem se repetir.
- O acesso à API `/v1/payments/**` exige autenticação de serviço via `Authorization: Bearer <token>` (`ServiceAuthenticationFilter`, fail-closed em `prod` quando habilitado). `X-Customer-Id` permanece como identidade do cliente propagada pelo BFF autenticado, não devendo ser exposta diretamente sem essa camada de autenticação.

## Referências no código

- [Aplicação Spring](../src/main/java/com/pedroonietoo/pymt_srv_stream_payments/PymtSrvStreamPaymentsApplication.java)
- [Transação de criação e outbox](../src/main/java/com/pedroonietoo/pymt_srv_stream_payments/application/usecases/CreatePaymentTransaction.java)
- [Consumidor de resultados](../src/main/java/com/pedroonietoo/pymt_srv_stream_payments/infrastructure/adapters/in/messaging/PaymentResultKafkaConsumer.java)
- [README de execução e API](../README.md)

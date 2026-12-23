# Fluxos de pagamento e eventos

## Criação de pagamento

O cliente envia a intenção pela API. A aplicação persiste o pagamento e o evento de saída na mesma transação PostgreSQL. O relay publica o evento depois; a resposta HTTP não espera pelo gateway.

```mermaid
sequenceDiagram
    participant C as Cliente / BFF
    participant API as Payment API
    participant UC as Create payment use case
    participant DB as PostgreSQL
    participant R as Outbox relay
    participant K as Kafka

    C->>API: POST /v1/payments
    API->>UC: Validar e criar intenção
    UC->>DB: BEGIN
    UC->>DB: INSERT payment (PENDING)
    UC->>DB: INSERT outbox event (PAYMENT_INITIATED)
    UC->>DB: COMMIT
    API-->>C: 202 Accepted + payment ID

    loop Polling da outbox
        R->>DB: Reclama evento disponível
        DB-->>R: Evento reservado
        R->>K: Publica PAYMENT_INITIATED
        K-->>R: Confirma recebimento
        R->>DB: Marca evento PROCESSED
    end
```

Se salvar o pagamento ou o evento falhar, a transação não deve confirmar apenas metade da operação. A outbox evita a janela em que o pagamento fica persistido, mas a mensagem de saída é perdida porque o broker estava indisponível.

## Cancelamento

O endpoint de cancelamento registra a solicitação e o evento correspondente. A resposta `202 Accepted` significa que o pedido foi aceito; o cancelamento final depende do processamento assíncrono e do evento de resultado.

```mermaid
sequenceDiagram
    participant C as Cliente / BFF
    participant API as Payment API
    participant DB as PostgreSQL
    participant R as Outbox relay
    participant K as Kafka
    participant G as Serviço de gateway futuro

    C->>API: POST /v1/payments/{id}/cancel
    API->>DB: Atualiza estado e grava evento na outbox
    API-->>C: 202 Accepted (CANCELLATION_REQUESTED)
    R->>DB: Reclama evento de cancelamento
    R->>K: PAYMENT_CANCELLATION_REQUESTED
    K->>G: Entrega comando
    G->>K: Publica resultado do cancelamento
```

## Resultado do pagamento

O serviço futuro que integra com o gateway publica `PAYMENT_STATUS_CHANGED`. O consumidor valida o envelope, deduplica por `eventId`, aplica a mudança ao pagamento e confirma tudo em uma transação.

```mermaid
sequenceDiagram
    participant G as Serviço de gateway futuro
    participant K as Kafka
    participant C as Payment result consumer
    participant DB as PostgreSQL
    participant I as Inbox / processed_events

    G->>K: PAYMENT_STATUS_CHANGED
    K->>C: Entrega evento
    C->>C: Desserializa e valida contrato
    C->>DB: BEGIN
    C->>I: Registra eventId se ainda não processado

    alt Evento novo
        I-->>C: Registrado
        C->>DB: Atualiza estado do pagamento
        C->>DB: COMMIT
        C-->>K: Processamento concluído
    else Duplicata
        I-->>C: Já existe
        C->>DB: COMMIT sem reaplicar resultado
        C-->>K: Processamento concluído
    end
```

Se ocorrer erro antes do commit, a inbox e a alteração de estado são revertidas juntas. A mensagem pode então ser entregue novamente sem deixar um registro de deduplicação órfão.

## Estados em alto nível

```mermaid
stateDiagram-v2
    [*] --> PENDING: intenção criada
    PENDING --> PROCESSING
    PENDING --> APPROVED
    PENDING --> FAILED
    PENDING --> CANCELLED
    PROCESSING --> APPROVED: pagamento aprovado
    PROCESSING --> FAILED: pagamento recusado/falhou
    PENDING --> CANCELLATION_REQUESTED: cancelamento solicitado
    PROCESSING --> CANCELLATION_REQUESTED: cancelamento solicitado
    PROCESSING --> CANCELLED
    CANCELLATION_REQUESTED --> PROCESSING
    CANCELLATION_REQUESTED --> APPROVED
    CANCELLATION_REQUESTED --> FAILED
    CANCELLATION_REQUESTED --> CANCELLED: confirmação de cancelamento
```

O diagrama mostra as transições permitidas por `PaymentStatus`; resultados como `APPROVED` ou `FAILED` podem chegar diretamente de `PENDING`, sem uma etapa `PROCESSING` observada antes. As operações concretas são definidas pelos métodos de `Payment` e pelas regras do domínio.

## Tópicos e envelope

| Direção                | Evento                           | Tópico                           |
| ---------------------- | -------------------------------- | -------------------------------- |
| Publicado pelo serviço | `PAYMENT_INITIATED`              | `pymt-srv.payment-events`        |
| Publicado pelo serviço | `PAYMENT_CANCELLATION_REQUESTED` | `pymt-srv.payment-events`        |
| Consumido pelo serviço | `PAYMENT_STATUS_CHANGED`         | `pymt-srv.payment-result-events` |

Envelope simplificado:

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

`aggregateId` também é usado como chave Kafka. O `ObjectMapper` configurado em `JacksonConfig` desabilita `FAIL_ON_UNKNOWN_PROPERTIES` para preservar *forward compatibility* com novos campos opcionais adicionados pelos produtores, mantendo rejeição de `schemaVersion` não suportada (`!= 1`).

Os contratos v1 de `PAYMENT_INITIATED`, `PAYMENT_CANCELLATION_REQUESTED` e `PAYMENT_STATUS_CHANGED` (incluindo campos opcionais, campos desconhecidos e rejeição de versões incompatíveis) são validados em `KafkaEventSchemaContractTest` e `PaymentResultKafkaConsumerContractTest`.

## Garantia de entrega

Kafka e banco não participam de uma única transação distribuída neste fluxo. O resultado prático é *at-least-once*: pode haver reentrega, e consumidores precisam deduplicar ou ser idempotentes. A sequência de recuperação está detalhada em [Confiabilidade](confiabilidade.md).

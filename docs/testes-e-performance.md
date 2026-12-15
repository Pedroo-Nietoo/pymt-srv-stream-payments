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

Relatório de cobertura: `target/site/jacoco/`.

Os testes de fluxo relevantes incluem:

- `shouldClaimEachOutboxEventOnlyOnceUntilItsLeaseExpires`: verifica que um segundo claim imediato não recebe o evento já reservado; apesar do nome, o teste não aguarda o lease vencer.
- `shouldPreserveEventOrderWithinTheSamePaymentAggregate`: preserva ordem dos eventos do mesmo pagamento.
- `shouldRejectStalePaymentUpdates`: detecta escrita concorrente obsoleta.
- `shouldConsumeKafkaResultAndDeduplicateItTransactionally`: integra consumo do resultado e deduplicação.
- `shouldIgnoreDuplicateEventWithoutLoadingPayment`: duplicata não reaplica resultado.
- testes do controller de redrive validam token correto/incorreto.

Os nomes dos testes descrevem cenários que a suíte verifica; não são garantia de que todos os comportamentos de falha ou condições de produção estejam simulados.

## Carga HTTP com k6

Suba o ambiente local e execute:

```bash
k6 run -e BASE_URL=http://localhost:8080 -e VUS=10 -e DURATION=60s performance/k6-payment-api.js
```

Variáveis úteis:

| Variável      |                  Padrão | Significado                     |
| ------------- | ----------------------: | ------------------------------- |
| `BASE_URL`    | `http://localhost:8080` | URL base da API                 |
| `VUS`         |                    `10` | Usuários virtuais concorrentes  |
| `DURATION`    |                   `60s` | Duração do cenário              |
| `THINK_TIME`  |                  `0.25` | Pausa por iteração, em segundos |
| `CUSTOMER_ID` |    `load-test-customer` | Cliente usado no teste          |

O script cria um pagamento, verifica `202` e consulta o recurso criado. Usa uma chave de idempotência nova por iteração. Os thresholds iniciais são taxa de erro HTTP menor que 1% e p95 abaixo de 500 ms.

### O que este teste não mede

O k6 atual não espera a publicação Kafka, o consumo pelo serviço de gateway, a chegada do resultado, nem a drenagem do backlog da outbox. Uma resposta HTTP rápida pode coexistir com crescimento do backlog; portanto, latência da API não prova capacidade ponta a ponta.

Para avaliar o fluxo assíncrono, acompanhe durante a mesma execução:

- quantidade e idade dos eventos pendentes;
- eventos publicados por minuto e falhas do relay;
- evolução do backlog depois que a geração de carga termina;
- recursos e limites de PostgreSQL, Kafka e aplicação.

## Evidência e interpretação

`PENDENCIAS.md` registra uma execução local de 60 segundos com 30 VUs: a API aceitou cerca de 13.860 chamadas HTTP, enquanto a publicação da outbox ficou bem abaixo da entrada e terminou com backlog pendente. Esse resultado ilustra que o throughput HTTP e o throughput assíncrono são medidas diferentes; não é uma capacidade certificada nem um SLO.

Ao comparar execuções, registre versão do código, configuração, duração, VUs, limites do Docker/host e métricas de API, banco, Kafka e outbox. Faça ramp-up controlado e use somente ambientes isolados autorizados. Os limites do script são referências de estudo, não alvos automáticos para produção.

## Próximas validações úteis

- Adicionar cenário que acompanhe a conclusão assíncrona e a drenagem do backlog, além do `202` HTTP.
- Medir duração de claim e publicação, tamanho de lote, throughput e idade do evento mais antigo.
- Testar recuperação com lease vencido, indisponibilidade temporária do Kafka, duplicatas e eventos em DLT.
- Ajustar lote, polling, timeout e lease em conjunto; medir antes de aumentar concorrência.
- Definir SLOs com dados representativos antes de transformar thresholds locais em alertas de produção.

Veja [Pendências e próximos passos](../PENDENCIAS.md) para a lista de evoluções ainda não implementadas.

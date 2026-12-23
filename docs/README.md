# Documentação técnica

Esta documentação explica a arquitetura atual do `pymt-srv-stream-payments`, seus fluxos assíncronos, os mecanismos de confiabilidade e como validar e operar o serviço.

## Guias

- [Arquitetura e responsabilidades](arquitetura.md): contexto, camadas e limites do serviço.
- [Fluxos de pagamento e eventos](fluxos.md): criação, cancelamento e aplicação de resultados Kafka.
- [Confiabilidade](confiabilidade.md): transactional outbox, inbox, deduplicação, lease, locks, retry e DLT.
- [Operação](operacao.md): ambiente local, métricas, alertas, diagnóstico e redrive.
- [SLOs, alertas e retenção](slos-e-retencao.md): alvos por ambiente, escalonamento, retenção Kafka e expurgo de outbox/inbox.
- [Runbooks operacionais](runbooks.md): procedimentos para PostgreSQL, Kafka, backlog, `FAILED`, DLT/replay e rollback.
- [Testes e performance](testes-e-performance.md): cobertura existente, execução dos testes e limites do teste k6.

## Como ler

Para conhecer o sistema, comece pela arquitetura e siga para os fluxos. Para entender recuperação de falhas, leia confiabilidade e operação em conjunto. O [README principal](../README.md) continua sendo a referência rápida para iniciar o ambiente e consultar a API.

Os diagramas Mermaid são documentação do comportamento pretendido e implementado neste repositório. O gateway de pagamento e seus consumidores de eventos são sistemas externos/futuros, não componentes implementados aqui.

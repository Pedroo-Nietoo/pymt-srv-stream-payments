# Pendências e próximos passos

Este documento separa as evoluções que ficaram fora do MVP validado das melhorias necessárias para uma operação de produção. O núcleo do serviço já possui API assíncrona, transactional outbox, inbox para deduplicação, consumidor Kafka, testes de integração, métricas e execução local via Docker Compose.

## 1. Aumentar a capacidade do relay da outbox

**Prioridade:** próxima evolução técnica
**Estado:** pendente; o teste de carga identificou backlog crescente

No ensaio local sustentado de 60 segundos, com 30 VUs, a API aceitou 13.860 chamadas HTTP, cerca de 230 req/s, com p95 de 12,7 ms e nenhuma falha. Ao final, havia 10.350 pagamentos persistidos, mas só 1.280 eventos publicados pela outbox; 9.070 ainda estavam pendentes. Portanto, o resultado mede a aceitação HTTP, não a conclusão do processamento assíncrono.

O relay atual reclama 10 eventos por ciclo e publica sequencialmente, esperando a confirmação de cada envio antes de seguir. Com um intervalo de polling de um segundo, a capacidade de publicação fica muito abaixo da taxa de entrada. Aumentar apenas o lote pode ajudar, mas não resolve sozinho o envio sequencial e pode fazer o lease expirar antes de todo o lote ser processado.

### Subtarefas

1. Instrumentar o relay com métricas de duração de claim, duração por publicação, tamanho do lote, throughput e idade do evento mais antigo.
2. Executar um benchmark de referência com entrada controlada e acompanhar simultaneamente API, banco, Kafka, taxa de publicação e backlog.
3. Implementar concorrência limitada para publicação, sem permitir que eventos do mesmo agregado ultrapassem seus predecessores.
4. Ajustar batch size, intervalo de polling, timeout e lease em conjunto; o lease deve cobrir o tempo máximo plausível de processamento do lote ou ser renovado com segurança.
5. Adicionar testes de integração com PostgreSQL e Kafka que provem ordenação por agregado, claims concorrentes, recuperação após lease expirado e comportamento sob falhas.
6. Repetir o teste de carga aumentando a taxa gradualmente. Critério mínimo: o relay sustenta a taxa configurada sem crescimento contínuo do backlog, duplicação indevida de claims ou erros de publicação.
7. Só depois de medir gargalo no broker, avaliar configurações do produtor Kafka — como `batch.size`, `linger.ms` e compressão. Não usar tuning do broker como substituto para corrigir o processamento sequencial do relay.

## 2. Expandir os testes de carga

**Prioridade:** após a otimização do relay
**Estado:** baseline local concluído; cenários maiores pendentes

O teste k6 atual cria e consulta pagamentos, usa pacing entre iterações e exercita uma stack local. Para testar fluxo ponta a ponta e capacidade maior:

- adicionar um cenário que acompanhe a publicação da outbox e a drenagem do backlog, não apenas os status HTTP;
- testar ramp-up, carga sustentada e recuperação após o pico, com limites de erro e latência definidos;
- coletar CPU, memória, conexões do PostgreSQL, uso do Kafka, backlog e idade dos eventos durante cada execução;
- registrar configuração do gerador e da aplicação junto dos resultados para tornar os benchmarks comparáveis;
- antes de executar geradores distribuídos em cloud, usar ambiente descartável, definir teto de gasto, limites de taxa e autorização para todos os alvos envolvidos.

A referência de aproximadamente 999 mil requisições em 60 segundos equivale a cerca de 16.650 req/s. A execução local de aproximadamente 230 req/s não demonstra essa capacidade. Um teste distribuído desse tamanho mede também a infraestrutura de geração, rede, banco e broker; deve distinguir requisições aceitas de operações realmente processadas.

## 3. Definir SLOs e operação de produção

**Prioridade:** antes de qualquer deploy de produção
**Estado:** pendente; os alertas existentes são referências locais

- Definir SLOs de disponibilidade e latência HTTP, tempo máximo de conclusão assíncrona e limites de backlog/idade.
- Calibrar as regras de alerta com os SLOs e configurar destinos, responsáveis e escalonamento.
- Documentar procedimentos para indisponibilidade de PostgreSQL/Kafka, backlog crescente, eventos `FAILED`, DLT e redrive.
- Definir retenção e política de limpeza para `outbox_events`, `processed_events`, tópicos Kafka, retry topics e DLT, preservando requisitos de auditoria.
- Revisar capacidade, particionamento, replicação e retenção Kafka conforme volume e recuperação esperados.
- Validar backups e recuperação do PostgreSQL, incluindo efeitos sobre outbox e inbox.

## 4. Substituir a identidade confiada do BFF antes de exposição externa

**Prioridade:** bloqueador para acesso fora da rede interna confiável
**Estado:** pendente por decisão de escopo do MVP

`X-Customer-Id` é atualmente uma identidade propagada pelo BFF, não uma credencial verificada pelo serviço. Antes de expor a API diretamente, implementar autenticação e autorização confiáveis — por exemplo, validar JWT ou identidade de serviço — e restringir quem pode fornecer a identidade do cliente. Incluir testes de identidade ausente, inválida, expirada e sem autorização, além de proteger as rotas operacionais.

Até essa evolução, manter o serviço atrás de uma fronteira interna controlada; não publicar a API diretamente na internet.

## 5. Formalizar recuperação da DLT

**Prioridade:** antes de depender do consumidor em produção
**Estado:** observabilidade e envio à DLT implementados; replay operacional controlado pendente

- Documentar triagem, correção e replay das mensagens da DLT.
- Definir quem pode autorizar o replay e como preservar `eventId`, partição, offset e evidências da falha.
- Adicionar testes de mensagens inválidas, esgotamento das tentativas e comportamento do handler da DLT.
- Garantir que o replay seja idempotente e não provoque novamente um efeito externo não idempotente no serviço que chama o gateway.

O redrive da outbox e o replay da DLT são operações diferentes: o primeiro republica um evento de saída que falhou ao ser enviado; o segundo reprocessa uma mensagem que falhou no consumidor.

## 6. Integração com o futuro serviço de gateway

**Prioridade:** depende da criação do segundo serviço
**Estado:** fora deste repositório; o contrato de eventos está documentado

Quando o microsserviço de gateway for desenvolvido, implementar testes de contrato para `PAYMENT_INITIATED`, `PAYMENT_CANCELLATION_REQUESTED` e `PAYMENT_STATUS_CHANGED`. O serviço de gateway deverá usar idempotência na chamada ao provedor, publicar resultados versionados e documentar como trata timeout, resposta ambígua, cancelamento e indisponibilidade do provedor.

## Critério de conclusão

O MVP atual pode ser estudado e executado localmente. As pendências acima só devem ser consideradas concluídas quando seus critérios estiverem cobertos por configuração versionada, documentação operacional e testes/medições reproduzíveis. Requisitos de produção, identidade externa e carga distribuída não devem ser inferidos a partir do benchmark local.

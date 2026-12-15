# TODO e backlog técnico

Este arquivo acompanha a validação do MVP e os próximos passos para operar o serviço com segurança. O gateway de pagamentos continua sendo um microsserviço externo/futuro; não considerar o fluxo ponta a ponta concluído até existir esse consumidor.

## Validação concluída

- [x] Executar `performance/k6-payment-api.js` contra um Compose local isolado: 5 VUs por 10 segundos completaram 195 iterações / 390 requisições HTTP, aproximadamente 38,5 req/s, p95 de 10,76 ms e 0% de falhas. É uma baseline local reproduzível, não um SLO de produção.

## Revisar CI/CD

- [ ] Revisar `.github/workflows/cicd-sandbox.yml`: gatilhos de push, pull request e execução manual; dependências/condições entre jobs; comportamento quando SonarQube não está configurado.
- [ ] Investigar o diagnóstico de input inválido em `scanResultTaskPath` na action de quality gate e ajustar conforme a versão/configuração escolhida; validar o job em um pull request.
- [ ] Definir branch protection e checks obrigatórios para impedir merge quando testes, cobertura mínima ou build da imagem falharem.
- [ ] Revisar permissões `GITHUB_TOKEN`, secrets/variables SonarQube e publicação no GHCR; aplicar menor privilégio e separar ambientes.
- [ ] Decidir a política de tags da imagem (`github.sha`, `latest` e tags de release), retenção no GHCR e processo de rollback para uma imagem anterior.
- [ ] Adicionar verificação de vulnerabilidades da imagem/dependências e decidir se SBOM e proveniência da imagem serão requisitos do pipeline.
- [ ] Após escolher o runtime de deploy, adicionar um estágio de staging com smoke test de readiness e aprovação antes de produção. Atualmente o workflow não faz deploy.

## Planejar e fazer deploy

- [ ] Escolher a plataforma para executar um container Java de longa duração; definir se Cloudflare será usada como DNS, proxy/WAF ou túnel, sem presumir que ela hospede diretamente a aplicação Spring Boot.
- [ ] Definir PostgreSQL gerenciado e Kafka/broker compatível, rede privada, TLS, backup/restore, retenção e limites de conexão.
- [ ] Externalizar credenciais e tokens em um secret manager; não usar as credenciais de exemplo do Compose.
- [ ] Configurar variáveis de prod (`DB_URL`, `DB_USER`, `DB_PASSWORD`, `KAFKA_BROKERS`) e revisar migrations Flyway durante deploy.
- [ ] Restringir a porta de management `8081`, proteger a rota de redrive e substituir a confiança implícita em `X-Customer-Id` por identidade autenticada antes de exposição externa.
- [ ] Definir health/readiness, recursos, autoscaling, logs, alertas, janela de manutenção e procedimento de rollback.
- [ ] Implantar primeiro em staging; executar smoke tests de criação/consulta, migração, publicação Kafka, consumo de resultado, métricas e redrive controlado.
- [ ] Publicar em produção somente após critérios de segurança, backup/restore, observabilidade e rollback serem testados.

## Teste de carga em cloud / Cloudflare

- [ ] Definir o papel da Cloudflare na arquitetura (DNS, proxy/WAF ou túnel) e selecionar um gerador de carga apropriado e permitido pelo plano; não assumir que Cloudflare é, por si só, a ferramenta de geração.
- [ ] Usar staging isolado e endpoints próprios/autorizados. Definir teto de VUs, taxa, duração, custo, horário, critérios de parada e responsável pelo teste.
- [ ] Iniciar com ramp-up baixo e aumentar gradualmente; validar rate limiting, latência/erros HTTP e estabilidade antes de cada aumento.
- [ ] Medir simultaneamente API, CPU/memória, conexões e latência do PostgreSQL, Kafka, throughput do relay, tamanho/idade do backlog, retries, `FAILED` e DLT.
- [ ] Incluir tempo de drenagem pós-teste e verificar se a outbox volta ao nível normal; resposta `202` rápida não comprova conclusão assíncrona.
- [ ] Registrar configuração, limites do ambiente, resultados e gargalos; comparar com SLOs definidos antes de qualquer ensaio de produção.

## Prontidão operacional e segurança

- [ ] Definir SLOs por ambiente, destinos/escalonamento de alertas, retenção Kafka e retenção/limpeza das tabelas inbox/outbox antes do rollout de produção.
- [ ] Criar runbooks para indisponibilidade de PostgreSQL/Kafka, backlog alto, evento `FAILED`, DLT, redrive, replay e rollback.
- [ ] Documentar o replay operacional da DLT. DLT e redrive da outbox são mecanismos diferentes; testar idempotência antes de reproduzir mensagens.
- [ ] Substituir o MVP `X-Customer-Id` confiado ao BFF por identidade de serviço autenticada antes de expor a API fora da rede interna.
- [ ] Verificar restauração de backup e recuperação do PostgreSQL, incluindo efeitos sobre outbox e inbox.

## Próxima melhoria técnica

- [ ] Instrumentar duração de claim/publicação, tamanho do lote, throughput e idade do evento mais antigo.
- [ ] Otimizar o relay com concorrência limitada sem violar a ordem por pagamento; ajustar batch size, polling, timeout e lease em conjunto.
- [ ] Adicionar teste de integração que faça o lease vencer e prove a retomada do claim, além do teste atual que só verifica que um segundo claim imediato não recebe a linha reservada.
- [ ] Repetir o teste de carga após otimização, verificando que o backlog não cresce continuamente e que ele drena depois de cessar a entrada.

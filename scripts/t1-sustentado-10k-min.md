# T1 — Carga sustentada de 10k msgs/min

## Objetivo

Validar que o pipeline (SQS → processor → MSK → consumer → S3) sustenta 10.000
mensagens por minuto (~167 msgs/s) sem acumular backlog nem abrir o circuit breaker.

## Roteiro

1. Confirme que os deployments `processor` e `consumer` estão saudáveis no EKS
   (`kubectl -n dryrun get pods`).
2. Gere a carga por pelo menos 30 minutos (300k mensagens a 167 msgs/s):

   ```bash
   ./gradlew run --args="generate \
     --queue-url https://sqs.us-east-1.amazonaws.com/<account_id>/dryrun-transactions-in.fifo \
     --count 300000 \
     --rate 167 \
     --invalid-rate 0.15 \
     --batch-id batch-$(date +%F)-t1"
   ```

3. Ao final do processamento, verifique o relatório:

   ```bash
   ./gradlew run --args="verify \
     --reports-bucket dryrun-reports-<account_id> \
     --batch-id batch-$(date +%F)-t1"
   ```

## Leitura das métricas (CloudWatch)

- **SQS `dryrun-transactions-in.fifo`** — `ApproximateNumberOfMessagesVisible` deve
  permanecer baixa e estável (sem crescimento contínuo). Se crescer, o processor não
  acompanha a taxa: verifique réplicas/HPA.
- **Namespace `Dryrun` (EMF)**:
  - `MessagesProcessed` (Sum, período 1 min) ≈ 8.500/min (85% de válidas);
  - `MessagesRejected` ≈ 1.500/min (15% de inválidas);
  - `MessagesFailed` deve ficar em 0;
  - `MessageProcessingTimeMs` (p99) estável — sem degradação ao longo do teste;
  - `CircuitBreakerState` deve permanecer fechado (0) durante todo o teste.
- **Alarme `dryrun-transactions-in-depth`** — não deve disparar.
- **Logs** — `/dryrun/app/processor` e `/dryrun/app/consumer` sem erros recorrentes
  (filtro: `{ $.level = "ERROR" }`).

## Critérios de sucesso

- Taxa alcançada reportada pelo gerador ≥ 165 msgs/s.
- `verify` sai com código 0 (relatório consistente com a geração).
- Fila sem backlog residual 5 minutos após o fim do envio.

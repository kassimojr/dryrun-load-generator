# T2 — Rajada de 200k mensagens

## Objetivo

Validar o comportamento sob rajada: enfileirar 200.000 mensagens o mais rápido
possível e observar drenagem da fila, escalonamento e o alarme de profundidade.

## Roteiro

1. Anote o horário de início (para correlacionar métricas).
2. Gere a rajada **sem limite de taxa**:

   ```bash
   ./gradlew run --args="generate \
     --queue-url https://sqs.us-east-1.amazonaws.com/<account_id>/dryrun-transactions-in.fifo \
     --count 200000 \
     --invalid-rate 0.15 \
     --batch-id batch-$(date +%F)-t2"
   ```

3. Acompanhe a drenagem da fila até `ApproximateNumberOfMessagesVisible` voltar a ~0.
4. Verifique o relatório:

   ```bash
   ./gradlew run --args="verify \
     --reports-bucket dryrun-reports-<account_id> \
     --batch-id batch-$(date +%F)-t2"
   ```

## Leitura das métricas (CloudWatch)

- **SQS `dryrun-transactions-in.fifo`**:
  - `ApproximateNumberOfMessagesVisible` — pico esperado > 1000 ⇒ o alarme
    `dryrun-transactions-in-depth` **deve disparar** e notificar o SNS `dryrun-alerts`
    (comportamento esperado neste teste); deve voltar a OK após a drenagem;
  - anote o tempo total de drenagem (pico → ~0) para calcular o throughput efetivo.
- **Namespace `Dryrun` (EMF)**:
  - `MessagesProcessed` + `MessagesRejected` (Sum acumulado) deve convergir para 200k;
  - `MessageProcessingTimeMs` e `BatchProcessingTimeMs` (por `batchId`) — observar a
    latência sob contenção;
  - `CircuitBreakerState` — não deve abrir; se abrir, investigar erros no processor.
- **DLQs** — `dryrun-transactions-in-dlq.fifo` deve permanecer vazia.

## Critérios de sucesso

- Todas as 200k mensagens processadas ou rejeitadas (sem mensagens na DLQ de entrada).
- Alarme dispara durante o pico e volta a OK sozinho.
- `verify` sai com código 0.

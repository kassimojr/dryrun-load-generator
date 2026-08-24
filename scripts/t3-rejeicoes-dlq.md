# T3 — Rejeições e DLQ

## Objetivo

Validar o fluxo de rejeição (fila `dryrun-rejected`) e o comportamento das DLQs com
uma proporção alta de mensagens inválidas.

## Roteiro

1. Gere carga com taxa alta de inválidas (50%):

   ```bash
   ./gradlew run --args="generate \
     --queue-url https://sqs.us-east-1.amazonaws.com/<account_id>/dryrun-transactions-in.fifo \
     --count 20000 \
     --invalid-rate 0.5 \
     --rate 100 \
     --batch-id batch-$(date +%F)-t3"
   ```

   O gerador mistura os quatro defeitos: `amount` negativo, campo obrigatório
   ausente, JSON malformado e tipo desabilitado (ex.: `BOLETO`).

2. Opcional: desabilite uma regra para forçar `RULE_DISABLED` em tipos válidos:

   ```bash
   aws ssm put-parameter --name /dryrun/rules/DOC --value "false" --overwrite
   ```

   (lembre de reverter para `"true"` ao final; o processor tem cache com TTL de 60s).

3. Inspecione mensagens na fila de rejeitados:

   ```bash
   aws sqs receive-message \
     --queue-url https://sqs.us-east-1.amazonaws.com/<account_id>/dryrun-rejected \
     --max-number-of-messages 10
   ```

   Cada corpo deve conter `transaction`, `batchId`, `reason`
   (`NEGATIVE_AMOUNT | MISSING_FIELD | RULE_DISABLED | MALFORMED_JSON`),
   `detail` e `rejectedAt`.

4. Verifique o relatório (deve conter apenas as válidas):

   ```bash
   ./gradlew run --args="verify \
     --reports-bucket dryrun-reports-<account_id> \
     --batch-id batch-$(date +%F)-t3"
   ```

## Leitura das métricas (CloudWatch)

- **Namespace `Dryrun` (EMF)**:
  - `MessagesRejected` (Sum) ≈ 50% do total enviado; comparar com o resumo local
    impresso pelo gerador (`rejectedByKind`);
  - `MessagesProcessed` ≈ 50% do total;
  - `MessagesFailed` = 0 (rejeição não é falha).
- **SQS**:
  - `dryrun-rejected` — `NumberOfMessagesSent` deve acompanhar `MessagesRejected`;
  - `dryrun-rejected-dlq` — só recebe mensagens se o consumidor de rejeitados falhar
    3 vezes (redrive maxReceiveCount=3); esperado vazio;
  - `dryrun-transactions-in-dlq.fifo` — esperado vazio (inválidas são rejeitadas de
    forma controlada, não estouram retries).
- **Logs do processor** — cada rejeição logada em JSON estruturado com `batchId`,
  `transactionId` e motivo (filtro: `{ $.message = "*rejected*" }`).

## Critérios de sucesso

- Contagem de rejeitadas nas métricas ≈ contagem esperada impressa pelo gerador.
- Mensagens na fila `dryrun-rejected` seguem o schema de rejeição do contrato.
- DLQs vazias ao final.
- `verify` sai com código 0 (relatório contém somente as válidas).

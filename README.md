# dryrun-load-generator

Ferramenta de carga (CLI) do desafio **Dry-Run — Processamento Lote EKS + MSK (versão SQS)**.
Gera transações JSON em `snake_case` e publica na fila SQS FIFO de entrada
(`dryrun-transactions-in.fifo`), além de verificar o relatório consolidado gravado no S3.

Não é uma aplicação de produção e não roda no EKS — é executada localmente por quem
conduz os testes de performance.

## Requisitos

- JDK 21
- Credenciais AWS no ambiente (default provider chain: `AWS_PROFILE`, variáveis etc.)
- Docker (opcional, apenas para o teste de integração com LocalStack)

## Build, testes e lint

```bash
./gradlew build          # compila + testes + ktlint
./gradlew test           # somente testes
./gradlew ktlintCheck    # somente lint
```

O teste de integração com LocalStack (Testcontainers) é ignorado automaticamente
quando o Docker não está disponível.

## Uso

### `generate` — publica N transações na fila FIFO

```bash
./gradlew run --args="generate \
  --queue-url https://sqs.us-east-1.amazonaws.com/<account_id>/dryrun-transactions-in.fifo \
  --count 200000 \
  --invalid-rate 0.15 \
  --rate 500 \
  --customers 1000 \
  --batch-id batch-2026-08-10-001"
```

| Opção | Default | Descrição |
|---|---|---|
| `--queue-url` | (obrigatório) | URL da fila FIFO de entrada |
| `--count` | `200000` | Quantidade de mensagens |
| `--invalid-rate` | `0.15` | Proporção de inválidas (mistura de `amount` negativo, campo faltando, JSON malformado e tipo desabilitado) |
| `--rate` | sem limite | Taxa alvo de envio (msgs/s) |
| `--customers` | `1000` | Quantidade de `customer_id` distintos (`MessageGroupId`) |
| `--batch-id` | `batch-<data>-<seq>` | Identificador do lote (message attribute `batchId`) |
| `--summary-dir` | `out` | Diretório onde o resumo local é gravado (usado pelo `verify`) |

Comportamento:

- Envio em `SendMessageBatch` de 10 mensagens;
- `MessageGroupId = customer_id` · `MessageDeduplicationId = transaction_id`;
- Message attributes `batchId` e `schemaVersion="1"`;
- Ao final imprime métricas locais: taxa alcançada (msgs/s), tempo total e falhas de
  envio, além da contagem esperada de válidas/rejeitadas;
- Grava um resumo em `out/<batchId>.json` para uso do `verify`;
- Sai com código `2` se houver falhas de envio.

### `verify` — compara o relatório do S3 com o que foi gerado

```bash
./gradlew run --args="verify \
  --reports-bucket dryrun-reports-<account_id> \
  --batch-id batch-2026-08-10-001"
```

Baixa `reports/<batchId>.json` do bucket, imprime os totais e compara o
`totalProcessed` com a contagem esperada de válidas do resumo local
(`out/<batchId>.json`). Sai com código `1` se divergir e `3` se o resumo local
não for encontrado.

## Testes de performance

Roteiros em português, com instruções de leitura das métricas CloudWatch/EMF:

- [`scripts/t1-sustentado-10k-min.md`](scripts/t1-sustentado-10k-min.md) — 10k msgs/min sustentado
- [`scripts/t2-rajada-200k.md`](scripts/t2-rajada-200k.md) — rajada de 200k mensagens
- [`scripts/t3-rejeicoes-dlq.md`](scripts/t3-rejeicoes-dlq.md) — rejeições e DLQ

## CI

GitHub Actions (`.github/workflows/ci.yml`): build + testes + ktlint em JDK 21.

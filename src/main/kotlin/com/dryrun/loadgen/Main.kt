package com.dryrun.loadgen

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.subcommands
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.required
import com.github.ajalt.clikt.parameters.types.double
import com.github.ajalt.clikt.parameters.types.int
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.GetObjectRequest
import software.amazon.awssdk.services.sqs.SqsClient
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import kotlin.system.exitProcess

private val mapper = jacksonObjectMapper()

data class GenerationSummary(
    val batchId: String,
    val totalSent: Long,
    val totalFailed: Long,
    val expectedValid: Long,
    val expectedRejected: Long,
    val rejectedByKind: Map<String, Long>,
    val elapsedMs: Long,
    val achievedRatePerSecond: Double,
)

class Root : CliktCommand(name = "dryrun-load-generator") {
    override fun run() = Unit
}

class GenerateCommand : CliktCommand(
    name = "generate",
    help = "Publica N transações JSON (snake_case) na fila SQS FIFO de entrada",
) {
    private val queueUrl by option("--queue-url", help = "URL da fila FIFO de entrada").required()
    private val count by option("--count", help = "Quantidade de mensagens").int().default(200_000)
    private val invalidRate by option("--invalid-rate", help = "Proporção de mensagens inválidas").double().default(0.15)
    private val rate by option("--rate", help = "Taxa alvo de envio (msgs/s); sem limite por padrão").int()
    private val customers by option("--customers", help = "Quantidade de clientes distintos").int().default(1000)
    private val batchId by option("--batch-id", help = "Identificador do lote (default: batch-<data>-<seq>)")
    private val summaryDir by option("--summary-dir", help = "Diretório do resumo local usado pelo verify").default("out")

    override fun run() {
        val effectiveBatchId = batchId ?: "batch-${LocalDate.now()}-${System.currentTimeMillis() % 1000}"
        val generator = PayloadGenerator(invalidRate = invalidRate, customers = customers)

        var expectedValid = 0L
        var expectedRejected = 0L
        val rejectedByKind = mutableMapOf<String, Long>()
        val messages =
            generator.generate(count).onEach { msg ->
                if (msg.valid) {
                    expectedValid++
                } else {
                    expectedRejected++
                    val kind = msg.invalidKind!!.name
                    rejectedByKind[kind] = (rejectedByKind[kind] ?: 0) + 1
                }
            }

        echo("iniciando envio: count=$count invalidRate=$invalidRate batchId=$effectiveBatchId rate=${rate ?: "ilimitada"}")
        val result =
            SqsClient.create().use { sqs ->
                SqsSender(sqs, queueUrl, effectiveBatchId, rate).send(messages)
            }

        val summary =
            GenerationSummary(
                batchId = effectiveBatchId,
                totalSent = result.sent,
                totalFailed = result.failed,
                expectedValid = expectedValid,
                expectedRejected = expectedRejected,
                rejectedByKind = rejectedByKind,
                elapsedMs = result.elapsedMs,
                achievedRatePerSecond = result.achievedRate,
            )
        val dir = Path.of(summaryDir)
        Files.createDirectories(dir)
        val summaryFile = dir.resolve("$effectiveBatchId.json")
        Files.writeString(summaryFile, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(summary))

        echo("---- métricas locais ----")
        echo("mensagens enviadas: ${result.sent}")
        echo("falhas de envio: ${result.failed}")
        echo("tempo total: ${result.elapsedMs} ms")
        echo("taxa alcançada: ${"%.1f".format(result.achievedRate)} msgs/s")
        echo("esperado válidas: $expectedValid · esperado rejeitadas: $expectedRejected")
        echo("resumo gravado em: $summaryFile")
        if (result.failed > 0) exitProcess(2)
    }
}

class VerifyCommand : CliktCommand(
    name = "verify",
    help = "Baixa o relatório consolidado do S3 e compara com o resumo da geração",
) {
    private val reportsBucket by option("--reports-bucket", help = "Bucket S3 dos relatórios").required()
    private val batchId by option("--batch-id", help = "Identificador do lote").required()
    private val summaryDir by option("--summary-dir", help = "Diretório do resumo local gerado pelo generate").default("out")

    override fun run() {
        val report: JsonNode =
            S3Client.create().use { s3 ->
                val key = "reports/$batchId.json"
                val bytes =
                    s3.getObjectAsBytes(
                        GetObjectRequest.builder().bucket(reportsBucket).key(key).build(),
                    ).asByteArray()
                mapper.readTree(bytes)
            }

        echo("---- relatório reports/$batchId.json ----")
        echo(mapper.writerWithDefaultPrettyPrinter().writeValueAsString(report))

        val totalProcessed = report.path("totalProcessed").asLong(-1)
        val summaryFile = Path.of(summaryDir).resolve("$batchId.json")
        if (!Files.exists(summaryFile)) {
            echo("resumo local $summaryFile não encontrado; não é possível comparar", err = true)
            exitProcess(3)
        }
        val summary = mapper.readValue(Files.readString(summaryFile), GenerationSummary::class.java)

        echo("---- comparação ----")
        echo("esperado válidas (processadas): ${summary.expectedValid}")
        echo("esperado rejeitadas: ${summary.expectedRejected}")
        echo("relatório totalProcessed: $totalProcessed")

        if (totalProcessed != summary.expectedValid) {
            echo("DIVERGÊNCIA: totalProcessed=$totalProcessed != esperado=${summary.expectedValid}", err = true)
            exitProcess(1)
        }
        echo("OK: relatório consistente com a geração")
    }
}

fun main(args: Array<String>) = Root().subcommands(GenerateCommand(), VerifyCommand()).main(args)

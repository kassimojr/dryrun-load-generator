package com.dryrun.loadgen

import software.amazon.awssdk.services.sqs.SqsClient
import software.amazon.awssdk.services.sqs.model.MessageAttributeValue
import software.amazon.awssdk.services.sqs.model.SendMessageBatchRequest
import software.amazon.awssdk.services.sqs.model.SendMessageBatchRequestEntry

data class SendResult(
    val sent: Long,
    val failed: Long,
    val elapsedMs: Long,
) {
    val achievedRate: Double
        get() = if (elapsedMs == 0L) 0.0 else sent * 1000.0 / elapsedMs
}

/**
 * Envia mensagens para a fila FIFO em lotes de 10 (SendMessageBatch),
 * com limitação opcional de taxa (msgs/s).
 */
class SqsSender(
    private val sqs: SqsClient,
    private val queueUrl: String,
    private val batchId: String,
    private val ratePerSecond: Int? = null,
    private val progressEvery: Long = 10_000,
) {
    fun send(messages: Sequence<GeneratedMessage>): SendResult {
        var sent = 0L
        var failed = 0L
        val start = System.nanoTime()
        val buffer = ArrayList<GeneratedMessage>(BATCH_SIZE)

        for (msg in messages) {
            buffer.add(msg)
            if (buffer.size == BATCH_SIZE) {
                val (ok, err) = flush(buffer)
                sent += ok
                failed += err
                buffer.clear()
                throttle(sent, start)
                if (sent % progressEvery < BATCH_SIZE) {
                    val elapsed = (System.nanoTime() - start) / 1_000_000
                    println("progresso: $sent enviadas, $failed falhas, ${"%.1f".format(sent * 1000.0 / elapsed.coerceAtLeast(1))} msgs/s")
                }
            }
        }
        if (buffer.isNotEmpty()) {
            val (ok, err) = flush(buffer)
            sent += ok
            failed += err
        }
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        return SendResult(sent, failed, elapsedMs)
    }

    private fun flush(batch: List<GeneratedMessage>): Pair<Long, Long> {
        val entries =
            batch.mapIndexed { i, msg ->
                SendMessageBatchRequestEntry.builder()
                    .id(i.toString())
                    .messageBody(msg.body)
                    .messageGroupId(msg.messageGroupId)
                    .messageDeduplicationId(msg.deduplicationId)
                    .messageAttributes(
                        mapOf(
                            "batchId" to stringAttr(batchId),
                            "schemaVersion" to stringAttr("1"),
                        ),
                    )
                    .build()
            }
        return try {
            val response =
                sqs.sendMessageBatch(
                    SendMessageBatchRequest.builder()
                        .queueUrl(queueUrl)
                        .entries(entries)
                        .build(),
                )
            response.successful().size.toLong() to response.failed().size.toLong()
        } catch (e: Exception) {
            System.err.println("falha no envio do lote: ${e.message}")
            0L to batch.size.toLong()
        }
    }

    private fun throttle(
        sent: Long,
        startNanos: Long,
    ) {
        val rate = ratePerSecond ?: return
        val expectedElapsedMs = sent * 1000 / rate
        val actualElapsedMs = (System.nanoTime() - startNanos) / 1_000_000
        val sleepMs = expectedElapsedMs - actualElapsedMs
        if (sleepMs > 0) Thread.sleep(sleepMs)
    }

    private fun stringAttr(value: String): MessageAttributeValue =
        MessageAttributeValue.builder().dataType("String").stringValue(value).build()

    companion object {
        const val BATCH_SIZE = 10
    }
}

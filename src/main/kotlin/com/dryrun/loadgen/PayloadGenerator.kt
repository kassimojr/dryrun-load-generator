package com.dryrun.loadgen

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import java.time.Instant
import java.util.UUID
import kotlin.random.Random

enum class InvalidKind {
    NEGATIVE_AMOUNT,
    MISSING_FIELD,
    MALFORMED_JSON,
    RULE_DISABLED,
}

data class GeneratedMessage(
    val body: String,
    val messageGroupId: String,
    val deduplicationId: String,
    val valid: Boolean,
    val invalidKind: InvalidKind? = null,
)

/**
 * Gera transações JSON em snake_case (1 por mensagem), misturando
 * inválidas conforme a taxa configurada.
 */
class PayloadGenerator(
    private val invalidRate: Double,
    private val customers: Int,
    private val random: Random = Random.Default,
    private val mapper: ObjectMapper = jacksonObjectMapper(),
) {
    private val validTypes = listOf("PIX", "TED", "DOC")
    private val disabledTypes = listOf("BOLETO", "CHEQUE")
    private val channels = listOf("mobile", "web", "agency", "atm")
    private val invalidKinds = InvalidKind.entries

    fun generate(count: Int): Sequence<GeneratedMessage> =
        sequence {
            for (i in 0 until count) {
                yield(next(i))
            }
        }

    fun next(index: Int): GeneratedMessage {
        val transactionId = "tx_${UUID.randomUUID()}"
        val customerId = "cust_${random.nextInt(customers)}"
        val invalid = random.nextDouble() < invalidRate
        if (!invalid) {
            return GeneratedMessage(
                body = validBody(transactionId, customerId),
                messageGroupId = customerId,
                deduplicationId = transactionId,
                valid = true,
            )
        }
        val kind = invalidKinds[index % invalidKinds.size]
        val body =
            when (kind) {
                InvalidKind.NEGATIVE_AMOUNT ->
                    body(transactionId, customerId, amount = -random.nextDouble(1.0, 5000.0))
                InvalidKind.MISSING_FIELD -> missingFieldBody(transactionId, customerId)
                InvalidKind.MALFORMED_JSON -> "{\"transaction_id\": \"$transactionId\", \"amount\": "
                InvalidKind.RULE_DISABLED ->
                    body(transactionId, customerId, type = disabledTypes[random.nextInt(disabledTypes.size)])
            }
        return GeneratedMessage(
            body = body,
            messageGroupId = customerId,
            deduplicationId = transactionId,
            valid = false,
            invalidKind = kind,
        )
    }

    private fun validBody(
        transactionId: String,
        customerId: String,
    ): String = body(transactionId, customerId)

    private fun body(
        transactionId: String,
        customerId: String,
        type: String = validTypes[random.nextInt(validTypes.size)],
        amount: Double = random.nextDouble(0.01, 10_000.0),
    ): String {
        val payload =
            linkedMapOf<String, Any?>(
                "transaction_id" to transactionId,
                "transaction_type" to type,
                "amount" to Math.round(amount * 100.0) / 100.0,
                "timestamp" to Instant.now().toString(),
                "customer_id" to customerId,
                "metadata" to mapOf("channel" to channels[random.nextInt(channels.size)]),
            )
        return mapper.writeValueAsString(payload)
    }

    private fun missingFieldBody(
        transactionId: String,
        customerId: String,
    ): String {
        val required = listOf("transaction_id", "transaction_type", "amount", "timestamp", "customer_id")
        val toRemove = required[random.nextInt(required.size)]
        val full =
            linkedMapOf<String, Any?>(
                "transaction_id" to transactionId,
                "transaction_type" to validTypes[random.nextInt(validTypes.size)],
                "amount" to Math.round(random.nextDouble(0.01, 10_000.0) * 100.0) / 100.0,
                "timestamp" to Instant.now().toString(),
                "customer_id" to customerId,
            )
        full.remove(toRemove)
        return mapper.writeValueAsString(full)
    }
}

package com.dryrun.loadgen

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PayloadGeneratorTest {
    private val mapper = jacksonObjectMapper()
    private val requiredFields = listOf("transaction_id", "transaction_type", "amount", "timestamp", "customer_id")

    @Test
    fun `proporção de inválidas fica próxima da taxa configurada`() {
        val generator = PayloadGenerator(invalidRate = 0.15, customers = 100, random = Random(42))
        val messages = generator.generate(20_000).toList()
        val invalid = messages.count { !it.valid }
        val ratio = invalid.toDouble() / messages.size
        assertTrue(abs(ratio - 0.15) < 0.02, "proporção observada $ratio deveria ficar perto de 0.15")
    }

    @Test
    fun `taxa zero gera apenas mensagens válidas`() {
        val generator = PayloadGenerator(invalidRate = 0.0, customers = 10, random = Random(1))
        val messages = generator.generate(500).toList()
        assertTrue(messages.all { it.valid })
    }

    @Test
    fun `mensagem válida tem todos os campos obrigatórios em snake_case`() {
        val generator = PayloadGenerator(invalidRate = 0.0, customers = 10, random = Random(7))
        val msg = generator.next(0)
        val json = mapper.readTree(msg.body)
        requiredFields.forEach { field ->
            assertTrue(json.hasNonNull(field), "campo obrigatório $field ausente")
        }
        assertTrue(json.path("amount").asDouble() >= 0)
        assertTrue(json.path("transaction_type").asText() in listOf("PIX", "TED", "DOC"))
        assertTrue(json.path("metadata").path("channel").asText() in listOf("mobile", "web", "agency", "atm"))
        assertEquals(json.path("customer_id").asText(), msg.messageGroupId)
        assertEquals(json.path("transaction_id").asText(), msg.deduplicationId)
        assertNull(msg.invalidKind)
    }

    @Test
    fun `inválidas cobrem os quatro tipos de defeito`() {
        val generator = PayloadGenerator(invalidRate = 1.0, customers = 10, random = Random(3))
        val messages = generator.generate(100).toList()
        val kinds = messages.mapNotNull { it.invalidKind }.toSet()
        assertEquals(InvalidKind.entries.toSet(), kinds)
    }

    @Test
    fun `NEGATIVE_AMOUNT tem amount negativo`() {
        val messages = allInvalid().filter { it.invalidKind == InvalidKind.NEGATIVE_AMOUNT }
        assertTrue(messages.isNotEmpty())
        messages.forEach { msg ->
            val json = mapper.readTree(msg.body)
            assertTrue(json.path("amount").asDouble() < 0)
        }
    }

    @Test
    fun `MISSING_FIELD omite exatamente um campo obrigatório`() {
        val messages = allInvalid().filter { it.invalidKind == InvalidKind.MISSING_FIELD }
        assertTrue(messages.isNotEmpty())
        messages.forEach { msg ->
            val json = mapper.readTree(msg.body)
            val missing = requiredFields.count { !json.hasNonNull(it) }
            assertEquals(1, missing, "esperava exatamente 1 campo ausente em ${msg.body}")
        }
    }

    @Test
    fun `MALFORMED_JSON não é parseável`() {
        val messages = allInvalid().filter { it.invalidKind == InvalidKind.MALFORMED_JSON }
        assertTrue(messages.isNotEmpty())
        messages.forEach { msg ->
            assertFailsWith<Exception> { mapper.readTree(msg.body) as JsonNode }
        }
    }

    @Test
    fun `RULE_DISABLED usa tipo fora de PIX-TED-DOC`() {
        val messages = allInvalid().filter { it.invalidKind == InvalidKind.RULE_DISABLED }
        assertTrue(messages.isNotEmpty())
        messages.forEach { msg ->
            val json = mapper.readTree(msg.body)
            assertTrue(json.path("transaction_type").asText() !in listOf("PIX", "TED", "DOC"))
        }
    }

    private fun allInvalid(): List<GeneratedMessage> =
        PayloadGenerator(invalidRate = 1.0, customers = 10, random = Random(5)).generate(200).toList()
}

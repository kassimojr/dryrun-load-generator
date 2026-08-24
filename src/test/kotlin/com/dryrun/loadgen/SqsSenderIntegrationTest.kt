package com.dryrun.loadgen

import org.junit.jupiter.api.Test
import org.testcontainers.containers.localstack.LocalStackContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.utility.DockerImageName
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.services.sqs.SqsClient
import software.amazon.awssdk.services.sqs.model.CreateQueueRequest
import software.amazon.awssdk.services.sqs.model.QueueAttributeName
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class SqsSenderIntegrationTest {
    companion object {
        @Container
        @JvmStatic
        val localstack: LocalStackContainer =
            LocalStackContainer(DockerImageName.parse("localstack/localstack:3.8"))
                .withServices(LocalStackContainer.Service.SQS)
    }

    private fun client(): SqsClient =
        SqsClient.builder()
            .endpointOverride(localstack.getEndpointOverride(LocalStackContainer.Service.SQS))
            .credentialsProvider(
                StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(localstack.accessKey, localstack.secretKey),
                ),
            )
            .region(software.amazon.awssdk.regions.Region.of(localstack.region))
            .build()

    @Test
    fun `envia lotes de 10 para fila FIFO com atributos batchId e schemaVersion`() {
        client().use { sqs ->
            val queueUrl =
                sqs.createQueue(
                    CreateQueueRequest.builder()
                        .queueName("dryrun-transactions-in-test.fifo")
                        .attributes(
                            mapOf(
                                QueueAttributeName.FIFO_QUEUE to "true",
                                QueueAttributeName.CONTENT_BASED_DEDUPLICATION to "false",
                            ),
                        )
                        .build(),
                ).queueUrl()

            val generator = PayloadGenerator(invalidRate = 0.15, customers = 5, random = Random(11))
            val sender = SqsSender(sqs, queueUrl, batchId = "batch-test-001")
            val result = sender.send(generator.generate(25))

            assertEquals(25, result.sent)
            assertEquals(0, result.failed)

            val received =
                sqs.receiveMessage(
                    ReceiveMessageRequest.builder()
                        .queueUrl(queueUrl)
                        .maxNumberOfMessages(10)
                        .messageAttributeNames("All")
                        .build(),
                ).messages()
            assertTrue(received.isNotEmpty())
            received.forEach { msg ->
                assertEquals("batch-test-001", msg.messageAttributes()["batchId"]?.stringValue())
                assertEquals("1", msg.messageAttributes()["schemaVersion"]?.stringValue())
            }
        }
    }
}

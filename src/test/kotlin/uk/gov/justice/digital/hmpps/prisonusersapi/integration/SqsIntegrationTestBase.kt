package uk.gov.justice.digital.hmpps.prisonusersapi.integration

import com.fasterxml.jackson.databind.ObjectMapper
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.kotlin.await
import org.awaitility.kotlin.matches
import org.awaitility.kotlin.untilCallTo
import org.junit.jupiter.api.BeforeEach
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.json.AutoConfigureJson
import software.amazon.awssdk.services.sqs.model.PurgeQueueRequest
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest
import uk.gov.justice.digital.hmpps.prisonusersapi.service.HMPPSDomainEvent
import uk.gov.justice.digital.hmpps.prisonusersapi.service.HMPPSMessage
import uk.gov.justice.hmpps.sqs.HmppsQueue
import uk.gov.justice.hmpps.sqs.HmppsQueueService
import uk.gov.justice.hmpps.sqs.countMessagesOnQueue

@AutoConfigureJson
abstract class SqsIntegrationTestBase : IntegrationTestBase() {

  init {
    // Resolves an issue where Wiremock keeps previous sockets open from other tests causing connection resets
    System.setProperty("http.keepAlive", "false")
  }

  @Autowired
  protected lateinit var objectMapper: ObjectMapper

  @Autowired
  private lateinit var hmppsQueueService: HmppsQueueService

  protected val testDomainEventQueue by lazy { hmppsQueueService.findByQueueId("test") as HmppsQueue }

  @BeforeEach
  fun cleanQueue() {
    testDomainEventQueue.sqsClient.purgeQueue(
      PurgeQueueRequest.builder().queueUrl(testDomainEventQueue.queueUrl).build(),
    ).get()
    testDomainEventQueue.sqsClient.countMessagesOnQueue(testDomainEventQueue.queueUrl).get()
  }

  fun assertThatDomainEventWasSent(
    eventType: String,
    legacyStaffId: Long,
    username: String? = null,
    description: String? = null,
  ) {
    val rawEvent = getRawDomainEvents(1).single()
    val event = objectMapper.readValue(rawEvent, HMPPSDomainEvent::class.java)
    assertThat(event.eventType).isEqualTo(eventType)
    assertThat(event.additionalInformation?.legacyStaffId).isEqualTo(legacyStaffId)
    description?.let { assertThat(event.description).isEqualTo(it) }
    if (username == null) {
      assertThat(objectMapper.readTree(rawEvent).path("additionalInformation").has("username")).isFalse()
    } else {
      assertThat(event.additionalInformation?.username).isEqualTo(username)
    }
  }

  /**
   * SNS to SQS delivery is asynchronous, so events published by a previous test can arrive after the queue is purged.
   * Pass a [filter] matching only this test's events to ignore any such late arrivals.
   */
  fun getDomainEvents(messageCount: Int = 1, filter: (HMPPSDomainEvent) -> Boolean = { true }): List<HMPPSDomainEvent> = getRawDomainEvents(messageCount) { filter(objectMapper.readValue(it, HMPPSDomainEvent::class.java)) }
    .map { objectMapper.readValue(it, HMPPSDomainEvent::class.java) }

  private fun getRawDomainEvents(messageCount: Int, filter: (String) -> Boolean = { true }): List<String> {
    val sqsClient = testDomainEventQueue.sqsClient

    val messages: MutableList<String> = mutableListOf()
    await untilCallTo {
      messages.addAll(
        sqsClient.receiveMessage(ReceiveMessageRequest.builder().queueUrl(testDomainEventQueue.queueUrl).build())
          .get()
          .messages()
          .map { objectMapper.readValue(it.body(), HMPPSMessage::class.java).Message }
          .filter(filter),
      )
    } matches { messages.size == messageCount }

    return messages
  }
}

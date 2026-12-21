package uk.gov.justice.digital.hmpps.prisonusersapi.integration

import com.fasterxml.jackson.databind.ObjectMapper
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.kotlin.atMost
import org.awaitility.kotlin.await
import org.awaitility.kotlin.matches
import org.awaitility.kotlin.untilCallTo
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.mockito.kotlin.clearInvocations
import org.mockito.kotlin.mockingDetails
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.json.AutoConfigureJson
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import software.amazon.awssdk.services.sqs.model.GetQueueAttributesRequest
import software.amazon.awssdk.services.sqs.model.PurgeQueueRequest
import software.amazon.awssdk.services.sqs.model.QueueAttributeName
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest
import uk.gov.justice.digital.hmpps.prisonusersapi.service.HMPPSDomainEvent
import uk.gov.justice.digital.hmpps.prisonusersapi.service.HMPPSMessage
import uk.gov.justice.digital.hmpps.prisonusersapi.service.SnsService
import uk.gov.justice.hmpps.sqs.HmppsQueue
import uk.gov.justice.hmpps.sqs.HmppsQueueService
import uk.gov.justice.hmpps.sqs.countMessagesOnQueue
import java.time.Duration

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

  @MockitoSpyBean
  private lateinit var snsService: SnsService

  protected val testDomainEventQueue by lazy { hmppsQueueService.findByQueueId("test") as HmppsQueue }

  /**
   * SNS to SQS delivery is asynchronous, so wait until every event published by this test has reached the queue.
   * Otherwise a late event could arrive after the next test has purged the queue and be seen by that test.
   */
  @AfterEach
  fun awaitPublishedEventsDelivered() {
    val publishedCount = mockingDetails(snsService).invocations.count { it.method.name == "publishDomainEvent" }
    clearInvocations(snsService)
    await atMost Duration.ofSeconds(10) untilCallTo { totalMessagesOnQueue() } matches { it!! >= publishedCount }
  }

  private fun totalMessagesOnQueue(): Int = testDomainEventQueue.sqsClient.getQueueAttributes(
    GetQueueAttributesRequest.builder()
      .queueUrl(testDomainEventQueue.queueUrl)
      .attributeNames(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES, QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_NOT_VISIBLE)
      .build(),
  ).get().attributes().values.sumOf { it.toInt() }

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

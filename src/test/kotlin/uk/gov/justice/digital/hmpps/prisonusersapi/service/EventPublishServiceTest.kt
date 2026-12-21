package uk.gov.justice.digital.hmpps.prisonusersapi.service

import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class EventPublishServiceTest {
  private val snsService: SnsService = mock()
  private val clock: Clock = Clock.fixed(Instant.parse("2025-01-15T12:00:00Z"), ZoneOffset.UTC)
  private val eventPublishService = EventPublishService(snsService, clock)

  private val additionalInformation = AdditionalInformation(
    userId = UUID.fromString("7f6c1b9e-2d3a-4c5b-8e9f-0a1b2c3d4e5f"),
    legacyStaffId = 5_000_001L,
    username = "NEW_LSA",
  )

  @Test
  fun `publishes domain event through sns service`() {
    eventPublishService.publishEvent(PrisonUserDomainEventType.USER_CREATED, additionalInformation)

    verify(snsService).publishDomainEvent(
      eventType = PrisonUserDomainEventType.USER_CREATED,
      description = "NEW_LSA ${PrisonUserDomainEventType.USER_CREATED.description}",
      occurredAt = OffsetDateTime.parse("2025-01-15T12:00:00Z"),
      additionalInformation = additionalInformation,
    )
  }

  @Test
  fun `uses legacy staff id in description when username is absent`() {
    val additionalInformationWithoutUsername = additionalInformation.copy(username = null)

    eventPublishService.publishEvent(PrisonUserDomainEventType.USER_NAME_UPDATED, additionalInformationWithoutUsername)

    verify(snsService).publishDomainEvent(
      eventType = PrisonUserDomainEventType.USER_NAME_UPDATED,
      description = "5000001 ${PrisonUserDomainEventType.USER_NAME_UPDATED.description}",
      occurredAt = OffsetDateTime.parse("2025-01-15T12:00:00Z"),
      additionalInformation = additionalInformationWithoutUsername,
    )
  }

  @Test
  fun `does not propagate exception thrown by sns service`() {
    whenever(snsService.publishDomainEvent(any(), any(), any(), any())).doThrow(RuntimeException("SNS unavailable"))

    assertThatCode {
      eventPublishService.publishEvent(PrisonUserDomainEventType.USER_CREATED, additionalInformation)
    }.doesNotThrowAnyException()

    verify(snsService).publishDomainEvent(any(), any(), any(), any())
  }
}

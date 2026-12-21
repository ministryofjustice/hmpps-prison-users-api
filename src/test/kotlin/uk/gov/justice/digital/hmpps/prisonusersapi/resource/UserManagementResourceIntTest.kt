package uk.gov.justice.digital.hmpps.prisonusersapi.resource

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.reactive.server.expectBody
import uk.gov.justice.digital.hmpps.prisonusersapi.config.TestConfig.Companion.FIXED_TIME
import uk.gov.justice.digital.hmpps.prisonusersapi.data.AccountStatus
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserAccountDetails
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserDetails
import uk.gov.justice.digital.hmpps.prisonusersapi.integration.SqsIntegrationTestBase
import uk.gov.justice.digital.hmpps.prisonusersapi.integration.helper.DataBuilder
import uk.gov.justice.digital.hmpps.prisonusersapi.integration.helper.UserLockHelper
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserAccountRepository
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

class UserManagementResourceIntTest(
  @Autowired private val dataBuilder: DataBuilder,
  @Autowired private val userLockHelper: UserLockHelper,
  @Autowired private val userAccountRepository: UserAccountRepository,
) : SqsIntegrationTestBase() {

  @DisplayName("PUT /{username}/unlock-user")
  @Nested
  inner class UnlockUser {
    private var legacyStaffId: Long = 0

    @BeforeEach
    internal fun createUsers() {
      with(dataBuilder) {
        legacyStaffId = generalUser()
          .username("marco.rossi")
          .firstName("Marco")
          .lastName("Rossi")
          .status(AccountStatus.EXPIRED_LOCKED)
          .buildAndSave()
          .user.legacyStaffId
      }
    }

    @AfterEach
    internal fun deleteUsers() {
      dataBuilder.deleteAll()
    }

    @Nested
    inner class Security {
      @Test
      fun `access forbidden when no authority`() {
        webTestClient.put().uri("/users/marco.rossi/unlock-user")
          .exchange()
          .expectStatus().isUnauthorized
      }

      @Test
      fun `access forbidden when no role`() {
        webTestClient.put().uri("/users/marco.rossi/unlock-user")
          .headers(setAuthorisation(roles = listOf()))
          .exchange()
          .expectStatus().isForbidden
      }

      @Test
      fun `get user forbidden with wrong role`() {
        webTestClient.put().uri("/users/marco.rossi/unlock-user")
          .headers(setAuthorisation(roles = listOf("ROLE_BANANAS")))
          .exchange()
          .expectStatus().isForbidden
      }
    }

    @Nested
    inner class Validation {
      @Test
      fun `user name too long`() {
        webTestClient.put().uri("/users/thisusernameiswaytoolongtobevalid/unlock-user")
          .headers(setAuthorisation(roles = listOf("ROLE_MANAGE_NOMIS_USER_ACCOUNT")))
          .exchange()
          .expectStatus().isBadRequest
      }
    }

    @Nested
    inner class Failure {
      @Test
      fun `user not found`() {
        webTestClient.put().uri("/users/not-found/unlock-user")
          .headers(setAuthorisation(roles = listOf("ROLE_MANAGE_NOMIS_USER_ACCOUNT")))
          .exchange()
          .expectStatus().isNotFound
      }

      @Test
      fun `should wait for a concurrent lock on the user before unlocking`() {
        userLockHelper.assertWaitsForUserLock(legacyStaffId) {
          webTestClient.put().uri("/users/marco.rossi/unlock-user")
            .headers(setAuthorisation(roles = listOf("ROLE_MANAGE_NOMIS_USER_ACCOUNT")))
            .exchange()
            .expectStatus().isOk
        }

        webTestClient.get().uri("/users/marco.rossi")
          .headers(setAuthorisation(roles = listOf("ROLE_MANAGE_NOMIS_USER_ACCOUNT")))
          .exchange()
          .expectStatus().isOk
          .expectBody()
          .jsonPath("$.accountNonLocked").isEqualTo(true)
      }

      @Test
      fun `should return conflict and leave user locked when the lock wait times out`() {
        userLockHelper.whileUserLockHeld(legacyStaffId) {
          webTestClient.put().uri("/users/marco.rossi/unlock-user")
            .headers(setAuthorisation(roles = listOf("ROLE_MANAGE_NOMIS_USER_ACCOUNT")))
            .exchange()
            .expectStatus().isEqualTo(409)
            .expectBody()
            .jsonPath("$.status").isEqualTo(409)
            .jsonPath("$.userMessage").isEqualTo("Conflict: Unable to acquire user lock")
        }

        webTestClient.get().uri("/users/marco.rossi")
          .headers(setAuthorisation(roles = listOf("ROLE_MANAGE_NOMIS_USER_ACCOUNT")))
          .exchange()
          .expectStatus().isOk
          .expectBody()
          .jsonPath("$.accountStatus").isEqualTo(AccountStatus.EXPIRED_LOCKED.name)
          .jsonPath("$.accountNonLocked").isEqualTo(false)
      }
    }

    @Nested
    inner class HappyPath {
      @Test
      fun `should unlock user and post correct domain event`() {
        val userAccountDetails = webTestClient.get().uri("/users/marco.rossi")
          .headers(setAuthorisation(roles = listOf("ROLE_MANAGE_NOMIS_USER_ACCOUNT")))
          .exchange()
          .expectStatus().isOk
          .expectBody<UserAccountDetails>()
          .returnResult()
          .responseBody!!

        assertThat(userAccountDetails.accountStatus).isEqualTo(AccountStatus.EXPIRED_LOCKED)
        assertThat(userAccountDetails.accountNonLocked).isEqualTo(false)

        val originalAccount = userAccountRepository.findById("marco.rossi").orElseThrow()
        assertThat(originalAccount.modifiedBy).isNull()
        assertThat(originalAccount.modifiedTimestamp).isNull()
        assertThat(originalAccount.user.modifiedBy).isNull()
        assertThat(originalAccount.user.modifiedTimestamp).isNull()

        webTestClient.put().uri("/users/marco.rossi/unlock-user")
          .headers(setAuthorisation(roles = listOf("ROLE_MANAGE_NOMIS_USER_ACCOUNT")))
          .exchange()
          .expectStatus().isOk
        val updatedAccount = userAccountRepository.findById("marco.rossi").orElseThrow()
        assertThat(updatedAccount.modifiedBy).isEqualTo("AUTH_ADM")
        assertThat(updatedAccount.modifiedTimestamp).isEqualTo(FIXED_TIME)
        assertThat(updatedAccount.user.modifiedBy).isEqualTo("AUTH_ADM")
        assertThat(updatedAccount.user.modifiedTimestamp).isEqualTo(FIXED_TIME)

        webTestClient.get().uri("/users/marco.rossi")
          .headers(setAuthorisation(roles = listOf("ROLE_MANAGE_NOMIS_USER_ACCOUNT")))
          .exchange()
          .expectStatus().isOk
          .expectBody()
          .jsonPath("$.accountStatus").isEqualTo(AccountStatus.OPEN.name)
          .jsonPath("$.accountNonLocked").isEqualTo(true)

        assertThatDomainEventWasSent(
          eventType = "prison-users.user.account.unlocked",
          legacyStaffId = userAccountDetails.staffId,
          username = userAccountDetails.username,
        )
      }
    }
  }

  @DisplayName("PUT /{username}/change-name")
  @Nested
  inner class ChangeName {
    private var legacyStaffId: Long = 0

    @BeforeEach
    internal fun createUser() {
      legacyStaffId = with(dataBuilder) {
        generalUser()
          .username("marco.rossi")
          .firstName("Marco")
          .lastName("Rossi")
          .buildAndSave()
          .user.legacyStaffId
      }
    }

    @AfterEach
    internal fun deleteUsers() {
      dataBuilder.deleteAll()
    }

    @Nested
    inner class Security {
      @Test
      fun `access forbidden when no authority`() {
        webTestClient.put().uri("/users/marco.rossi/change-name")
          .bodyValue(mapOf("firstName" to "Jane", "lastName" to "Smith"))
          .exchange()
          .expectStatus().isUnauthorized
      }

      @Test
      fun `access forbidden when no role`() {
        webTestClient.put().uri("/users/marco.rossi/change-name")
          .headers(setAuthorisation(roles = listOf()))
          .bodyValue(mapOf("firstName" to "Jane", "lastName" to "Smith"))
          .exchange()
          .expectStatus().isForbidden
      }

      @Test
      fun `access forbidden with wrong role`() {
        webTestClient.put().uri("/users/marco.rossi/change-name")
          .headers(setAuthorisation(roles = listOf("ROLE_BANANAS")))
          .bodyValue(mapOf("firstName" to "Jane", "lastName" to "Smith"))
          .exchange()
          .expectStatus().isForbidden
      }
    }

    @Nested
    inner class Validation {
      @Test
      fun `first name must contain only permitted characters`() {
        assertInvalidName(firstName = "Marco Rossi", lastName = "Rossi")
      }

      @Test
      fun `last name must contain only permitted characters`() {
        assertInvalidName(firstName = "Marco", lastName = "Rossi!")
      }

      @Test
      fun `first name must not be empty`() {
        assertInvalidName(firstName = "", lastName = "Rossi")
      }

      @Test
      fun `last name must not be empty`() {
        assertInvalidName(firstName = "Marco", lastName = "")
      }

      @Test
      fun `first name must not exceed 35 characters`() {
        assertInvalidName(firstName = "A".repeat(36), lastName = "Rossi")
      }

      @Test
      fun `last name must not exceed 35 characters`() {
        assertInvalidName(firstName = "Marco", lastName = "A".repeat(36))
      }

      @Test
      fun `username must not exceed 30 characters`() {
        webTestClient.put().uri("/users/thisusernameiswaytoolongtobevalid/change-name")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .bodyValue(mapOf("firstName" to "Marco", "lastName" to "Rossi"))
          .exchange()
          .expectStatus().isBadRequest
      }

      private fun assertInvalidName(firstName: String, lastName: String) {
        webTestClient.put().uri("/users/marco.rossi/change-name")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .bodyValue(mapOf("firstName" to firstName, "lastName" to lastName))
          .exchange()
          .expectStatus().isBadRequest
      }
    }

    @Nested
    inner class Failure {
      @Test
      fun `user not found`() {
        webTestClient.put().uri("/users/not-found/change-name")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .bodyValue(mapOf("firstName" to "Marco", "lastName" to "Rossi"))
          .exchange()
          .expectStatus().isNotFound
      }

      @Test
      fun `should wait for a concurrent lock on the user before changing name`() {
        userLockHelper.assertWaitsForUserLock(legacyStaffId) {
          webTestClient.put().uri("/users/marco.rossi/change-name")
            .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
            .bodyValue(mapOf("firstName" to "Jane", "lastName" to "Smith"))
            .exchange()
            .expectStatus().isOk
        }

        webTestClient.get().uri("/users/marco.rossi")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isOk
          .expectBody()
          .jsonPath("$.firstName").isEqualTo("Jane")
          .jsonPath("$.lastName").isEqualTo("Smith")
      }

      @Test
      fun `should return conflict and leave name unchanged when the lock wait times out`() {
        userLockHelper.whileUserLockHeld(legacyStaffId) {
          webTestClient.put().uri("/users/marco.rossi/change-name")
            .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
            .bodyValue(mapOf("firstName" to "Jane", "lastName" to "Smith"))
            .exchange()
            .expectStatus().isEqualTo(409)
            .expectBody()
            .jsonPath("$.status").isEqualTo(409)
            .jsonPath("$.userMessage").isEqualTo("Conflict: Unable to acquire user lock")
        }

        webTestClient.get().uri("/users/marco.rossi")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isOk
          .expectBody()
          .jsonPath("$.firstName").isEqualTo("Marco")
          .jsonPath("$.lastName").isEqualTo("Rossi")
      }
    }

    @Nested
    inner class HappyPath {
      @Test
      fun `should update user name and publish correct domain event`() {
        val originalUser = userAccountRepository.findById("marco.rossi").orElseThrow().user
        assertThat(originalUser.modifiedBy).isNull()
        assertThat(originalUser.modifiedTimestamp).isNull()

        webTestClient.put().uri("/users/marco.rossi/change-name")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .bodyValue(mapOf("firstName" to "Jane", "lastName" to "O'Neil"))
          .exchange()
          .expectStatus().isOk
          .expectBody<UserDetails>()
          .returnResult()
          .responseBody!!
          .also {
            assertThat(it.firstName).isEqualTo("Jane")
            assertThat(it.lastName).isEqualTo("O'Neil")
            assertThat(it.staffId).isEqualTo(legacyStaffId)
          }
        val updatedUser = userAccountRepository.findById("marco.rossi").orElseThrow().user
        assertThat(updatedUser.modifiedBy).isEqualTo("AUTH_ADM")
        assertThat(updatedUser.modifiedTimestamp).isEqualTo(FIXED_TIME)

        webTestClient.get().uri("/users/marco.rossi")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isOk
          .expectBody()
          .jsonPath("$.firstName").isEqualTo("Jane")
          .jsonPath("$.lastName").isEqualTo("O'neil")

        assertThatDomainEventWasSent(
          eventType = "prison-users.user.name.updated",
          legacyStaffId = legacyStaffId,
          description = "$legacyStaffId Prison user name has been updated",
        )
      }
    }
  }

  @DisplayName("PUT /{username}/change-email")
  @Nested
  inner class ChangeEmail {
    private var legacyStaffId: Long = 0

    @BeforeEach
    internal fun createUser() {
      legacyStaffId = with(dataBuilder) {
        generalUser()
          .username("marco.rossi")
          .firstName("Marco")
          .lastName("Rossi")
          .withPrimaryEmail("marco.rossi@example.com")
          .buildAndSave()
          .user.legacyStaffId
      }
    }

    @AfterEach
    internal fun deleteUsers() {
      dataBuilder.deleteAll()
    }

    @Nested
    inner class Security {
      @Test
      fun `access forbidden when no authority`() {
        webTestClient.put().uri("/users/marco.rossi/change-email")
          .bodyValue("marco.new@example.com")
          .exchange()
          .expectStatus().isUnauthorized
      }

      @Test
      fun `access forbidden when no role`() {
        webTestClient.put().uri("/users/marco.rossi/change-email")
          .headers(setAuthorisation(roles = listOf()))
          .bodyValue("marco.new@example.com")
          .exchange()
          .expectStatus().isForbidden
      }

      @Test
      fun `access forbidden with wrong role`() {
        webTestClient.put().uri("/users/marco.rossi/change-email")
          .headers(setAuthorisation(roles = listOf("ROLE_BANANAS")))
          .bodyValue("marco.new@example.com")
          .exchange()
          .expectStatus().isForbidden
      }
    }

    @Nested
    inner class Validation {
      @Test
      fun `email must be valid`() {
        webTestClient.put().uri("/users/marco.rossi/change-email")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .bodyValue("not-an-email")
          .exchange()
          .expectStatus().isBadRequest
      }

      @Test
      fun `username must not exceed 30 characters`() {
        webTestClient.put().uri("/users/thisusernameiswaytoolongtobevalid/change-email")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .bodyValue("marco.new@example.com")
          .exchange()
          .expectStatus().isBadRequest
      }
    }

    @Nested
    inner class Failure {
      @Test
      fun `user not found`() {
        webTestClient.put().uri("/users/not-found/change-email")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .bodyValue("marco.new@example.com")
          .exchange()
          .expectStatus().isNotFound
      }

      @Test
      fun `should wait for a concurrent lock on the user before changing email`() {
        userLockHelper.assertWaitsForUserLock(legacyStaffId) {
          webTestClient.put().uri("/users/marco.rossi/change-email")
            .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
            .bodyValue("marco.new@example.com")
            .exchange()
            .expectStatus().isOk
        }

        webTestClient.get().uri("/users/marco.rossi")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isOk
          .expectBody()
          .jsonPath("$.primaryEmail").isEqualTo("marco.new@example.com")
      }

      @Test
      fun `should return conflict and leave email unchanged when the lock wait times out`() {
        userLockHelper.whileUserLockHeld(legacyStaffId) {
          webTestClient.put().uri("/users/marco.rossi/change-email")
            .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
            .bodyValue("marco.new@example.com")
            .exchange()
            .expectStatus().isEqualTo(409)
            .expectBody()
            .jsonPath("$.status").isEqualTo(409)
            .jsonPath("$.userMessage").isEqualTo("Conflict: Unable to acquire user lock")
        }

        webTestClient.get().uri("/users/marco.rossi")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isOk
          .expectBody()
          .jsonPath("$.primaryEmail").isEqualTo("marco.rossi@example.com")
      }
    }

    @Nested
    inner class HappyPath {
      @Test
      fun `should handle update using the existing email address`() {
        webTestClient.put().uri("/users/marco.rossi/change-email")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .bodyValue("marco.rossi@example.com")
          .exchange()
          .expectStatus().isOk
          .expectBody<UserDetails>()
          .returnResult()
          .responseBody!!
          .also {
            assertThat(it.primaryEmail).isEqualTo("marco.rossi@example.com")
            assertThat(it.staffId).isEqualTo(legacyStaffId)
          }

        webTestClient.get().uri("/users/marco.rossi")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isOk
          .expectBody()
          .jsonPath("$.primaryEmail").isEqualTo("marco.rossi@example.com")
      }

      @Test
      fun `should update user email and publish correct domain event`() {
        webTestClient.put().uri("/users/marco.rossi/change-email")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .bodyValue("marco.new@example.com")
          .exchange()
          .expectStatus().isOk
          .expectBody<UserDetails>()
          .returnResult()
          .responseBody!!
          .also {
            assertThat(it.firstName).isEqualTo("Marco")
            assertThat(it.lastName).isEqualTo("Rossi")
            assertThat(it.primaryEmail).isEqualTo("marco.new@example.com")
            assertThat(it.staffId).isEqualTo(legacyStaffId)
          }

        webTestClient.get().uri("/users/marco.rossi")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isOk
          .expectBody()
          .jsonPath("$.primaryEmail").isEqualTo("marco.new@example.com")

        assertThatDomainEventWasSent(
          eventType = "prison-users.user.email.updated",
          legacyStaffId = legacyStaffId,
          description = "$legacyStaffId Prison user email has been updated",
        )
      }

      @Test
      fun `should store email in lower case`() {
        webTestClient.put().uri("/users/marco.rossi/change-email")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .bodyValue("Marco.New@Example.COM")
          .exchange()
          .expectStatus().isOk
          .expectBody()
          .jsonPath("$.primaryEmail").isEqualTo("marco.new@example.com")

        webTestClient.get().uri("/users/marco.rossi")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isOk
          .expectBody()
          .jsonPath("$.primaryEmail").isEqualTo("marco.new@example.com")
      }
    }
  }

  @DisplayName("POST /{username}/record-sign-in")
  @Nested
  inner class RecordSignIn {
    private val previousLogon = LocalDateTime.of(2024, 1, 1, 10, 30)
    private var legacyStaffId: Long = 0

    @BeforeEach
    internal fun createUser() {
      legacyStaffId = with(dataBuilder) {
        generalUser()
          .username("marco.rossi")
          .withLastLogonDate(previousLogon)
          .buildAndSave()
          .user.legacyStaffId
      }
    }

    @AfterEach
    internal fun deleteUser() {
      dataBuilder.deleteAll()
    }

    @Nested
    inner class Security {
      @Test
      fun `requires authentication`() {
        webTestClient.post().uri("/users/marco.rossi/record-sign-in")
          .exchange()
          .expectStatus().isUnauthorized
        assertThat(userAccountRepository.findById("marco.rossi").orElseThrow().lastLoggedIn).isEqualTo(previousLogon)
      }

      @Test
      fun `requires a role`() {
        webTestClient.post().uri("/users/marco.rossi/record-sign-in")
          .headers(setAuthorisation(roles = listOf()))
          .exchange()
          .expectStatus().isForbidden
        assertThat(userAccountRepository.findById("marco.rossi").orElseThrow().lastLoggedIn).isEqualTo(previousLogon)
      }

      @Test
      fun `rejects incorrect role`() {
        webTestClient.post().uri("/users/marco.rossi/record-sign-in")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isForbidden
        assertThat(userAccountRepository.findById("marco.rossi").orElseThrow().lastLoggedIn).isEqualTo(previousLogon)
      }
    }

    @Nested
    inner class Validation {
      @Test
      fun `username must not exceed 30 characters`() {
        webTestClient.post().uri("/users/${"a".repeat(31)}/record-sign-in")
          .headers(setAuthorisation(roles = listOf("ROLE_MANAGE_NOMIS_USER_ACCOUNT")))
          .exchange()
          .expectStatus().isBadRequest
          .expectBody()
          .jsonPath("$.status").isEqualTo(400)
          .jsonPath("$.userMessage").value<String> { assertThat(it).contains("username must be between 1 and 30") }
      }
    }

    @Nested
    inner class Failure {
      @Test
      fun `user not found`() {
        webTestClient.post().uri("/users/not-found/record-sign-in")
          .headers(setAuthorisation(roles = listOf("ROLE_MANAGE_NOMIS_USER_ACCOUNT")))
          .exchange()
          .expectStatus().isNotFound
          .expectBody()
          .jsonPath("$.status").isEqualTo(404)
          .jsonPath("$.userMessage").isEqualTo("User not found: User not-found not found")
        assertThat(userAccountRepository.findById("marco.rossi").orElseThrow().lastLoggedIn).isEqualTo(previousLogon)
      }

      @Test
      fun `waits for a concurrent lock on the user before recording sign-in`() {
        userLockHelper.assertWaitsForUserLock(legacyStaffId) {
          webTestClient.post().uri("/users/marco.rossi/record-sign-in")
            .headers(setAuthorisation(roles = listOf("ROLE_MANAGE_NOMIS_USER_ACCOUNT")))
            .exchange()
            .expectStatus().isOk
        }

        assertThat(userAccountRepository.findById("marco.rossi").orElseThrow().lastLoggedIn).isEqualTo(FIXED_TIME)
      }

      @Test
      fun `returns conflict and leaves last logon unchanged when the lock wait times out`() {
        userLockHelper.whileUserLockHeld(legacyStaffId) {
          webTestClient.post().uri("/users/marco.rossi/record-sign-in")
            .headers(setAuthorisation(roles = listOf("ROLE_MANAGE_NOMIS_USER_ACCOUNT")))
            .exchange()
            .expectStatus().isEqualTo(409)
            .expectBody()
            .jsonPath("$.status").isEqualTo(409)
            .jsonPath("$.userMessage").isEqualTo("Conflict: Unable to acquire user lock")
        }

        assertThat(userAccountRepository.findById("marco.rossi").orElseThrow().lastLoggedIn).isEqualTo(previousLogon)
      }
    }

    @Nested
    inner class HappyPath {
      @Test
      fun `updates last login and publishes the domain event`() {
        val originalAccount = userAccountRepository.findById("marco.rossi").orElseThrow()
        assertThat(originalAccount.lastLoggedIn).isEqualTo(previousLogon)
        assertThat(originalAccount.modifiedBy).isNull()
        assertThat(originalAccount.modifiedTimestamp).isNull()
        val userId = originalAccount.user.userId

        webTestClient.post().uri("/users/marco.rossi/record-sign-in")
          .headers(setAuthorisation(roles = listOf("ROLE_MANAGE_NOMIS_USER_ACCOUNT")))
          .exchange()
          .expectStatus().isOk
          .expectBody().isEmpty

        val updatedAccount = userAccountRepository.findById("marco.rossi").orElseThrow()
        assertThat(updatedAccount.lastLoggedIn).isEqualTo(FIXED_TIME)
        assertThat(updatedAccount.modifiedBy).isEqualTo("AUTH_ADM")
        assertThat(updatedAccount.modifiedTimestamp).isEqualTo(FIXED_TIME)
        val event = getDomainEvents().single()
        assertThat(event.eventType).isEqualTo("prison-users.user.logon.date.recorded")
        assertThat(event.version).isEqualTo(1)
        assertThat(OffsetDateTime.parse(event.occurredAt)).isEqualTo(FIXED_TIME.atOffset(ZoneOffset.UTC))
        assertThat(event.description).isEqualTo("marco.rossi Prison user logon date has been recorded")
        assertThat(event.additionalInformation?.userId).isEqualTo(userId)
        assertThat(event.additionalInformation?.legacyStaffId).isEqualTo(legacyStaffId)
        assertThat(event.additionalInformation?.username).isEqualTo("marco.rossi")
      }

      @Test
      fun `records first sign in for a username of 30 characters`() {
        val username = "a".repeat(30)
        val account = with(dataBuilder) {
          generalUser()
            .username(username)
            .legacyStaffId(654321)
            .buildAndSave()
        }
        assertThat(account.lastLoggedIn).isNull()
        assertThat(account.modifiedBy).isNull()
        assertThat(account.modifiedTimestamp).isNull()

        webTestClient.post().uri("/users/$username/record-sign-in")
          .headers(setAuthorisation(roles = listOf("ROLE_MANAGE_NOMIS_USER_ACCOUNT")))
          .exchange()
          .expectStatus().isOk
          .expectBody().isEmpty

        val updatedAccount = userAccountRepository.findById(username).orElseThrow()
        assertThat(updatedAccount.lastLoggedIn).isEqualTo(FIXED_TIME)
        assertThat(updatedAccount.modifiedBy).isEqualTo("AUTH_ADM")
        assertThat(updatedAccount.modifiedTimestamp).isEqualTo(FIXED_TIME)
        val event = getDomainEvents().single()
        assertThat(event.eventType).isEqualTo("prison-users.user.logon.date.recorded")
        assertThat(event.additionalInformation?.userId).isEqualTo(account.user.userId)
        assertThat(event.additionalInformation?.legacyStaffId).isEqualTo(654321)
        assertThat(event.additionalInformation?.username).isEqualTo(username)
      }
    }
  }
}

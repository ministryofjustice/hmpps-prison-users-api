package uk.gov.justice.digital.hmpps.prisonusersapi.resource

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.transaction.support.TransactionTemplate
import uk.gov.justice.digital.hmpps.prisonusersapi.config.TestConfig.Companion.FIXED_TIME
import uk.gov.justice.digital.hmpps.prisonusersapi.integration.SqsIntegrationTestBase
import uk.gov.justice.digital.hmpps.prisonusersapi.integration.helper.DataBuilder
import uk.gov.justice.digital.hmpps.prisonusersapi.integration.helper.UserLockHelper
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserCaseloadMember
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserCaseloadMemberId
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.CaseloadRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserAccountRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserCaseloadMemberRepository
import uk.gov.justice.hmpps.sqs.countMessagesOnQueue
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

class UserCaseloadManagementResourceIntTest(
  @Autowired private val dataBuilder: DataBuilder,
  @Autowired private val userAccountRepository: UserAccountRepository,
  @Autowired private val userCaseloadMemberRepository: UserCaseloadMemberRepository,
  @Autowired private val caseloadRepository: CaseloadRepository,
  @Autowired private val transactionTemplate: TransactionTemplate,
  @Autowired private val userLockHelper: UserLockHelper,
) : SqsIntegrationTestBase() {

  @DisplayName("GET /users/{username}/caseloads")
  @Nested
  inner class GetCaseloadsByUsername {
    @BeforeEach
    internal fun createUsers() {
      with(dataBuilder) {
        generalUser()
          .username("CASELOAD_USER1")
          .firstName("CASELOAD")
          .lastName("USER1")
          .atPrisons("BXI", "WWI")
          .buildAndSave()
      }
    }

    @AfterEach
    internal fun deleteAll() = dataBuilder.deleteAll()

    @Test
    fun `access forbidden when no authority`() {
      webTestClient.get().uri("/users/CASELOAD_USER1/caseloads")
        .exchange()
        .expectStatus().isUnauthorized
    }

    @Test
    fun `access forbidden when no role`() {
      webTestClient.get().uri("/users/CASELOAD_USER1/caseloads")
        .headers(setAuthorisation(roles = listOf()))
        .exchange()
        .expectStatus().isForbidden
    }

    @Test
    fun `get user forbidden with wrong role`() {
      webTestClient.get().uri("/users/CASELOAD_USER1/caseloads")
        .headers(setAuthorisation(roles = listOf("ROLE_BANANAS")))
        .exchange()
        .expectStatus().isForbidden
    }

    @Test
    fun `get user with caseloads not found`() {
      webTestClient.get().uri("/users/dummy/caseloads")
        .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
        .exchange()
        .expectStatus().isNotFound
    }

    @Test
    fun `get user with caseloads`() {
      webTestClient.get().uri("/users/CASELOAD_USER1/caseloads")
        .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("username").isEqualTo("CASELOAD_USER1")
        .jsonPath("activeCaseload.id").isEqualTo("BXI")
        .jsonPath("$.caseloads[?(@.id == 'NWEB')]").doesNotExist()
        .jsonPath("$.caseloads[?(@.id == 'BXI')]").exists()
        .jsonPath("$.caseloads[?(@.id == 'WWI')]").exists()

      webTestClient.get().uri("/users/CASELOAD_USER1/caseloads")
        .headers(setAuthorisation(roles = listOf("ROLE_VIEW_NOMIS_STAFF_DETAILS")))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("username").isEqualTo("CASELOAD_USER1")
        .jsonPath("activeCaseload.id").isEqualTo("BXI")
        .jsonPath("$.caseloads[?(@.id == 'NWEB')]").doesNotExist()
        .jsonPath("$.caseloads[?(@.id == 'BXI')]").exists()
        .jsonPath("$.caseloads[?(@.id =='WWI')]").exists()
    }
  }

  @DisplayName("PUT /users/{username}/default-caseload/{defaultCaseloadId}")
  @Nested
  inner class SetDefaultCaseload {
    private var legacyStaffId: Long = 0
    private lateinit var userId: UUID

    @BeforeEach
    fun createUser() {
      val account = dataBuilder.generalUser()
        .username("CASELOAD_USER1")
        .atPrisons("BXI", "WWI")
        .buildAndSave()
      legacyStaffId = account.user.legacyStaffId
      userId = account.user.userId!!
    }

    @AfterEach
    fun deleteUser() = dataBuilder.deleteAll()

    @Nested
    inner class Security {
      @Test
      fun `requires authentication`() {
        webTestClient.put().uri("/users/CASELOAD_USER1/default-caseload/WWI")
          .exchange()
          .expectStatus().isUnauthorized
      }

      @Test
      fun `forbidden without a role`() {
        webTestClient.put().uri("/users/CASELOAD_USER1/default-caseload/WWI")
          .headers(setAuthorisation(roles = emptyList()))
          .exchange()
          .expectStatus().isForbidden
      }

      @Test
      fun `forbidden with a read only role`() {
        webTestClient.put().uri("/users/CASELOAD_USER1/default-caseload/WWI")
          .headers(setAuthorisation(roles = listOf("ROLE_VIEW_NOMIS_STAFF_DETAILS")))
          .exchange()
          .expectStatus().isForbidden
      }
    }

    @Nested
    inner class Validation {
      @Test
      fun `username must not exceed 30 characters`() {
        assertInvalidRequest("A".repeat(31), "WWI", "Username must be between 1 and 30")
      }

      @Test
      fun `caseload id must contain at least 3 characters`() {
        assertInvalidRequest("CASELOAD_USER1", "WW", "Caseload must be between 3 and 6")
      }

      @Test
      fun `caseload id must not exceed 6 characters`() {
        assertInvalidRequest("CASELOAD_USER1", "A".repeat(7), "Caseload must be between 3 and 6")
      }

      private fun assertInvalidRequest(username: String, caseloadId: String, message: String) {
        webTestClient.put().uri("/users/$username/default-caseload/$caseloadId")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isBadRequest
          .expectBody()
          .jsonPath("$.userMessage").value<String> { assertThat(it).contains(message) }
      }
    }

    @Nested
    inner class Failure {
      @Test
      fun `user not found`() {
        webTestClient.put().uri("/users/NOT_FOUND/default-caseload/WWI")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isNotFound
          .expectBody()
          .jsonPath("$.developerMessage").isEqualTo("User NOT_FOUND not found")
      }

      @Test
      fun `caseload not found leaves account unchanged`() {
        webTestClient.put().uri("/users/CASELOAD_USER1/default-caseload/ZZZZZZ")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isNotFound
          .expectBody()
          .jsonPath("$.developerMessage").isEqualTo("Caseload ZZZZZZ not found")

        assertAccountUnchanged()
      }

      @Test
      fun `caseload not accessible to user leaves account unchanged`() {
        webTestClient.put().uri("/users/CASELOAD_USER1/default-caseload/LEI")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isBadRequest
          .expectBody()
          .jsonPath("$.status").isEqualTo(400)
          .jsonPath("$.userMessage").isEqualTo("Validation failure: Active caseload LEI not found in user accessible caseloads for user CASELOAD_USER1")
          .jsonPath("$.developerMessage").isEqualTo("Active caseload LEI not found in user accessible caseloads for user CASELOAD_USER1")

        assertAccountUnchanged()
      }

      @Test
      fun `waits for a concurrent lock on the user before updating`() {
        userLockHelper.assertWaitsForUserLock(legacyStaffId) {
          webTestClient.put().uri("/users/CASELOAD_USER1/default-caseload/WWI")
            .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
            .exchange()
            .expectStatus().isOk
        }

        assertThat(userAccountRepository.findById("CASELOAD_USER1").orElseThrow().activeCaseload?.id).isEqualTo("WWI")
      }

      @Test
      fun `returns conflict and leaves account unchanged when the lock wait times out`() {
        userLockHelper.whileUserLockHeld(legacyStaffId) {
          webTestClient.put().uri("/users/CASELOAD_USER1/default-caseload/WWI")
            .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
            .exchange()
            .expectStatus().isEqualTo(409)
            .expectBody()
            .jsonPath("$.status").isEqualTo(409)
            .jsonPath("$.userMessage").isEqualTo("Conflict: Unable to acquire user lock")
        }

        assertAccountUnchanged()
      }

      private fun assertAccountUnchanged() {
        val account = userAccountRepository.findById("CASELOAD_USER1").orElseThrow()
        assertThat(account.activeCaseload?.id).isEqualTo("BXI")
        assertThat(account.modifiedBy).isNull()
        assertThat(account.modifiedTimestamp).isNull()
      }
    }

    @Nested
    inner class HappyPath {
      @Test
      fun `admin role can update active caseload and publish event`() {
        assertCaseloadUpdated("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")
      }

      @Test
      fun `maintain roles role can update active caseload and publish event`() {
        assertCaseloadUpdated("ROLE_MAINTAIN_ACCESS_ROLES")
      }

      private fun assertCaseloadUpdated(role: String) {
        val originalAccount = userAccountRepository.findById("CASELOAD_USER1").orElseThrow()
        assertThat(originalAccount.activeCaseload?.id).isEqualTo("BXI")
        assertThat(originalAccount.modifiedBy).isNull()
        assertThat(originalAccount.modifiedTimestamp).isNull()

        webTestClient.put().uri("/users/CASELOAD_USER1/default-caseload/WWI")
          .headers(setAuthorisation(username = "CASELOAD_ADMIN", roles = listOf(role)))
          .exchange()
          .expectStatus().isOk
          .expectBody()
          .jsonPath("$.username").isEqualTo("CASELOAD_USER1")
          .jsonPath("$.active").isEqualTo(true)
          .jsonPath("$.accountType").isEqualTo("GENERAL")
          .jsonPath("$.activeCaseload.id").isEqualTo("WWI")
          .jsonPath("$.caseloads[?(@.id == 'BXI')]").exists()
          .jsonPath("$.caseloads[?(@.id == 'WWI')]").exists()

        val updatedAccount = userAccountRepository.findById("CASELOAD_USER1").orElseThrow()
        assertThat(updatedAccount.activeCaseload?.id).isEqualTo("WWI")
        assertThat(updatedAccount.modifiedBy).isEqualTo("CASELOAD_ADMIN")
        assertThat(updatedAccount.modifiedTimestamp).isEqualTo(FIXED_TIME)

        val event = getDomainEvents().single()
        assertThat(event.eventType).isEqualTo("prison-users.user.active.caseload.updated")
        assertThat(event.additionalInformation?.userId).isEqualTo(userId)
        assertThat(event.additionalInformation?.legacyStaffId).isEqualTo(legacyStaffId)
        assertThat(event.additionalInformation?.username).isEqualTo("CASELOAD_USER1")
        assertThat(event.description).isEqualTo("CASELOAD_USER1 Prison user active caseload has been updated")
        assertThat(event.version).isEqualTo(1)
      }
    }
  }

  @DisplayName("POST /users/{username}/caseloads")
  @Nested
  inner class AddCaseloads {
    private var legacyStaffId: Long = 0
    private lateinit var userId: UUID

    @BeforeEach
    fun createUser() {
      val account = dataBuilder.generalUser()
        .username("CASELOAD_USER1")
        .atPrisons("BXI", "WWI")
        .buildAndSave()
      legacyStaffId = account.user.legacyStaffId
      userId = account.user.userId!!
    }

    @AfterEach
    fun deleteUser() = dataBuilder.deleteAll()

    @Nested
    inner class Security {
      @Test
      fun `requires authentication`() {
        webTestClient.post().uri("/users/CASELOAD_USER1/caseloads")
          .bodyValue(listOf("LEI"))
          .exchange()
          .expectStatus().isUnauthorized
      }

      @Test
      fun `forbidden without a role`() {
        webTestClient.post().uri("/users/CASELOAD_USER1/caseloads")
          .headers(setAuthorisation(roles = emptyList()))
          .bodyValue(listOf("LEI"))
          .exchange()
          .expectStatus().isForbidden
      }

      @Test
      fun `forbidden with maintain roles without admin`() {
        webTestClient.post().uri("/users/CASELOAD_USER1/caseloads")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES")))
          .bodyValue(listOf("LEI"))
          .exchange()
          .expectStatus().isForbidden
      }

      @Test
      fun `forbidden with a read only role`() {
        webTestClient.post().uri("/users/CASELOAD_USER1/caseloads")
          .headers(setAuthorisation(roles = listOf("ROLE_VIEW_NOMIS_STAFF_DETAILS")))
          .bodyValue(listOf("LEI"))
          .exchange()
          .expectStatus().isForbidden
      }
    }

    @Nested
    inner class Validation {
      @Test
      fun `username must not exceed 30 characters`() {
        webTestClient.post().uri("/users/${"A".repeat(31)}/caseloads")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .bodyValue(listOf("LEI"))
          .exchange()
          .expectStatus().isBadRequest
          .expectBody()
          .jsonPath("$.userMessage").value<String> { assertThat(it).contains("Username must be between 1 and 30") }
      }

      @Test
      fun `missing request body is rejected`() {
        webTestClient.post().uri("/users/CASELOAD_USER1/caseloads")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .contentType(MediaType.APPLICATION_JSON)
          .exchange()
          .expectStatus().isBadRequest
      }

      @Test
      fun `request body must be an array`() {
        webTestClient.post().uri("/users/CASELOAD_USER1/caseloads")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .contentType(MediaType.APPLICATION_JSON)
          .bodyValue("""{"caseloads":["LEI"]}""")
          .exchange()
          .expectStatus().isBadRequest
      }

      @Test
      fun `empty caseload list is rejected`() {
        assertInvalidCaseloads("[]", "must not be empty")
      }

      @Test
      fun `null caseload id is rejected`() {
        assertInvalidCaseloads("""["LEI",null]""", "must not be blank")
      }

      @Test
      fun `empty caseload id is rejected`() {
        assertInvalidCaseloads("""["LEI",""]""", "must not be blank")
      }

      @Test
      fun `whitespace caseload id is rejected`() {
        assertInvalidCaseloads("""["LEI","   "]""", "must not be blank")
      }

      private fun assertInvalidCaseloads(body: String, message: String) {
        webTestClient.post().uri("/users/CASELOAD_USER1/caseloads")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .contentType(MediaType.APPLICATION_JSON)
          .bodyValue(body)
          .exchange()
          .expectStatus().isBadRequest
          .expectBody()
          .jsonPath("$.userMessage").value<String> { assertThat(it).contains(message) }

        val account = userAccountRepository.findAllByUserUserId(userId).single()
        assertThat(account.userAccessibleCaseloads.map { it.id.caseloadId }).containsExactlyInAnyOrder("BXI", "WWI")
      }
    }

    @Nested
    inner class Failure {
      @Test
      fun `user not found`() {
        webTestClient.post().uri("/users/NOT_FOUND/caseloads")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .bodyValue(listOf("LEI"))
          .exchange()
          .expectStatus().isNotFound
          .expectBody()
          .jsonPath("$.developerMessage").isEqualTo("User NOT_FOUND not found")
      }

      @Test
      fun `unknown caseload rolls back earlier additions`() {
        webTestClient.post().uri("/users/CASELOAD_USER1/caseloads")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .bodyValue(listOf("LEI", "ZZZZZZ"))
          .exchange()
          .expectStatus().isNotFound
          .expectBody()
          .jsonPath("$.developerMessage").isEqualTo("Caseload ZZZZZZ not found")

        assertAccountUnchanged()
      }

      @Test
      fun `existing caseload rolls back earlier additions`() {
        webTestClient.post().uri("/users/CASELOAD_USER1/caseloads")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .bodyValue(listOf("LEI", "BXI"))
          .exchange()
          .expectStatus().isEqualTo(409)
          .expectBody()
          .jsonPath("$.developerMessage").isEqualTo("User CASELOAD_USER1 already has access to caseload BXI")

        assertAccountUnchanged()
      }

      @Test
      fun `duplicate caseload in request rolls back additions`() {
        webTestClient.post().uri("/users/CASELOAD_USER1/caseloads")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .bodyValue(listOf("LEI", "LEI"))
          .exchange()
          .expectStatus().isEqualTo(409)
          .expectBody()
          .jsonPath("$.developerMessage").isEqualTo("User CASELOAD_USER1 already has access to caseload LEI")

        assertAccountUnchanged()
      }

      @Test
      fun `waits for a concurrent lock on the user before updating`() {
        userLockHelper.assertWaitsForUserLock(legacyStaffId) {
          webTestClient.post().uri("/users/CASELOAD_USER1/caseloads")
            .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
            .bodyValue(listOf("LEI"))
            .exchange()
            .expectStatus().isCreated
        }

        assertThat(userAccountRepository.findAllByUserUserId(userId).single().userAccessibleCaseloads.map { it.id.caseloadId })
          .containsExactlyInAnyOrder("BXI", "WWI", "LEI")
      }

      @Test
      fun `returns conflict and leaves account unchanged when the lock wait times out`() {
        userLockHelper.whileUserLockHeld(legacyStaffId) {
          webTestClient.post().uri("/users/CASELOAD_USER1/caseloads")
            .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
            .bodyValue(listOf("LEI"))
            .exchange()
            .expectStatus().isEqualTo(409)
            .expectBody()
            .jsonPath("$.status").isEqualTo(409)
            .jsonPath("$.userMessage").isEqualTo("Conflict: Unable to acquire user lock")
        }

        assertAccountUnchanged()
      }

      private fun assertAccountUnchanged() {
        val account = userAccountRepository.findAllByUserUserId(userId).single()
        assertThat(account.activeCaseload?.id).isEqualTo("BXI")
        assertThat(account.userAccessibleCaseloads.map { it.id.caseloadId }).containsExactlyInAnyOrder("BXI", "WWI")
        assertThat(account.modifiedBy).isNull()
        assertThat(account.modifiedTimestamp).isNull()
      }
    }

    @Nested
    inner class HappyPath {
      @Test
      fun `admin can add multiple caseloads and publish event`() {
        webTestClient.post().uri("/users/CASELOAD_USER1/caseloads")
          .headers(setAuthorisation(username = "CASELOAD_ADMIN", roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .bodyValue(listOf("LEI", "MDI"))
          .exchange()
          .expectStatus().isCreated
          .expectBody()
          .jsonPath("$.username").isEqualTo("CASELOAD_USER1")
          .jsonPath("$.active").isEqualTo(true)
          .jsonPath("$.accountType").isEqualTo("GENERAL")
          .jsonPath("$.activeCaseload.id").isEqualTo("BXI")
          .jsonPath("$.caseloads.length()").isEqualTo(4)
          .jsonPath("$.caseloads[?(@.id == 'BXI')]").exists()
          .jsonPath("$.caseloads[?(@.id == 'WWI')]").exists()
          .jsonPath("$.caseloads[?(@.id == 'LEI')]").exists()
          .jsonPath("$.caseloads[?(@.id == 'MDI')]").exists()

        val account = userAccountRepository.findAllByUserUserId(userId).single()
        assertThat(account.activeCaseload?.id).isEqualTo("BXI")
        assertThat(account.userAccessibleCaseloads.map { it.id.caseloadId }).containsExactlyInAnyOrder("BXI", "WWI", "LEI", "MDI")
        assertThat(account.modifiedBy).isEqualTo("CASELOAD_ADMIN")
        assertThat(account.modifiedTimestamp).isEqualTo(FIXED_TIME)
        account.userAccessibleCaseloads.filter { it.id.caseloadId in listOf("LEI", "MDI") }.forEach {
          assertThat(it.createdBy).isEqualTo("CASELOAD_ADMIN")
          assertThat(it.createdTimestamp).isEqualTo(FIXED_TIME)
        }

        val event = getDomainEvents().single()
        assertThat(event.eventType).isEqualTo("prison-users.user.accessible.caseloads.updated")
        assertThat(event.additionalInformation?.userId).isEqualTo(userId)
        assertThat(event.additionalInformation?.legacyStaffId).isEqualTo(legacyStaffId)
        assertThat(event.additionalInformation?.username).isEqualTo("CASELOAD_USER1")
        assertThat(event.description).isEqualTo("CASELOAD_USER1 Prison user accessible caseloads have been updated, can also include active caseload update")
        assertThat(event.version).isEqualTo(1)
      }
    }
  }

  @DisplayName("POST /users/{username}/caseloads/{caseloadId}")
  @Nested
  inner class AddCaseload {
    private var legacyStaffId: Long = 0
    private lateinit var userId: UUID

    @BeforeEach
    fun createUser() {
      val account = dataBuilder.generalUser()
        .username("CASELOAD_USER1")
        .atPrisons("BXI", "WWI")
        .buildAndSave()
      legacyStaffId = account.user.legacyStaffId
      userId = account.user.userId!!
    }

    @AfterEach
    fun deleteUser() = dataBuilder.deleteAll()

    @Nested
    inner class Security {
      @Test
      fun `requires authentication`() {
        webTestClient.post().uri("/users/CASELOAD_USER1/caseloads/LEI")
          .exchange()
          .expectStatus().isUnauthorized

        assertAccountUnchanged()
      }

      @Test
      fun `forbidden without a role`() {
        webTestClient.post().uri("/users/CASELOAD_USER1/caseloads/LEI")
          .headers(setAuthorisation(roles = emptyList()))
          .exchange()
          .expectStatus().isForbidden

        assertAccountUnchanged()
      }

      @Test
      fun `forbidden with maintain roles without admin`() {
        webTestClient.post().uri("/users/CASELOAD_USER1/caseloads/LEI")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES")))
          .exchange()
          .expectStatus().isForbidden

        assertAccountUnchanged()
      }

      @Test
      fun `forbidden with a read only role`() {
        webTestClient.post().uri("/users/CASELOAD_USER1/caseloads/LEI")
          .headers(setAuthorisation(roles = listOf("ROLE_VIEW_NOMIS_STAFF_DETAILS")))
          .exchange()
          .expectStatus().isForbidden

        assertAccountUnchanged()
      }
    }

    @Nested
    inner class Validation {
      @Test
      fun `username must not exceed 30 characters`() {
        assertInvalidRequest("/users/${"A".repeat(31)}/caseloads/LEI", "Username must be between 1 and 30")
      }

      @Test
      fun `caseload id must be at least 3 characters`() {
        assertInvalidRequest("/users/CASELOAD_USER1/caseloads/LE", "Caseload must be between 3 and 6")
      }

      @Test
      fun `caseload id must not exceed 6 characters`() {
        assertInvalidRequest("/users/CASELOAD_USER1/caseloads/ABCDEFG", "Caseload must be between 3 and 6")
      }

      private fun assertInvalidRequest(uri: String, message: String) {
        webTestClient.post().uri(uri)
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isBadRequest
          .expectBody()
          .jsonPath("$.userMessage").value<String> { assertThat(it).contains(message) }

        assertAccountUnchanged()
      }
    }

    @Nested
    inner class Failure {
      @Test
      fun `user not found`() {
        webTestClient.post().uri("/users/NOT_FOUND/caseloads/LEI")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isNotFound
          .expectBody()
          .jsonPath("$.developerMessage").isEqualTo("User NOT_FOUND not found")

        assertAccountUnchanged()
      }

      @Test
      fun `unknown caseload`() {
        webTestClient.post().uri("/users/CASELOAD_USER1/caseloads/ZZZZZZ")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isNotFound
          .expectBody()
          .jsonPath("$.developerMessage").isEqualTo("Caseload ZZZZZZ not found")

        assertAccountUnchanged()
      }

      @Test
      fun `caseload already accessible`() {
        webTestClient.post().uri("/users/CASELOAD_USER1/caseloads/BXI")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isEqualTo(409)
          .expectBody()
          .jsonPath("$.developerMessage").isEqualTo("User CASELOAD_USER1 already has access to caseload BXI")

        assertAccountUnchanged()
      }

      @Test
      fun `waits for a concurrent lock on the user before updating`() {
        userLockHelper.assertWaitsForUserLock(legacyStaffId) {
          webTestClient.post().uri("/users/CASELOAD_USER1/caseloads/LEI")
            .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
            .exchange()
            .expectStatus().isCreated
        }

        assertThat(userAccountRepository.findAllByUserUserId(userId).single().userAccessibleCaseloads.map { it.id.caseloadId })
          .containsExactlyInAnyOrder("BXI", "WWI", "LEI")
      }

      @Test
      fun `returns conflict and leaves account unchanged when the lock wait times out`() {
        userLockHelper.whileUserLockHeld(legacyStaffId) {
          webTestClient.post().uri("/users/CASELOAD_USER1/caseloads/LEI")
            .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
            .exchange()
            .expectStatus().isEqualTo(409)
            .expectBody()
            .jsonPath("$.status").isEqualTo(409)
            .jsonPath("$.userMessage").isEqualTo("Conflict: Unable to acquire user lock")
        }

        assertAccountUnchanged()
      }
    }

    @Nested
    inner class HappyPath {
      @Test
      fun `admin can add a caseload and publish event`() {
        webTestClient.post().uri("/users/CASELOAD_USER1/caseloads/LEI")
          .headers(setAuthorisation(username = "CASELOAD_ADMIN", roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isCreated
          .expectBody()
          .jsonPath("$.username").isEqualTo("CASELOAD_USER1")
          .jsonPath("$.active").isEqualTo(true)
          .jsonPath("$.accountType").isEqualTo("GENERAL")
          .jsonPath("$.activeCaseload.id").isEqualTo("BXI")
          .jsonPath("$.caseloads.length()").isEqualTo(3)
          .jsonPath("$.caseloads[?(@.id == 'NWEB')]").doesNotExist()
          .jsonPath("$.caseloads[?(@.id == 'BXI')]").exists()
          .jsonPath("$.caseloads[?(@.id == 'WWI')]").exists()
          .jsonPath("$.caseloads[?(@.id == 'LEI')]").exists()

        val account = userAccountRepository.findAllByUserUserId(userId).single()
        assertThat(account.activeCaseload?.id).isEqualTo("BXI")
        assertThat(account.userAccessibleCaseloads.map { it.id.caseloadId }).containsExactlyInAnyOrder("BXI", "WWI", "LEI")
        assertThat(account.modifiedBy).isEqualTo("CASELOAD_ADMIN")
        assertThat(account.modifiedTimestamp).isEqualTo(FIXED_TIME)
        with(account.userAccessibleCaseloads.single { it.id.caseloadId == "LEI" }) {
          assertThat(createdBy).isEqualTo("CASELOAD_ADMIN")
          assertThat(createdTimestamp).isEqualTo(FIXED_TIME)
        }

        val event = getDomainEvents().single()
        assertThat(event.eventType).isEqualTo("prison-users.user.accessible.caseloads.updated")
        assertThat(event.additionalInformation?.userId).isEqualTo(userId)
        assertThat(event.additionalInformation?.legacyStaffId).isEqualTo(legacyStaffId)
        assertThat(event.additionalInformation?.username).isEqualTo("CASELOAD_USER1")
        assertThat(event.description).isEqualTo("CASELOAD_USER1 Prison user accessible caseloads have been updated, can also include active caseload update")
        assertThat(event.version).isEqualTo(1)
      }
    }

    private fun assertAccountUnchanged() {
      val account = userAccountRepository.findAllByUserUserId(userId).single()
      assertThat(account.activeCaseload?.id).isEqualTo("BXI")
      assertThat(account.userAccessibleCaseloads.map { it.id.caseloadId }).containsExactlyInAnyOrder("BXI", "WWI")
      assertThat(account.modifiedBy).isNull()
      assertThat(account.modifiedTimestamp).isNull()
      assertNoDomainEventsPublished()
    }

    private fun assertNoDomainEventsPublished() {
      assertThat(testDomainEventQueue.sqsClient.countMessagesOnQueue(testDomainEventQueue.queueUrl).get()).isZero()
    }
  }

  @DisplayName("DELETE /users/{username}/caseloads/{caseloadId}")
  @Nested
  inner class RemoveCaseload {
    private var legacyStaffId: Long = 0
    private lateinit var userId: UUID

    @BeforeEach
    fun createUsers() {
      val account = dataBuilder.generalUser()
        .username("CASELOAD_USER1")
        .atPrisons("BXI", "WWI", "LEI", "MDI")
        .buildAndSave()
      legacyStaffId = account.user.legacyStaffId
      userId = account.user.userId!!

      dataBuilder.generalUser()
        .username("CASELOAD_USER2")
        .legacyStaffId(654321)
        .atPrisons("BXI", "WWI")
        .buildAndSave()

      addCaseloadMember("CASELOAD_USER1", "WWI")
      addCaseloadMember("CASELOAD_USER1", "LEI")
      addCaseloadMember("CASELOAD_USER2", "WWI")
    }

    @AfterEach
    fun deleteUsers() = dataBuilder.deleteAll()

    @Nested
    inner class Security {
      @Test
      fun `requires authentication`() {
        webTestClient.delete().uri("/users/CASELOAD_USER1/caseloads/WWI")
          .exchange()
          .expectStatus().isUnauthorized

        assertAccountUnchanged()
      }

      @Test
      fun `forbidden without a role`() {
        webTestClient.delete().uri("/users/CASELOAD_USER1/caseloads/WWI")
          .headers(setAuthorisation(roles = emptyList()))
          .exchange()
          .expectStatus().isForbidden

        assertAccountUnchanged()
      }

      @Test
      fun `forbidden with maintain roles without admin`() {
        webTestClient.delete().uri("/users/CASELOAD_USER1/caseloads/WWI")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES")))
          .exchange()
          .expectStatus().isForbidden

        assertAccountUnchanged()
      }

      @Test
      fun `forbidden with a read only role`() {
        webTestClient.delete().uri("/users/CASELOAD_USER1/caseloads/WWI")
          .headers(setAuthorisation(roles = listOf("ROLE_VIEW_NOMIS_STAFF_DETAILS")))
          .exchange()
          .expectStatus().isForbidden

        assertAccountUnchanged()
      }
    }

    @Nested
    inner class Validation {
      @Test
      fun `username must not exceed 30 characters`() {
        assertInvalidRequest("/users/${"A".repeat(31)}/caseloads/WWI", "Username must be between 1 and 30")
      }

      @Test
      fun `caseload id must be at least 3 characters`() {
        assertInvalidRequest("/users/CASELOAD_USER1/caseloads/WW", "Caseload must be between 3 and 6")
      }

      @Test
      fun `caseload id must not exceed 6 characters`() {
        assertInvalidRequest("/users/CASELOAD_USER1/caseloads/ABCDEFG", "Caseload must be between 3 and 6")
      }

      private fun assertInvalidRequest(uri: String, message: String) {
        webTestClient.delete().uri(uri)
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isBadRequest
          .expectBody()
          .jsonPath("$.userMessage").value<String> { assertThat(it).contains(message) }

        assertAccountUnchanged()
      }
    }

    @Nested
    inner class Failure {
      @Test
      fun `user not found`() {
        webTestClient.delete().uri("/users/NOT_FOUND/caseloads/WWI")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isNotFound
          .expectBody()
          .jsonPath("$.developerMessage").isEqualTo("User NOT_FOUND not found")

        assertAccountUnchanged()
      }

      @Test
      fun `unknown caseload`() {
        webTestClient.delete().uri("/users/CASELOAD_USER1/caseloads/ZZZZZZ")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isNotFound
          .expectBody()
          .jsonPath("$.developerMessage").isEqualTo("Caseload ZZZZZZ not found")

        assertAccountUnchanged()
      }

      @Test
      fun `caseload not accessible to user`() {
        webTestClient.delete().uri("/users/CASELOAD_USER1/caseloads/PVI")
          .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isBadRequest
          .expectBody()
          .jsonPath("$.status").isEqualTo(400)
          .jsonPath("$.userMessage").isEqualTo("Validation failure: Caseload cannot be removed as user does not have PVI in their accessible caseloads")
          .jsonPath("$.developerMessage").isEqualTo("Caseload cannot be removed as user does not have PVI in their accessible caseloads")

        assertAccountUnchanged()
      }

      @Test
      fun `waits for a concurrent lock on the user before updating`() {
        userLockHelper.assertWaitsForUserLock(legacyStaffId) {
          webTestClient.delete().uri("/users/CASELOAD_USER1/caseloads/WWI")
            .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
            .exchange()
            .expectStatus().isOk
        }

        assertThat(accessibleCaseloadIds()).containsExactlyInAnyOrder("BXI", "LEI", "MDI")
        assertThat(caseloadMemberIds("CASELOAD_USER1")).containsExactly("LEI")
      }

      @Test
      fun `returns conflict and leaves account unchanged when the lock wait times out`() {
        userLockHelper.whileUserLockHeld(legacyStaffId) {
          webTestClient.delete().uri("/users/CASELOAD_USER1/caseloads/WWI")
            .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
            .exchange()
            .expectStatus().isEqualTo(409)
            .expectBody()
            .jsonPath("$.status").isEqualTo(409)
            .jsonPath("$.userMessage").isEqualTo("Conflict: Unable to acquire user lock")
        }

        assertAccountUnchanged()
      }
    }

    @Nested
    inner class HappyPath {
      @Test
      fun `admin can remove a caseload and its caseload member record and publish event`() {
        webTestClient.delete().uri("/users/CASELOAD_USER1/caseloads/WWI")
          .headers(setAuthorisation(username = "CASELOAD_ADMIN", roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isOk
          .expectBody()
          .jsonPath("$.username").isEqualTo("CASELOAD_USER1")
          .jsonPath("$.active").isEqualTo(true)
          .jsonPath("$.accountType").isEqualTo("GENERAL")
          .jsonPath("$.activeCaseload.id").isEqualTo("BXI")
          .jsonPath("$.caseloads.length()").isEqualTo(3)
          .jsonPath("$.caseloads[?(@.id == 'BXI')]").exists()
          .jsonPath("$.caseloads[?(@.id == 'LEI')]").exists()
          .jsonPath("$.caseloads[?(@.id == 'MDI')]").exists()
          .jsonPath("$.caseloads[?(@.id == 'WWI')]").doesNotExist()

        val account = userAccountRepository.findAllByUserUserId(userId).single()
        assertThat(account.activeCaseload?.id).isEqualTo("BXI")
        assertThat(account.userAccessibleCaseloads.map { it.id.caseloadId }).containsExactlyInAnyOrder("BXI", "LEI", "MDI")
        assertThat(account.modifiedBy).isEqualTo("CASELOAD_ADMIN")
        assertThat(account.modifiedTimestamp).isEqualTo(FIXED_TIME)

        assertThat(caseloadMemberIds("CASELOAD_USER1")).containsExactly("LEI")
        assertOtherUserUnchanged()

        assertAccessibleCaseloadsUpdatedEventPublished()
      }

      @Test
      fun `admin can remove a caseload that has no caseload member record and publish event`() {
        webTestClient.delete().uri("/users/CASELOAD_USER1/caseloads/MDI")
          .headers(setAuthorisation(username = "CASELOAD_ADMIN", roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isOk
          .expectBody()
          .jsonPath("$.username").isEqualTo("CASELOAD_USER1")
          .jsonPath("$.activeCaseload.id").isEqualTo("BXI")
          .jsonPath("$.caseloads.length()").isEqualTo(3)
          .jsonPath("$.caseloads[?(@.id == 'BXI')]").exists()
          .jsonPath("$.caseloads[?(@.id == 'WWI')]").exists()
          .jsonPath("$.caseloads[?(@.id == 'LEI')]").exists()
          .jsonPath("$.caseloads[?(@.id == 'MDI')]").doesNotExist()

        val account = userAccountRepository.findAllByUserUserId(userId).single()
        assertThat(account.activeCaseload?.id).isEqualTo("BXI")
        assertThat(account.userAccessibleCaseloads.map { it.id.caseloadId }).containsExactlyInAnyOrder("BXI", "WWI", "LEI")
        assertThat(account.modifiedBy).isEqualTo("CASELOAD_ADMIN")
        assertThat(account.modifiedTimestamp).isEqualTo(FIXED_TIME)

        assertThat(caseloadMemberIds("CASELOAD_USER1")).containsExactlyInAnyOrder("WWI", "LEI")
        assertOtherUserUnchanged()

        assertAccessibleCaseloadsUpdatedEventPublished()
      }

      @Test
      fun `removing the active caseload clears the active caseload and publishes event`() {
        webTestClient.delete().uri("/users/CASELOAD_USER1/caseloads/BXI")
          .headers(setAuthorisation(username = "CASELOAD_ADMIN", roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
          .exchange()
          .expectStatus().isOk
          .expectBody()
          .jsonPath("$.username").isEqualTo("CASELOAD_USER1")
          .jsonPath("$.activeCaseload").doesNotExist()
          .jsonPath("$.caseloads.length()").isEqualTo(3)
          .jsonPath("$.caseloads[?(@.id == 'WWI')]").exists()
          .jsonPath("$.caseloads[?(@.id == 'LEI')]").exists()
          .jsonPath("$.caseloads[?(@.id == 'MDI')]").exists()
          .jsonPath("$.caseloads[?(@.id == 'BXI')]").doesNotExist()

        val account = userAccountRepository.findAllByUserUserId(userId).single()
        assertThat(account.activeCaseload).isNull()
        assertThat(account.userAccessibleCaseloads.map { it.id.caseloadId }).containsExactlyInAnyOrder("WWI", "LEI", "MDI")
        assertThat(account.modifiedBy).isEqualTo("CASELOAD_ADMIN")
        assertThat(account.modifiedTimestamp).isEqualTo(FIXED_TIME)

        assertThat(caseloadMemberIds("CASELOAD_USER1")).containsExactlyInAnyOrder("WWI", "LEI")
        assertOtherUserUnchanged()

        assertAccessibleCaseloadsUpdatedEventPublished()
      }

      private fun assertAccessibleCaseloadsUpdatedEventPublished() {
        val event = getDomainEvents().single()
        assertThat(event.eventType).isEqualTo("prison-users.user.accessible.caseloads.updated")
        assertThat(event.additionalInformation?.userId).isEqualTo(userId)
        assertThat(event.additionalInformation?.legacyStaffId).isEqualTo(legacyStaffId)
        assertThat(event.additionalInformation?.username).isEqualTo("CASELOAD_USER1")
        assertThat(event.description).isEqualTo("CASELOAD_USER1 Prison user accessible caseloads have been updated, can also include active caseload update")
        assertThat(event.version).isEqualTo(1)
      }
    }

    private fun addCaseloadMember(username: String, caseloadId: String) {
      transactionTemplate.executeWithoutResult {
        userCaseloadMemberRepository.save(
          UserCaseloadMember(
            id = UserCaseloadMemberId(username = username, caseloadId = caseloadId),
            caseload = caseloadRepository.findById(caseloadId).orElseThrow(),
            userAccount = userAccountRepository.findById(username).orElseThrow(),
            startDate = LocalDate.of(2024, 1, 1),
            active = true,
            createdBy = "TEST",
            createdTimestamp = LocalDateTime.of(2024, 1, 1, 0, 0),
          ),
        )
      }
    }

    private fun accessibleCaseloadIds(username: String = "CASELOAD_USER1") = userAccountRepository.findAllByUserUserId(userAccountRepository.findById(username).orElseThrow().user.userId!!)
      .single().userAccessibleCaseloads.map { it.id.caseloadId }

    private fun caseloadMemberIds(username: String) = userCaseloadMemberRepository.findAllByIdUsernameIn(listOf(username)).map { it.id.caseloadId }

    private fun assertOtherUserUnchanged() {
      assertThat(accessibleCaseloadIds("CASELOAD_USER2")).containsExactlyInAnyOrder("BXI", "WWI")
      assertThat(caseloadMemberIds("CASELOAD_USER2")).containsExactly("WWI")
    }

    private fun assertAccountUnchanged() {
      val account = userAccountRepository.findAllByUserUserId(userId).single()
      assertThat(account.activeCaseload?.id).isEqualTo("BXI")
      assertThat(account.userAccessibleCaseloads.map { it.id.caseloadId }).containsExactlyInAnyOrder("BXI", "WWI", "LEI", "MDI")
      assertThat(account.modifiedBy).isNull()
      assertThat(account.modifiedTimestamp).isNull()
      assertThat(caseloadMemberIds("CASELOAD_USER1")).containsExactlyInAnyOrder("WWI", "LEI")
      assertOtherUserUnchanged()
      assertThat(testDomainEventQueue.sqsClient.countMessagesOnQueue(testDomainEventQueue.queueUrl).get()).isZero()
    }
  }
}

package uk.gov.justice.digital.hmpps.prisonusersapi.resource

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.reactive.server.WebTestClient
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import uk.gov.justice.digital.hmpps.prisonusersapi.config.TestConfig.Companion.FIXED_TIME
import uk.gov.justice.digital.hmpps.prisonusersapi.data.AccountStatus
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UsageType
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserStatus
import uk.gov.justice.digital.hmpps.prisonusersapi.integration.SqsIntegrationTestBase
import uk.gov.justice.digital.hmpps.prisonusersapi.integration.helper.DataBuilder
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserAccessibleCaseloadRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserAccountRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserCaseloadAdministratorRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UsersRepository
import uk.gov.justice.hmpps.sqs.countMessagesOnQueue
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS

class UserAccountResourceIntTest(
  @Autowired private val dataBuilder: DataBuilder,
  @Autowired private val usersRepository: UsersRepository,
  @Autowired private val userAccountRepository: UserAccountRepository,
  @Autowired private val userAccessibleCaseloadRepository: UserAccessibleCaseloadRepository,
  @Autowired private val userCaseloadAdministratorRepository: UserCaseloadAdministratorRepository,
  @Autowired private val transactionTemplate: TransactionTemplate,
  @Autowired private val transactionManager: PlatformTransactionManager,
) : SqsIntegrationTestBase() {

  @DisplayName("POST /users/local-admin-account")
  @Nested
  inner class CreateLocalAdminUser {

    private fun request(
      username: String? = "NEW_LSA",
      firstName: String? = "Laura",
      lastName: String? = "O'Brien-Smith",
      email: String? = "laura.obrien-smith@justice.gov.uk",
      localAdminGroup: String? = "MDI",
    ) = mapOf(
      "username" to username,
      "firstName" to firstName,
      "lastName" to lastName,
      "email" to email,
      "localAdminGroup" to localAdminGroup,
    ).filterValues { it != null }

    private fun postCreateLocalAdminUser(
      body: Map<String, String?> = request(),
      roles: List<String> = listOf("ROLE_CREATE_USER"),
    ): WebTestClient.ResponseSpec = webTestClient.post().uri("/users/local-admin-account")
      .headers(setAuthorisation(username = "LSA_CREATOR", roles = roles))
      .contentType(MediaType.APPLICATION_JSON)
      .bodyValue(body)
      .exchange()

    private fun assertNoEventPublished() {
      assertThat(testDomainEventQueue.sqsClient.countMessagesOnQueue(testDomainEventQueue.queueUrl).get()).isZero()
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class Security {
      @AfterAll
      fun deleteAll() = dataBuilder.deleteAll()

      @Test
      fun `requires authentication`() {
        webTestClient.post().uri("/users/local-admin-account")
          .contentType(MediaType.APPLICATION_JSON)
          .bodyValue(request())
          .exchange()
          .expectStatus().isUnauthorized

        assertThat(userAccountRepository.existsByUsername("NEW_LSA")).isFalse()
      }

      @Test
      fun `forbidden without a role`() {
        postCreateLocalAdminUser(roles = emptyList())
          .expectStatus().isForbidden

        assertThat(userAccountRepository.existsByUsername("NEW_LSA")).isFalse()
      }

      @Test
      fun `forbidden with the wrong role`() {
        postCreateLocalAdminUser(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN"))
          .expectStatus().isForbidden

        assertThat(userAccountRepository.existsByUsername("NEW_LSA")).isFalse()
        assertNoEventPublished()
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class Validation {
      @AfterAll
      fun deleteAll() = dataBuilder.deleteAll()

      @Test
      fun `username must not be empty`() {
        assertInvalidRequest(request(username = ""), "username must not be blank, username username must be between 1 and 30")
      }

      @Test
      fun `username must not be blank`() {
        assertInvalidRequest(request(username = "   "), "username must not be blank")
      }

      @Test
      fun `username must not exceed 30 characters`() {
        assertInvalidRequest(request(username = "A".repeat(31)), "username username must be between 1 and 30")
      }

      @Test
      fun `first name must only contain valid characters`() {
        assertInvalidRequest(
          request(firstName = "Laura1"),
          "firstName First name must consist of alphabetical characters, a hyphen or an apostrophe only and a max 35 chars",
        )
      }

      @Test
      fun `first name must not exceed 35 characters`() {
        assertInvalidRequest(
          request(firstName = "A".repeat(36)),
          "firstName First name must consist of alphabetical characters, a hyphen or an apostrophe only and a max 35 chars",
        )
      }

      @Test
      fun `last name must only contain valid characters`() {
        assertInvalidRequest(
          request(lastName = "Smith!"),
          "lastName Last name must consist of alphabetical characters, a hyphen or an apostrophe only and a max 35 chars",
        )
      }

      @Test
      fun `last name must not exceed 35 characters`() {
        assertInvalidRequest(
          request(lastName = "A".repeat(36)),
          "lastName Last name must consist of alphabetical characters, a hyphen or an apostrophe only and a max 35 chars",
        )
      }

      @Test
      fun `email must not be empty`() {
        assertInvalidRequest(request(email = ""), "email must not be blank")
      }

      @Test
      fun `email must not be blank`() {
        assertInvalidRequest(request(email = "   "), "email Not a valid email address, email must not be blank")
      }

      @Test
      fun `email must be a valid email address`() {
        assertInvalidRequest(request(email = "not-an-email"), "email Not a valid email address")
      }

      @Test
      fun `local admin group must contain at least 3 characters`() {
        assertInvalidRequest(request(localAdminGroup = "MD"), "localAdminGroup Admin group must be between 3-6 characters")
      }

      @Test
      fun `local admin group must not be blank`() {
        assertInvalidRequest(request(localAdminGroup = "   "), "localAdminGroup must not be blank")
      }

      @Test
      fun `local admin group must not exceed 6 characters`() {
        assertInvalidRequest(request(localAdminGroup = "A".repeat(7)), "localAdminGroup Admin group must be between 3-6 characters")
      }

      @Test
      fun `reports all validation failures`() {
        assertInvalidRequest(
          request(username = "", email = "not-an-email", localAdminGroup = "MD"),
          "email Not a valid email address, localAdminGroup Admin group must be between 3-6 characters, username must not be blank, username username must be between 1 and 30",
        )
      }

      @Test
      fun `mandatory fields must be present`() {
        listOf("username", "firstName", "lastName", "email", "localAdminGroup").forEach { field ->
          postCreateLocalAdminUser(body = request() - field)
            .expectStatus().isBadRequest
            .expectBody()
            .jsonPath("$.status").isEqualTo(400)
            .jsonPath("$.userMessage").value<String> { assertThat(it).startsWith("Validation failure: JSON parse error") }
        }

        assertThat(userAccountRepository.existsByUsername("NEW_LSA")).isFalse()
        assertNoEventPublished()
      }

      @Test
      fun `request body must be present`() {
        webTestClient.post().uri("/users/local-admin-account")
          .headers(setAuthorisation(roles = listOf("ROLE_CREATE_USER")))
          .contentType(MediaType.APPLICATION_JSON)
          .exchange()
          .expectStatus().isBadRequest
      }

      private fun assertInvalidRequest(body: Map<String, String?>, message: String) {
        postCreateLocalAdminUser(body = body)
          .expectStatus().isBadRequest
          .expectBody()
          .jsonPath("$.status").isEqualTo(400)
          .jsonPath("$.userMessage").isEqualTo("Validation failure: $message")

        assertThat(userAccountRepository.existsByUsername((body["username"] ?: "NEW_LSA").uppercase().trim())).isFalse()
        assertNoEventPublished()
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class Failure {
      private var existingLegacyStaffId: Long = 0

      @BeforeAll
      fun createExistingUser() {
        existingLegacyStaffId = dataBuilder.generalUser()
          .username("EXISTING_USER")
          .buildAndSave()
          .user.legacyStaffId
      }

      @AfterAll
      fun deleteAll() = dataBuilder.deleteAll()

      @Test
      fun `username already in use`() {
        postCreateLocalAdminUser(body = request(username = "EXISTING_USER"))
          .expectStatus().isBadRequest
          .expectBody()
          .jsonPath("$.status").isEqualTo(400)
          .jsonPath("$.userMessage").isEqualTo("Validation failure: User EXISTING_USER already exists")
          .jsonPath("$.developerMessage").isEqualTo("User EXISTING_USER already exists")

        assertExistingUserUnchanged()
        assertNoEventPublished()
      }

      @Test
      fun `username already in use with different case`() {
        postCreateLocalAdminUser(body = request(username = "existing_user"))
          .expectStatus().isBadRequest
          .expectBody()
          .jsonPath("$.developerMessage").isEqualTo("User EXISTING_USER already exists")

        assertExistingUserUnchanged()
        assertNoEventPublished()
      }

      @Test
      fun `local admin group caseload not found`() {
        postCreateLocalAdminUser(body = request(localAdminGroup = "ZZZZZZ"))
          .expectStatus().isNotFound
          .expectBody()
          .jsonPath("$.status").isEqualTo(404)
          .jsonPath("$.developerMessage").isEqualTo("Caseload ZZZZZZ not found")

        assertThat(userAccountRepository.existsByUsername("NEW_LSA")).isFalse()
        assertThat(userCaseloadAdministratorRepository.findAllByIdUsernameIn(listOf("NEW_LSA"))).isEmpty()
        assertThat(userAccessibleCaseloadRepository.findAllByIdUsernameIn(listOf("NEW_LSA"))).isEmpty()
        assertExistingUserUnchanged()
        assertNoEventPublished()
      }

      private fun assertExistingUserUnchanged() {
        assertThat(usersRepository.count()).isEqualTo(1)
        val account = userAccountRepository.findById("EXISTING_USER").orElseThrow()
        assertThat(account.user.legacyStaffId).isEqualTo(existingLegacyStaffId)
        assertThat(account.accountType).isEqualTo(UsageType.GENERAL)
        assertThat(userCaseloadAdministratorRepository.findAllByIdUsernameIn(listOf("EXISTING_USER"))).isEmpty()
      }
    }

    @Nested
    inner class ConcurrentCreation {
      @AfterEach
      fun deleteAll() = dataBuilder.deleteAll()

      @Test
      fun `request losing a race to create the same username is rejected without overwriting the winner`() {
        val winnerInserted = CountDownLatch(1)
        val commitWinner = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
          // Winner inserts RACE_LSA but does not commit, so the request's "already exists" check cannot see it
          val winner = executor.submit<UUID> {
            TransactionTemplate(transactionManager).execute {
              dataBuilder.generalUser().username("RACE_LSA").buildAndSave().user.userId!!.also {
                winnerInserted.countDown()
                check(commitWinner.await(30, SECONDS))
              }
            }
          }
          assertThat(winnerInserted.await(10, SECONDS)).describedAs("winner inserted").isTrue()

          val loser = executor.submit<WebTestClient.ResponseSpec> { postCreateLocalAdminUser(body = request(username = "RACE_LSA")) }
          Thread.sleep(500)
          assertThat(loser.isDone).describedAs("request completed while winner's insert was uncommitted").isFalse()

          commitWinner.countDown()
          val winnerUserId = winner.get(10, SECONDS)

          loser.get(10, SECONDS)
            .expectStatus().isBadRequest
            .expectBody()
            .jsonPath("$.status").isEqualTo(400)
            .jsonPath("$.userMessage").isEqualTo("Validation failure: User RACE_LSA already exists")
            .jsonPath("$.developerMessage").isEqualTo("User RACE_LSA already exists")

          transactionTemplate.executeWithoutResult {
            assertThat(usersRepository.count()).isEqualTo(1)
            with(userAccountRepository.findById("RACE_LSA").orElseThrow()) {
              assertThat(user.userId).isEqualTo(winnerUserId)
              assertThat(accountType).isEqualTo(UsageType.GENERAL)
              assertThat(createdBy).isEqualTo("TEST")
            }
          }
          assertThat(userAccessibleCaseloadRepository.findAllByIdUsernameIn(listOf("RACE_LSA")).map { it.id.caseloadId }).containsExactly("WWI")
          assertThat(userCaseloadAdministratorRepository.findAllByIdUsernameIn(listOf("RACE_LSA"))).isEmpty()
          assertNoEventPublished()
        } finally {
          commitWinner.countDown()
          executor.shutdownNow()
          check(executor.awaitTermination(10, SECONDS))
        }
      }
    }

    @Nested
    inner class HappyPath {
      @AfterEach
      fun deleteAll() = dataBuilder.deleteAll()

      @Test
      fun `creates local admin user and returns user account details`() {
        postCreateLocalAdminUser()
          .expectStatus().isCreated
          .expectBody()
          .jsonPath("$.username").isEqualTo("NEW_LSA")
          .jsonPath("$.staffId").value<Number> { assertThat(it.toLong()).isGreaterThanOrEqualTo(5_000_000L) }
          .jsonPath("$.firstName").isEqualTo("Laura")
          .jsonPath("$.lastName").isEqualTo("O'brien-smith")
          .jsonPath("$.activeCaseloadId").isEqualTo("CADM_I")
          .jsonPath("$.accountStatus").isEqualTo("OPEN")
          .jsonPath("$.accountType").isEqualTo("ADMIN")
          .jsonPath("$.primaryEmail").isEqualTo("laura.obrien-smith@justice.gov.uk")
          .jsonPath("$.dpsRoleCodes.length()").isEqualTo(0)
          .jsonPath("$.accountNonLocked").isEqualTo(true)
          .jsonPath("$.credentialsNonExpired").isEqualTo(true)
          .jsonPath("$.enabled").isEqualTo(true)
          .jsonPath("$.admin").isEqualTo(true)
          .jsonPath("$.active").isEqualTo(true)
          .jsonPath("$.staffStatus").isEqualTo("ACTIVE")
          .jsonPath("$.lastLogonDate").doesNotExist()
      }

      @Test
      fun `creates records in users, user_account, user_accessible_caseloads and user_caseload_administrators`() {
        postCreateLocalAdminUser().expectStatus().isCreated

        assertLocalAdminUserCreated("NEW_LSA")
      }

      @Test
      fun `stores the username in uppercase`() {
        postCreateLocalAdminUser(body = request(username = "new_lsa"))
          .expectStatus().isCreated
          .expectBody()
          .jsonPath("$.username").isEqualTo("NEW_LSA")

        assertThat(userAccountRepository.existsByUsername("new_lsa")).isFalse()
        assertLocalAdminUserCreated("NEW_LSA")
      }

      @Test
      fun `allocates a new legacy staff id for each user`() {
        postCreateLocalAdminUser(body = request(username = "NEW_LSA1")).expectStatus().isCreated
        postCreateLocalAdminUser(body = request(username = "NEW_LSA2")).expectStatus().isCreated

        val first = userAccountRepository.findById("NEW_LSA1").orElseThrow().user.legacyStaffId
        val second = userAccountRepository.findById("NEW_LSA2").orElseThrow().user.legacyStaffId
        assertThat(first).isGreaterThanOrEqualTo(5_000_000L)
        assertThat(second).isGreaterThan(first)

        val events = getDomainEvents(2) { it.additionalInformation?.username in listOf("NEW_LSA1", "NEW_LSA2") }
        assertThat(events.map { it.additionalInformation?.username }).containsExactlyInAnyOrder("NEW_LSA1", "NEW_LSA2")
      }

      @Test
      fun `publishes user created event`() {
        postCreateLocalAdminUser().expectStatus().isCreated

        val user = userAccountRepository.findById("NEW_LSA").orElseThrow().user
        val event = getDomainEvents { it.additionalInformation?.userId == user.userId }.single()
        assertThat(event.eventType).isEqualTo("prison-users.user.created")
        assertThat(event.additionalInformation?.userId).isEqualTo(user.userId)
        assertThat(event.additionalInformation?.legacyStaffId).isEqualTo(user.legacyStaffId)
        assertThat(event.additionalInformation?.username).isEqualTo("NEW_LSA")
        assertThat(event.description).isEqualTo("NEW_LSA Prison user has been created")
        assertThat(event.version).isEqualTo(1)
      }

      private fun assertLocalAdminUserCreated(username: String) {
        transactionTemplate.executeWithoutResult {
          val account = userAccountRepository.findById(username).orElseThrow()

          with(usersRepository.findByLegacyStaffId(account.user.legacyStaffId).orElseThrow()) {
            assertThat(userId).isNotNull()
            assertThat(legacyStaffId).isGreaterThanOrEqualTo(5_000_000L)
            assertThat(firstName).isEqualTo("Laura")
            assertThat(lastName).isEqualTo("O'Brien-Smith")
            assertThat(status).isEqualTo(UserStatus.ACTIVE)
            assertThat(createdBy).isEqualTo("LSA_CREATOR")
            assertThat(createdTimestamp).isEqualTo(FIXED_TIME)
            assertThat(modifiedBy).isNull()
            assertThat(modifiedTimestamp).isNull()
            assertThat(userEmails).singleElement().satisfies({
              assertThat(it.email).isEqualTo("laura.obrien-smith@justice.gov.uk")
              assertThat(it.isPrimary).isTrue()
              assertThat(it.createdBy).isEqualTo("LSA_CREATOR")
              assertThat(it.createdTimestamp).isEqualTo(FIXED_TIME)
            })
          }

          with(account) {
            assertThat(accountType).isEqualTo(UsageType.ADMIN)
            assertThat(accountStatus).isEqualTo(AccountStatus.OPEN)
            assertThat(activeCaseload?.id).isEqualTo("CADM_I")
            assertThat(userRoleCodes).isEmpty()
            assertThat(lastLoggedIn).isNull()
            assertThat(createdBy).isEqualTo("LSA_CREATOR")
            assertThat(createdTimestamp).isEqualTo(FIXED_TIME)
            assertThat(modifiedBy).isNull()
            assertThat(modifiedTimestamp).isNull()
          }

          val accessibleCaseloads = userAccessibleCaseloadRepository.findAllByIdUsernameIn(listOf(username))
          assertThat(accessibleCaseloads.map { it.id.caseloadId }).containsExactlyInAnyOrder("NWEB", "CADM_I")
          assertThat(accessibleCaseloads).allSatisfy {
            assertThat(it.createdBy).isEqualTo("LSA_CREATOR")
            assertThat(it.createdTimestamp).isEqualTo(FIXED_TIME)
          }

          assertThat(userCaseloadAdministratorRepository.findAllByIdUsernameIn(listOf(username))).singleElement().satisfies({
            assertThat(it.id.caseloadId).isEqualTo("MDI")
            assertThat(it.caseload.id).isEqualTo("MDI")
            assertThat(it.active).isTrue()
            assertThat(it.expiryDate).isNull()
            assertThat(it.createdBy).isEqualTo("LSA_CREATOR")
            assertThat(it.createdTimestamp).isEqualTo(FIXED_TIME)
            assertThat(it.modifiedBy).isNull()
            assertThat(it.modifiedTimestamp).isNull()
          })
        }
      }
    }
  }
}

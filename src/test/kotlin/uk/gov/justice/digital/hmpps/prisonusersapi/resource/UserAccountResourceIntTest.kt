package uk.gov.justice.digital.hmpps.prisonusersapi.resource

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.reactive.server.EntityExchangeResult
import org.springframework.test.web.reactive.server.WebTestClient
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import uk.gov.justice.digital.hmpps.prisonusersapi.config.TestConfig.Companion.FIXED_TIME
import uk.gov.justice.digital.hmpps.prisonusersapi.data.AccountStatus
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UsageType
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserStatus
import uk.gov.justice.digital.hmpps.prisonusersapi.integration.SqsIntegrationTestBase
import uk.gov.justice.digital.hmpps.prisonusersapi.integration.helper.DataBuilder
import uk.gov.justice.digital.hmpps.prisonusersapi.integration.helper.UserLockHelper
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserAccount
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
  @Autowired private val userLockHelper: UserLockHelper,
) : SqsIntegrationTestBase() {

  private fun assertNoEventPublished() {
    assertThat(testDomainEventQueue.sqsClient.countMessagesOnQueue(testDomainEventQueue.queueUrl).get()).isZero()
  }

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

  @DisplayName("POST /users/link-local-admin-account/{linkedUsername}")
  @Nested
  inner class LinkLocalAdminAccount {

    private fun request(
      username: String? = "NEW_LSA",
      localAdminGroup: String? = "MDI",
    ) = mapOf(
      "username" to username,
      "localAdminGroup" to localAdminGroup,
    ).filterValues { it != null }

    private fun postLinkLocalAdminAccount(
      linkedUsername: String = "GENERAL_USER",
      body: Map<String, String?> = request(),
      roles: List<String> = listOf("ROLE_CREATE_USER"),
    ): WebTestClient.ResponseSpec = webTestClient.post().uri("/users/link-local-admin-account/{linkedUsername}", linkedUsername)
      .headers(setAuthorisation(username = "LINK_CREATOR", roles = roles))
      .contentType(MediaType.APPLICATION_JSON)
      .bodyValue(body)
      .exchange()

    private fun createGeneralUser(username: String = "GENERAL_USER", legacyStaffId: Long = 1001): UserAccount = dataBuilder.generalUser()
      .username(username)
      .legacyStaffId(legacyStaffId)
      .withPrimaryEmail("john.smith@justice.gov.uk")
      .buildAndSave()

    private fun createGeneralUserWithAdminAccount(): UserAccount = dataBuilder.generalUser()
      .username("GENERAL_WITH_ADMIN")
      .legacyStaffId(1002)
      .withAdminAccount("EXISTING_ADMIN")
      .buildAndSave()

    private fun assertNoAdminAccountLinked(linkedUser: UserAccount, adminUsername: String = "NEW_LSA") {
      assertThat(userAccountRepository.existsByUsername(adminUsername)).isFalse()
      assertThat(userAccessibleCaseloadRepository.findAllByIdUsernameIn(listOf(adminUsername))).isEmpty()
      assertThat(userCaseloadAdministratorRepository.findAllByIdUsernameIn(listOf(adminUsername))).isEmpty()
      assertThat(userAccountRepository.findAllByUserUserId(linkedUser.user.userId!!).map { it.accountType })
        .containsExactly(UsageType.GENERAL)
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class Security {
      private lateinit var linkedUser: UserAccount

      @BeforeAll
      fun createLinkedUser() {
        linkedUser = createGeneralUser()
      }

      @AfterAll
      fun deleteAll() = dataBuilder.deleteAll()

      @Test
      fun `requires authentication`() {
        webTestClient.post().uri("/users/link-local-admin-account/GENERAL_USER")
          .contentType(MediaType.APPLICATION_JSON)
          .bodyValue(request())
          .exchange()
          .expectStatus().isUnauthorized

        assertNoAdminAccountLinked(linkedUser)
        assertNoEventPublished()
      }

      @Test
      fun `forbidden without a role`() {
        postLinkLocalAdminAccount(roles = emptyList())
          .expectStatus().isForbidden

        assertNoAdminAccountLinked(linkedUser)
        assertNoEventPublished()
      }

      @Test
      fun `forbidden with the wrong role`() {
        postLinkLocalAdminAccount(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN"))
          .expectStatus().isForbidden

        assertNoAdminAccountLinked(linkedUser)
        assertNoEventPublished()
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class Validation {
      private lateinit var linkedUser: UserAccount

      @BeforeAll
      fun createLinkedUser() {
        linkedUser = createGeneralUser()
      }

      @AfterAll
      fun deleteAll() = dataBuilder.deleteAll()

      @Test
      fun `username must not be empty`() {
        assertInvalidRequest(request(username = ""), "username Username must be between 1 and 30, username must not be blank")
      }

      @Test
      fun `username must not be blank`() {
        assertInvalidRequest(request(username = "   "), "username must not be blank")
      }

      @Test
      fun `username must not exceed 30 characters`() {
        assertInvalidRequest(request(username = "A".repeat(31)), "username Username must be between 1 and 30")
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
          request(username = "", localAdminGroup = "MD"),
          "localAdminGroup Admin group must be between 3-6 characters, username Username must be between 1 and 30, username must not be blank",
        )
      }

      @Test
      fun `mandatory fields must be present`() {
        listOf("username", "localAdminGroup").forEach { field ->
          postLinkLocalAdminAccount(body = request() - field)
            .expectStatus().isBadRequest
            .expectBody()
            .jsonPath("$.status").isEqualTo(400)
            .jsonPath("$.userMessage").value<String> { assertThat(it).startsWith("Validation failure: JSON parse error") }
        }

        assertNoAdminAccountLinked(linkedUser)
        assertNoEventPublished()
      }

      @Test
      fun `request body must be present`() {
        webTestClient.post().uri("/users/link-local-admin-account/GENERAL_USER")
          .headers(setAuthorisation(roles = listOf("ROLE_CREATE_USER")))
          .contentType(MediaType.APPLICATION_JSON)
          .exchange()
          .expectStatus().isBadRequest

        assertNoAdminAccountLinked(linkedUser)
        assertNoEventPublished()
      }

      @Test
      fun `linked username must not exceed 30 characters`() {
        postLinkLocalAdminAccount(linkedUsername = "A".repeat(31))
          .expectStatus().isBadRequest
          .expectBody()
          .jsonPath("$.status").isEqualTo(400)
          .jsonPath("$.userMessage").value<String> {
            assertThat(it).startsWith("Validation failure:").contains("Username must be between 1 and 30")
          }

        assertNoAdminAccountLinked(linkedUser)
        assertNoEventPublished()
      }

      private fun assertInvalidRequest(body: Map<String, String?>, message: String) {
        postLinkLocalAdminAccount(body = body)
          .expectStatus().isBadRequest
          .expectBody()
          .jsonPath("$.status").isEqualTo(400)
          .jsonPath("$.userMessage").isEqualTo("Validation failure: $message")

        assertNoAdminAccountLinked(linkedUser, (body["username"] ?: "NEW_LSA").uppercase().trim())
        assertNoEventPublished()
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class Failure {
      private lateinit var linkedUser: UserAccount
      private lateinit var userWithAdminAccount: UserAccount

      @BeforeAll
      fun createUsers() {
        linkedUser = createGeneralUser()
        userWithAdminAccount = createGeneralUserWithAdminAccount()
      }

      @AfterAll
      fun deleteAll() = dataBuilder.deleteAll()

      @Test
      fun `linked user account not found`() {
        postLinkLocalAdminAccount(linkedUsername = "not_found")
          .expectStatus().isNotFound
          .expectBody()
          .jsonPath("$.status").isEqualTo(404)
          .jsonPath("$.userMessage").isEqualTo("User not found: User NOT_FOUND not found")
          .jsonPath("$.developerMessage").isEqualTo("User NOT_FOUND not found")

        assertThat(userAccountRepository.existsByUsername("NEW_LSA")).isFalse()
        assertUsersUnchanged()
        assertNoEventPublished()
      }

      @Test
      fun `linked user account is not a general account`() {
        postLinkLocalAdminAccount(linkedUsername = "EXISTING_ADMIN")
          .expectStatus().isBadRequest
          .expectBody()
          .jsonPath("$.status").isEqualTo(400)
          .jsonPath("$.userMessage").isEqualTo("Validation failure: Linked user account EXISTING_ADMIN is not a general account")
          .jsonPath("$.developerMessage").isEqualTo("Linked user account EXISTING_ADMIN is not a general account")

        assertThat(userAccountRepository.existsByUsername("NEW_LSA")).isFalse()
        assertUsersUnchanged()
        assertNoEventPublished()
      }

      @Test
      fun `user already has an admin account`() {
        postLinkLocalAdminAccount(linkedUsername = "GENERAL_WITH_ADMIN")
          .expectStatus().isBadRequest
          .expectBody()
          .jsonPath("$.status").isEqualTo(400)
          .jsonPath("$.userMessage").isEqualTo("Validation failure: Admin account already exists for this user")
          .jsonPath("$.developerMessage").isEqualTo("Admin account already exists for this user")

        assertThat(userAccountRepository.existsByUsername("NEW_LSA")).isFalse()
        assertUsersUnchanged()
        assertNoEventPublished()
      }

      @Test
      fun `new username already in use`() {
        postLinkLocalAdminAccount(body = request(username = "EXISTING_ADMIN"))
          .expectStatus().isBadRequest
          .expectBody()
          .jsonPath("$.status").isEqualTo(400)
          .jsonPath("$.userMessage").isEqualTo("Validation failure: User EXISTING_ADMIN already exists")
          .jsonPath("$.developerMessage").isEqualTo("User EXISTING_ADMIN already exists")

        assertUsersUnchanged()
        assertNoEventPublished()
      }

      @Test
      fun `new username already in use with different case`() {
        postLinkLocalAdminAccount(body = request(username = "general_user"))
          .expectStatus().isBadRequest
          .expectBody()
          .jsonPath("$.developerMessage").isEqualTo("User GENERAL_USER already exists")

        assertUsersUnchanged()
        assertNoEventPublished()
      }

      @Test
      fun `local admin group caseload not found`() {
        postLinkLocalAdminAccount(body = request(localAdminGroup = "ZZZZZZ"))
          .expectStatus().isNotFound
          .expectBody()
          .jsonPath("$.status").isEqualTo(404)
          .jsonPath("$.developerMessage").isEqualTo("Caseload ZZZZZZ not found")

        assertNoAdminAccountLinked(linkedUser)
        assertUsersUnchanged()
        assertNoEventPublished()
      }

      @Test
      fun `returns conflict without linking when the user lock wait times out`() {
        userLockHelper.whileUserLockHeld(linkedUser.user.legacyStaffId) {
          postLinkLocalAdminAccount()
            .expectStatus().isEqualTo(409)
            .expectBody()
            .jsonPath("$.status").isEqualTo(409)
            .jsonPath("$.userMessage").isEqualTo("Conflict: Unable to acquire user lock")
        }

        assertNoAdminAccountLinked(linkedUser)
        assertUsersUnchanged()
        assertNoEventPublished()
      }

      private fun assertUsersUnchanged() {
        transactionTemplate.executeWithoutResult {
          assertThat(usersRepository.count()).isEqualTo(2)
          assertThat(usersRepository.findAll()).allSatisfy {
            assertThat(it.modifiedBy).isNull()
            assertThat(it.modifiedTimestamp).isNull()
          }
          assertThat(userAccountRepository.findAllByUserUserId(linkedUser.user.userId!!).map { it.username to it.accountType })
            .containsExactly("GENERAL_USER" to UsageType.GENERAL)
          assertThat(userAccountRepository.findAllByUserUserId(userWithAdminAccount.user.userId!!).map { it.username to it.accountType })
            .containsExactlyInAnyOrder("GENERAL_WITH_ADMIN" to UsageType.GENERAL, "EXISTING_ADMIN" to UsageType.ADMIN)
          assertThat(userCaseloadAdministratorRepository.findAllByIdUsernameIn(listOf("GENERAL_USER", "GENERAL_WITH_ADMIN", "EXISTING_ADMIN"))).isEmpty()
        }
      }
    }

    @Nested
    inner class ConcurrentCreation {
      @AfterEach
      fun deleteAll() = dataBuilder.deleteAll()

      @Test
      fun `waits for a concurrent lock on the linked user before linking`() {
        val linkedUser = createGeneralUser()

        userLockHelper.assertWaitsForUserLock(linkedUser.user.legacyStaffId) {
          postLinkLocalAdminAccount().expectStatus().isCreated
        }

        transactionTemplate.executeWithoutResult {
          assertThat(userAccountRepository.findById("NEW_LSA").orElseThrow().user.userId).isEqualTo(linkedUser.user.userId)
        }
        assertThat(getDomainEvents { it.additionalInformation?.userId == linkedUser.user.userId }.single().additionalInformation?.username)
          .isEqualTo("NEW_LSA")
      }

      @Test
      fun `concurrent requests to link different admin accounts to the same user create only one`() {
        val linkedUser = createGeneralUser()
        val executor = Executors.newFixedThreadPool(2)
        try {
          // Hold the user lock so both requests pass the up-front checks before either can create its admin account
          val results = userLockHelper.whileUserLockHeld(linkedUser.user.legacyStaffId) {
            listOf("NEW_LSA1", "NEW_LSA2").map { username ->
              executor.submit<EntityExchangeResult<String>> {
                postLinkLocalAdminAccount(body = request(username = username)).expectBody(String::class.java).returnResult()
              }
            }.also {
              Thread.sleep(500)
              assertThat(it).describedAs("requests completed while user lock was held").noneMatch { request -> request.isDone }
            }
          }.map { it.get(10, SECONDS) }

          assertThat(results.map { it.status.value() }).containsExactlyInAnyOrder(201, 400)
          val winner = if (results[0].status.value() == 201) "NEW_LSA1" else "NEW_LSA2"
          val loser = if (winner == "NEW_LSA1") "NEW_LSA2" else "NEW_LSA1"
          assertThat(results.single { it.status.value() == 400 }.responseBody).contains("Admin account already exists for this user")

          transactionTemplate.executeWithoutResult {
            assertThat(userAccountRepository.findAllByUserUserId(linkedUser.user.userId!!).map { it.username to it.accountType })
              .containsExactlyInAnyOrder("GENERAL_USER" to UsageType.GENERAL, winner to UsageType.ADMIN)
          }
          assertThat(userAccessibleCaseloadRepository.findAllByIdUsernameIn(listOf(loser))).isEmpty()
          assertThat(userCaseloadAdministratorRepository.findAllByIdUsernameIn(listOf(loser))).isEmpty()

          val event = getDomainEvents { it.additionalInformation?.userId == linkedUser.user.userId }.single()
          assertThat(event.additionalInformation?.username).isEqualTo(winner)
        } finally {
          executor.shutdownNow()
          check(executor.awaitTermination(10, SECONDS))
        }
      }

      @Test
      fun `request losing a race to create the same username is rejected without overwriting the winner`() {
        val linkedUser = createGeneralUser()
        val winnerInserted = CountDownLatch(1)
        val commitWinner = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
          // Winner inserts RACE_LSA but does not commit, so the request's "already exists" check cannot see it
          val winner = executor.submit<UUID> {
            TransactionTemplate(transactionManager).execute {
              dataBuilder.generalUser().username("RACE_LSA").legacyStaffId(2001).buildAndSave().user.userId!!.also {
                winnerInserted.countDown()
                check(commitWinner.await(30, SECONDS))
              }
            }
          }
          assertThat(winnerInserted.await(10, SECONDS)).describedAs("winner inserted").isTrue()

          val loser = executor.submit<WebTestClient.ResponseSpec> { postLinkLocalAdminAccount(body = request(username = "RACE_LSA")) }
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
            assertThat(usersRepository.count()).isEqualTo(2)
            with(userAccountRepository.findById("RACE_LSA").orElseThrow()) {
              assertThat(user.userId).isEqualTo(winnerUserId)
              assertThat(accountType).isEqualTo(UsageType.GENERAL)
              assertThat(createdBy).isEqualTo("TEST")
            }
            assertThat(userAccountRepository.findAllByUserUserId(linkedUser.user.userId!!).map { it.username })
              .containsExactly("GENERAL_USER")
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
      private lateinit var linkedUser: UserAccount

      @BeforeEach
      fun createLinkedUser() {
        linkedUser = createGeneralUser()
      }

      @AfterEach
      fun deleteAll() = dataBuilder.deleteAll()

      @Test
      fun `links local admin account and returns user details`() {
        postLinkLocalAdminAccount()
          .expectStatus().isCreated
          .expectBody()
          .jsonPath("$.staffId").isEqualTo(1001)
          .jsonPath("$.firstName").isEqualTo("John")
          .jsonPath("$.lastName").isEqualTo("Smith")
          .jsonPath("$.status").isEqualTo("ACTIVE")
          .jsonPath("$.primaryEmail").isEqualTo("john.smith@justice.gov.uk")
          .jsonPath("$.generalAccount.username").isEqualTo("GENERAL_USER")
          .jsonPath("$.generalAccount.accountType").isEqualTo("GENERAL")
          .jsonPath("$.generalAccount.active").isEqualTo(true)
          .jsonPath("$.generalAccount.activeCaseload.id").isEqualTo("WWI")
          .jsonPath("$.generalAccount.caseloads[*].id").value<List<String>> { assertThat(it).containsExactly("WWI") }
          .jsonPath("$.adminAccount.username").isEqualTo("NEW_LSA")
          .jsonPath("$.adminAccount.accountType").isEqualTo("ADMIN")
          .jsonPath("$.adminAccount.active").isEqualTo(true)
          .jsonPath("$.adminAccount.activeCaseload.id").isEqualTo("CADM_I")
          .jsonPath("$.adminAccount.caseloads[*].id").value<List<String>> { assertThat(it).containsExactlyInAnyOrder("NWEB", "CADM_I") }
      }

      @Test
      fun `creates records in user_account, user_accessible_caseloads and user_caseload_administrators for the existing user`() {
        postLinkLocalAdminAccount().expectStatus().isCreated

        assertAdminAccountLinked("NEW_LSA")
      }

      @Test
      fun `matches the linked username and stores the new username in uppercase`() {
        postLinkLocalAdminAccount(linkedUsername = "general_user", body = request(username = "new_lsa"))
          .expectStatus().isCreated
          .expectBody()
          .jsonPath("$.adminAccount.username").isEqualTo("NEW_LSA")

        assertThat(userAccountRepository.existsByUsername("new_lsa")).isFalse()
        assertAdminAccountLinked("NEW_LSA")
      }

      @ParameterizedTest
      @EnumSource(value = AccountStatus::class, names = ["EXPIRED", "LOCKED", "LOCKED_TIMED", "EXPIRED_LOCKED"])
      fun `links to a general account that is locked or expired and includes it in the response`(status: AccountStatus) {
        val inactiveUser = dataBuilder.generalUser()
          .username("INACTIVE_USER")
          .legacyStaffId(1003)
          .status(status)
          .buildAndSave()

        postLinkLocalAdminAccount(linkedUsername = "INACTIVE_USER")
          .expectStatus().isCreated
          .expectBody()
          .jsonPath("$.staffId").isEqualTo(1003)
          .jsonPath("$.generalAccount.username").isEqualTo("INACTIVE_USER")
          .jsonPath("$.generalAccount.accountType").isEqualTo("GENERAL")
          .jsonPath("$.generalAccount.active").isEqualTo(false)
          .jsonPath("$.generalAccount.activeCaseload.id").isEqualTo("WWI")
          .jsonPath("$.adminAccount.username").isEqualTo("NEW_LSA")
          .jsonPath("$.adminAccount.accountType").isEqualTo("ADMIN")
          .jsonPath("$.adminAccount.active").isEqualTo(true)

        transactionTemplate.executeWithoutResult {
          val accounts = userAccountRepository.findAllByUserUserId(inactiveUser.user.userId!!)
          assertThat(accounts.map { Triple(it.username, it.accountType, it.accountStatus) }).containsExactlyInAnyOrder(
            Triple("INACTIVE_USER", UsageType.GENERAL, status),
            Triple("NEW_LSA", UsageType.ADMIN, AccountStatus.OPEN),
          )
        }
        assertThat(userCaseloadAdministratorRepository.findAllByIdUsernameIn(listOf("NEW_LSA")).map { it.id.caseloadId }).containsExactly("MDI")

        val event = getDomainEvents { it.additionalInformation?.userId == inactiveUser.user.userId }.single()
        assertThat(event.eventType).isEqualTo("prison-users.user.linked.local.admin.account.created")
        assertThat(event.additionalInformation?.username).isEqualTo("NEW_LSA")
      }

      @Test
      fun `publishes linked local admin account created event`() {
        postLinkLocalAdminAccount(body = request(username = "new_lsa")).expectStatus().isCreated

        val event = getDomainEvents { it.additionalInformation?.userId == linkedUser.user.userId }.single()
        assertThat(event.eventType).isEqualTo("prison-users.user.linked.local.admin.account.created")
        assertThat(event.additionalInformation?.userId).isEqualTo(linkedUser.user.userId)
        assertThat(event.additionalInformation?.legacyStaffId).isEqualTo(1001L)
        assertThat(event.additionalInformation?.username).isEqualTo("NEW_LSA")
        assertThat(event.description).isEqualTo("NEW_LSA Prison user linked local admin account has been created")
        assertThat(event.version).isEqualTo(1)
      }

      private fun assertAdminAccountLinked(adminUsername: String) {
        transactionTemplate.executeWithoutResult {
          assertThat(usersRepository.count()).isEqualTo(1)
          with(usersRepository.findByLegacyStaffId(1001).orElseThrow()) {
            assertThat(userId).isEqualTo(linkedUser.user.userId)
            assertThat(firstName).isEqualTo("John")
            assertThat(lastName).isEqualTo("Smith")
            assertThat(status).isEqualTo(UserStatus.ACTIVE)
            assertThat(createdBy).isEqualTo("TEST")
            assertThat(modifiedBy).isEqualTo("LINK_CREATOR")
            assertThat(modifiedTimestamp).isEqualTo(FIXED_TIME)
            assertThat(userEmails.map { it.email }).containsExactly("john.smith@justice.gov.uk")
          }

          val accounts = userAccountRepository.findAllByUserUserId(linkedUser.user.userId!!)
          assertThat(accounts.map { it.username to it.accountType })
            .containsExactlyInAnyOrder("GENERAL_USER" to UsageType.GENERAL, adminUsername to UsageType.ADMIN)

          with(accounts.single { it.accountType == UsageType.ADMIN }) {
            assertThat(accountStatus).isEqualTo(AccountStatus.OPEN)
            assertThat(activeCaseload?.id).isEqualTo("CADM_I")
            assertThat(userRoleCodes).isEmpty()
            assertThat(lastLoggedIn).isNull()
            assertThat(createdBy).isEqualTo("LINK_CREATOR")
            assertThat(createdTimestamp).isEqualTo(FIXED_TIME)
            assertThat(modifiedBy).isNull()
            assertThat(modifiedTimestamp).isNull()
          }

          with(accounts.single { it.accountType == UsageType.GENERAL }) {
            assertThat(accountStatus).isEqualTo(AccountStatus.OPEN)
            assertThat(activeCaseload?.id).isEqualTo("WWI")
            assertThat(modifiedBy).isNull()
            assertThat(modifiedTimestamp).isNull()
          }
        }

        val accessibleCaseloads = userAccessibleCaseloadRepository.findAllByIdUsernameIn(listOf(adminUsername))
        assertThat(accessibleCaseloads.map { it.id.caseloadId }).containsExactlyInAnyOrder("NWEB", "CADM_I")
        assertThat(accessibleCaseloads).allSatisfy {
          assertThat(it.createdBy).isEqualTo("LINK_CREATOR")
          assertThat(it.createdTimestamp).isEqualTo(FIXED_TIME)
        }
        assertThat(userAccessibleCaseloadRepository.findAllByIdUsernameIn(listOf("GENERAL_USER")).map { it.id.caseloadId })
          .containsExactly("WWI")

        assertThat(userCaseloadAdministratorRepository.findAllByIdUsernameIn(listOf(adminUsername))).singleElement().satisfies({
          assertThat(it.id.caseloadId).isEqualTo("MDI")
          assertThat(it.caseload.id).isEqualTo("MDI")
          assertThat(it.active).isTrue()
          assertThat(it.expiryDate).isNull()
          assertThat(it.createdBy).isEqualTo("LINK_CREATOR")
          assertThat(it.createdTimestamp).isEqualTo(FIXED_TIME)
          assertThat(it.modifiedBy).isNull()
          assertThat(it.modifiedTimestamp).isNull()
        })
        assertThat(userCaseloadAdministratorRepository.findAllByIdUsernameIn(listOf("GENERAL_USER"))).isEmpty()
      }
    }
  }
}

package uk.gov.justice.digital.hmpps.prisonusersapi.resource

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.data.repository.findByIdOrNull
import org.springframework.web.reactive.function.BodyInserters
import uk.gov.justice.digital.hmpps.prisonusersapi.data.AccountStatus
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UsageType
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserStatus
import uk.gov.justice.digital.hmpps.prisonusersapi.data.migrate.PrisonUserMigrationRequest
import uk.gov.justice.digital.hmpps.prisonusersapi.data.prisonuser.NomisUserAccount
import uk.gov.justice.digital.hmpps.prisonusersapi.data.prisonuser.NomisUserCaseload
import uk.gov.justice.digital.hmpps.prisonusersapi.data.prisonuser.NomisUserCaseloadAdministrator
import uk.gov.justice.digital.hmpps.prisonusersapi.data.prisonuser.NomisUserCaseloadMember
import uk.gov.justice.digital.hmpps.prisonusersapi.data.prisonuser.NomisUserEmail
import uk.gov.justice.digital.hmpps.prisonusersapi.data.prisonuser.NomisUserRole
import uk.gov.justice.digital.hmpps.prisonusersapi.data.sync.PrisonUserSyncRequest
import uk.gov.justice.digital.hmpps.prisonusersapi.integration.IntegrationTestBase
import uk.gov.justice.digital.hmpps.prisonusersapi.integration.helper.DataBuilder
import uk.gov.justice.digital.hmpps.prisonusersapi.integration.helper.UserLockHelper
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserAccessibleCaseloadRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserAccountRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserCaseloadAdministratorRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserCaseloadMemberRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserEmailsRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserRoleRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UsersRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.service.MigrateService
import java.time.LocalDate
import java.time.LocalDateTime

private const val SYNC_ROLE = "ROLE_PRISON_USERS_API__SYNC__RW"
private const val RECONCILIATION_ROLE = "ROLE_PRISON_USERS_API__MIGRATION__RW"

class SyncResourceIntTest : IntegrationTestBase() {

  @Autowired
  private lateinit var migrateService: MigrateService

  @Autowired
  private lateinit var userAccountRepository: UserAccountRepository

  @Autowired
  private lateinit var usersRepository: UsersRepository

  @Autowired
  private lateinit var userAccessibleCaseloadRepository: UserAccessibleCaseloadRepository

  @Autowired
  private lateinit var userEmailsRepository: UserEmailsRepository

  @Autowired
  private lateinit var userRoleRepository: UserRoleRepository

  @Autowired
  private lateinit var userCaseloadAdministratorRepository: UserCaseloadAdministratorRepository

  @Autowired
  private lateinit var userCaseloadMemberRepository: UserCaseloadMemberRepository

  @Autowired
  private lateinit var dataBuilder: DataBuilder

  @Autowired
  private lateinit var userLockHelper: UserLockHelper

  @DisplayName("PUT /sync/user/{legacyStaffId}")
  @Nested
  inner class PutPrisonUserForSync {

    private val legacyStaffId = 222222L
    private val createdAt = LocalDateTime.of(2024, 1, 1, 12, 0)
    private val modifiedAt = LocalDateTime.of(2024, 6, 1, 12, 0)

    @BeforeEach
    internal fun createUser() {
      migrateService.migrateUser(
        PrisonUserMigrationRequest(
          legacyStaffId = legacyStaffId,
          firstName = "Original",
          lastName = "Name",
          status = UserStatus.ACTIVE,
          createdTimestamp = createdAt,
          createdBy = "MIGRATION_TEST",
          emails = listOf(
            syncUserEmail("sync.user@example.org"),
            syncUserEmail("sync.user@justice.gov.uk"),
          ),
          accounts = listOf(
            syncPrisonUserAccount(
              username = "SYNC_USER",
              activeCaseloadId = "LEI",
              caseloads = listOf(syncPrisonUserCaseload("LEI"), syncPrisonUserCaseload("MDI")),
              roles = listOf(
                syncPrisonUserRole(roleCode = "ROLE_OLD_ONE"),
                syncPrisonUserRole(roleCode = "ROLE_OLD_TWO"),
              ),
              memberCaseloads = listOf(
                syncPrisonUserMemberCaseload(
                  caseloadId = "LEI",
                  active = true,
                  startDate = LocalDate.of(2024, 1, 1),
                  expiryDate = LocalDate.of(2025, 1, 31),
                ),
              ),
            ),
            syncPrisonUserAccount(
              username = "SYNC_USER_ADMIN",
              activeCaseloadId = "MDI",
              caseloads = listOf(syncPrisonUserCaseload("MDI")),
              roles = listOf(syncPrisonUserRole(roleCode = "ROLE_ADMIN_OLD")),
              administrationCaseloads = listOf(
                syncPrisonUserAdministrationCaseload(
                  caseloadId = "MDI",
                  active = true,
                  expiryDate = LocalDate.of(2025, 1, 31),
                ),
              ),
            ),
          ),
        ),
      )
    }

    @AfterEach
    internal fun deleteUsers() = dataBuilder.deleteAll()

    // ── Auth checks ──────────────────────────────────────────────────────────

    @Test
    fun `access unauthorized when no authority`() {
      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .body(BodyInserters.fromValue(minimalSyncRequest()))
        .exchange()
        .expectStatus().isUnauthorized
    }

    @Test
    fun `access forbidden when no role`() {
      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf()))
        .body(BodyInserters.fromValue(minimalSyncRequest()))
        .exchange()
        .expectStatus().isForbidden
    }

    @Test
    fun `access forbidden with wrong role`() {
      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf("ROLE_BANANAS")))
        .body(BodyInserters.fromValue(minimalSyncRequest()))
        .exchange()
        .expectStatus().isForbidden
    }

    @Test
    fun `waits for a concurrent lock on the user before updating`() {
      userLockHelper.assertWaitsForUserLock(legacyStaffId) {
        webTestClient.put().uri("/sync/user/$legacyStaffId")
          .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
          .body(BodyInserters.fromValue(minimalSyncRequest(firstName = "Updated")))
          .exchange()
          .expectStatus().isOk
      }

      assertThat(usersRepository.findByLegacyStaffId(legacyStaffId).orElseThrow().firstName).isEqualTo("Updated")
    }

    @Test
    fun `returns conflict and leaves user unchanged when the lock wait times out`() {
      userLockHelper.whileUserLockHeld(legacyStaffId) {
        webTestClient.put().uri("/sync/user/$legacyStaffId")
          .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
          .body(BodyInserters.fromValue(minimalSyncRequest(firstName = "Updated")))
          .exchange()
          .expectStatus().isEqualTo(409)
          .expectBody()
          .jsonPath("$.status").isEqualTo(409)
          .jsonPath("$.userMessage").isEqualTo("Conflict: Unable to acquire user lock")
      }

      assertThat(usersRepository.findByLegacyStaffId(legacyStaffId).orElseThrow().firstName).isEqualTo("Original")
    }

    // ── User does not exist ──────────────────────────────────────────────────

    @Test
    fun `returns 404 when user does not exist`() {
      webTestClient.put().uri("/sync/user/999999")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .body(
          BodyInserters.fromValue(
            minimalSyncRequest(
              accounts = listOf(
                syncAccount(
                  username = "NEW_SYNC_USER",
                  activeCaseloadId = "LEI",
                  caseloads = listOf(syncCaseload("LEI")),
                ),
              ),
            ),
          ),
        )
        .exchange()
        .expectStatus().isNotFound
        .expectBody()
        .jsonPath("status").isEqualTo(404)
        .jsonPath("userMessage").isEqualTo("User not found: User with legacy staff id 999999 not found")
        .jsonPath("developerMessage").isEqualTo("User with legacy staff id 999999 not found")

      assertThat(usersRepository.findByLegacyStaffId(999999)).isEmpty
      assertThat(userAccountRepository.findWithUserAndActiveCaseloadByUsername("NEW_SYNC_USER")).isEmpty
    }

    // ── Validation failures ──────────────────────────────────────────────────

    @Test
    fun unrecognisedAccessibleCaseload() {
      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .body(
          BodyInserters.fromValue(
            minimalSyncRequest(
              accounts = listOf(
                syncAccount(
                  username = "SYNC_USER",
                  activeCaseloadId = "MDI",
                  caseloads = listOf(syncCaseload("NOT_A_CASELOAD")),
                ),
              ),
            ),
          ),
        )
        .exchange()
        .expectStatus().isNotFound
        .expectBody()
        .jsonPath("userMessage")
        .isEqualTo("Caseload not found: Caseload(s) [NOT_A_CASELOAD] not found")
    }

    @Test
    fun activeCaseloadNotFoundAndNoUserAccessibleCaseloads() {
      assertTrue(userAccountRepository.findWithUserAndActiveCaseloadByUsername("testy").isEmpty)

      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .body(
          BodyInserters.fromValue(
            minimalSyncRequest(
              accounts = listOf(
                syncAccount(
                  username = "testy",
                  activeCaseloadId = "NOT_A_CASELOAD",
                ),
              ),
            ),
          ),
        )
        .exchange()
        .expectStatus().isNotFound
        .expectBody()
        .jsonPath("userMessage")
        .isEqualTo("Caseload not found: Active caseload NOT_A_CASELOAD not found for user testy")

      val optionalUserAccount = userAccountRepository.findWithUserAndActiveCaseloadByUsername("testy")
      assertFalse(optionalUserAccount.isPresent)
    }

    @Test
    fun activeCaseloadNotPresentInUserAccessibleCaseloads() {
      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .body(
          BodyInserters.fromValue(
            minimalSyncRequest(
              accounts = listOf(
                syncAccount(
                  username = "testy",
                  activeCaseloadId = "LEI",
                  caseloads = listOf(syncCaseload("MDI")),
                ),
              ),
            ),
          ),
        )
        .exchange()
        .expectStatus().isBadRequest
        .expectBody()
        .jsonPath("userMessage")
        .isEqualTo("Validation failure: Active caseload LEI not found in user accessible caseloads for user testy")
    }

    @Test
    fun activeCaseloadIdOnlyPresentInMigratedUserAccessibleCaseloadRelatingToDifferentUserAccount() {
      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .body(
          BodyInserters.fromValue(
            minimalSyncRequest(
              accounts = listOf(
                syncAccount(
                  username = "testy-1",
                  activeCaseloadId = "MDI",
                  caseloads = listOf(syncCaseload("LEI")),
                ),
                syncAccount(
                  username = "testy-2",
                  activeCaseloadId = "LEI",
                  caseloads = listOf(syncCaseload("MDI")),
                ),
              ),
            ),
          ),
        )
        .exchange()
        .expectStatus().isBadRequest
        .expectBody()
        .jsonPath("userMessage")
        .isEqualTo("Validation failure: Active caseload MDI not found in user accessible caseloads for user testy-1")

      var optionalUserAccount = userAccountRepository.findWithUserAndActiveCaseloadByUsername("testy-1")
      assertFalse(optionalUserAccount.isPresent)

      optionalUserAccount = userAccountRepository.findWithUserAndActiveCaseloadByUsername("testy-2")
      assertFalse(optionalUserAccount.isPresent)
    }

    @Test
    fun activeCaseloadIdOnlyPresentInMigratedUserAccessibleCaseloadRelatingToDifferentUserAccountAndNoUserAccessibleCaseloadsPresentForAccount() {
      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .body(
          BodyInserters.fromValue(
            minimalSyncRequest(
              accounts = listOf(
                syncAccount(
                  username = "testy-1",
                  activeCaseloadId = "MDI",
                ),
                syncAccount(
                  username = "testy-2",
                  activeCaseloadId = "LEI",
                  caseloads = listOf(syncCaseload("MDI"), syncCaseload("LEI")),
                ),
              ),
            ),
          ),
        )
        .exchange()
        .expectStatus().isBadRequest
        .expectBody()
        .jsonPath("userMessage")
        .isEqualTo("Validation failure: Active caseload MDI not found in user accessible caseloads for user testy-1")

      var optionalUserAccount = userAccountRepository.findWithUserAndActiveCaseloadByUsername("testy-1")
      assertFalse(optionalUserAccount.isPresent)

      optionalUserAccount = userAccountRepository.findWithUserAndActiveCaseloadByUsername("testy-2")
      assertFalse(optionalUserAccount.isPresent)
    }

    @Test
    fun activeCaseloadIdSetAndNoUserAccessibleCaseloadsPresent() {
      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .body(
          BodyInserters.fromValue(
            minimalSyncRequest(
              accounts = listOf(
                syncAccount(
                  username = "testy-1",
                  activeCaseloadId = "LEI",
                ),
              ),
            ),
          ),
        )
        .exchange()
        .expectStatus().isBadRequest
        .expectBody()
        .jsonPath("userMessage")
        .isEqualTo("Validation failure: Active caseload LEI not found in user accessible caseloads for user testy-1")
    }

    @Test
    fun incompleteUserInvalid() {
      val request: Map<String, Any?> = mapOf(
        "firstName" to "Test",
        "emails" to emptyList<NomisUserEmail>(),
        "accounts" to emptyList<NomisUserAccount>(),
      )

      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .bodyValue(request)
        .exchange()
        .expectStatus().isBadRequest
        .expectBody()
        .jsonPath("userMessage")
        .isNotEmpty
    }

    @Test
    fun incompleteUserEmailInvalid() {
      val request: Map<String, Any?> = mapOf(
        "firstName" to "Test",
        "lastName" to "User",
        "status" to UserStatus.ACTIVE,
        "createdTimestamp" to LocalDateTime.now(),
        "createdBy" to "TEST_USER",
        "emails" to listOf(
          mapOf<String, Any?>(
            "createdBy" to "Test",
          ),
        ),
        "accounts" to emptyList<NomisUserAccount>(),
      )

      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .bodyValue(request)
        .exchange()
        .expectStatus().isBadRequest
        .expectBody()
        .jsonPath("userMessage")
        .isNotEmpty
    }

    @Test
    fun incompleteUserAccountInvalid() {
      val request: Map<String, Any?> = mapOf(
        "firstName" to "Test",
        "lastName" to "User",
        "status" to UserStatus.ACTIVE,
        "createdTimestamp" to LocalDateTime.now(),
        "createdBy" to "TEST_USER",
        "emails" to emptyList<NomisUserEmail>(),
        "accounts" to listOf(
          mapOf<String, Any?>(
            "username" to "testy",
          ),
        ),
      )

      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .bodyValue(request)
        .exchange()
        .expectStatus().isBadRequest
        .expectBody()
        .jsonPath("userMessage")
        .isNotEmpty
    }

    @Test
    fun incompleteUserAccountCaseloadInvalid() {
      val request: Map<String, Any?> = mapOf(
        "firstName" to "Test",
        "lastName" to "User",
        "status" to UserStatus.ACTIVE,
        "createdTimestamp" to LocalDateTime.now(),
        "createdBy" to "TEST_USER",
        "emails" to emptyList<NomisUserEmail>(),
        "accounts" to listOf(
          mapOf<String, Any?>(
            "username" to "testy",
            "activeCaseloadId" to "LEI",
            "caseloads" to listOf(
              mapOf<String, Any?>(
                "caseloadId" to "LEI",
                "createdTimestamp" to LocalDateTime.now(),
                "createdBy" to "Test",
              ),
              mapOf<String, Any?>(
                "createdBy" to "Test",
              ),
            ),
          ),
        ),
      )

      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .bodyValue(request)
        .exchange()
        .expectStatus().isBadRequest
        .expectBody()
        .jsonPath("userMessage")
        .isNotEmpty
    }

    @Test
    fun incompleteUserAccountRoleInvalid() {
      val request: Map<String, Any?> = mapOf(
        "firstName" to "Test",
        "lastName" to "User",
        "status" to UserStatus.ACTIVE,
        "createdTimestamp" to LocalDateTime.now(),
        "createdBy" to "TEST_USER",
        "emails" to emptyList<NomisUserEmail>(),
        "accounts" to listOf(
          mapOf<String, Any?>(
            "username" to "testy",
            "activeCaseloadId" to "LEI",
            "caseloads" to listOf(
              mapOf<String, Any?>(
                "caseloadId" to "LEI",
                "createdTimestamp" to LocalDateTime.now(),
                "createdBy" to "Test",
              ),
            ),
            "roles" to listOf(
              mapOf<String, Any?>(
                "createdBy" to "Test",
              ),
            ),
          ),
        ),
      )

      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .bodyValue(request)
        .exchange()
        .expectStatus().isBadRequest
        .expectBody()
        .jsonPath("userMessage")
        .isNotEmpty
    }

    // ── Scalar field updates ─────────────────────────────────────────────────

    @Test
    fun `updates user scalar fields`() {
      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .body(
          BodyInserters.fromValue(
            minimalSyncRequest(
              firstName = "UpdatedFirst",
              lastName = "UpdatedLast",
              status = UserStatus.INACT,
              modifiedTimestamp = modifiedAt,
              modifiedBy = "SYNC_TEST",
            ),
          ),
        )
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("$.userId").isNotEmpty
        .jsonPath("$.staffId").isEqualTo(legacyStaffId)

      webTestClient.get().uri("/reconciliation/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(RECONCILIATION_ROLE)))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("firstName").isEqualTo("UpdatedFirst")
        .jsonPath("lastName").isEqualTo("UpdatedLast")
        .jsonPath("status").isEqualTo("INACT")
    }

    // ── Email replacement ────────────────────────────────────────────────────

    @Test
    fun `replaces all emails with those in the request`() {
      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .body(
          BodyInserters.fromValue(
            minimalSyncRequest(
              emails = listOf(
                syncEmail("new.address@justice.gov.uk"),
              ),
            ),
          ),
        )
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("$.userId").isNotEmpty
        .jsonPath("$.staffId").isEqualTo(legacyStaffId)

      webTestClient.get().uri("/reconciliation/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(RECONCILIATION_ROLE)))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("emails.length()").isEqualTo(1)
        .jsonPath("emails[0].email").isEqualTo("new.address@justice.gov.uk")
        .jsonPath("emails[0].isPrimary").isEqualTo(true)
    }

    @Test
    fun `marks justice gov uk email as primary when present`() {
      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .body(
          BodyInserters.fromValue(
            minimalSyncRequest(
              emails = listOf(
                syncEmail("other@example.org"),
                syncEmail("primary@justice.gov.uk"),
              ),
            ),
          ),
        )
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("$.userId").isNotEmpty
        .jsonPath("$.staffId").isEqualTo(legacyStaffId)

      webTestClient.get().uri("/reconciliation/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(RECONCILIATION_ROLE)))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("emails.length()").isEqualTo(2)
        .jsonPath("emails[0].email").isEqualTo("primary@justice.gov.uk")
        .jsonPath("emails[0].isPrimary").isEqualTo(true)
        .jsonPath("emails[1].isPrimary").isEqualTo(false)
    }

    @Test
    fun `stores emails in lower case and removes case-insensitive duplicates`() {
      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .body(
          BodyInserters.fromValue(
            minimalSyncRequest(
              emails = listOf(
                syncEmail("New.Address@Example.ORG"),
                syncEmail("NEW.ADDRESS@JUSTICE.GOV.UK"),
                syncEmail("new.address@example.org"),
              ),
            ),
          ),
        )
        .exchange()
        .expectStatus().isOk

      assertThat(userEmailsRepository.findAllByUserLegacyStaffId(legacyStaffId))
        .extracting<Pair<String, Boolean>> { it.email to it.isPrimary }
        .containsExactlyInAnyOrder(
          "new.address@example.org" to false,
          "new.address@justice.gov.uk" to true,
        )
    }

    @Test
    fun `matches existing emails case-insensitively and stores them in lower case`() {
      val existingEmails = userEmailsRepository.findAllByUserLegacyStaffId(legacyStaffId)
      val existingPrimary = existingEmails.single { it.email == "sync.user@justice.gov.uk" }
      val existingOther = existingEmails.single { it.email == "sync.user@example.org" }
      userEmailsRepository.save(existingPrimary.copy(email = "Sync.User@Justice.GOV.UK"))

      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .body(
          BodyInserters.fromValue(
            minimalSyncRequest(
              emails = listOf(
                syncEmail("SYNC.USER@EXAMPLE.ORG"),
                syncEmail("sync.user@JUSTICE.gov.uk"),
              ),
            ),
          ),
        )
        .exchange()
        .expectStatus().isOk

      assertThat(userEmailsRepository.findAllByUserLegacyStaffId(legacyStaffId))
        .extracting<Triple<Long?, String, Boolean>> { Triple(it.id, it.email, it.isPrimary) }
        .containsExactlyInAnyOrder(
          Triple(existingOther.id, "sync.user@example.org", false),
          Triple(existingPrimary.id, "sync.user@justice.gov.uk", true),
        )
    }

    @Test
    fun `removes existing emails that differ only by case`() {
      val existingOther = userEmailsRepository.findAllByUserLegacyStaffId(legacyStaffId).single { it.email == "sync.user@example.org" }
      userEmailsRepository.save(existingOther.copy(id = null, email = "Sync.User@Example.ORG", isPrimary = false))

      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .body(BodyInserters.fromValue(minimalSyncRequest(emails = listOf(syncEmail("SYNC.USER@example.org")))))
        .exchange()
        .expectStatus().isOk

      assertThat(userEmailsRepository.findAllByUserLegacyStaffId(legacyStaffId))
        .extracting<Triple<Long?, String, Boolean>> { Triple(it.id, it.email, it.isPrimary) }
        .containsExactly(Triple(existingOther.id, "sync.user@example.org", true))
    }

    @Test
    fun `demotes existing primary email when a new primary email is supplied`() {
      val existingPrimary = userEmailsRepository.findAllByUserLegacyStaffId(legacyStaffId).single { it.email == "sync.user@justice.gov.uk" }

      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .body(
          BodyInserters.fromValue(
            minimalSyncRequest(emails = listOf(syncEmail("New.Primary@Justice.gov.uk"), syncEmail("SYNC.USER@justice.gov.uk"))),
          ),
        )
        .exchange()
        .expectStatus().isOk

      assertThat(userEmailsRepository.findAllByUserLegacyStaffId(legacyStaffId))
        .extracting<Pair<String, Boolean>> { it.email to it.isPrimary }
        .containsExactlyInAnyOrder("new.primary@justice.gov.uk" to true, "sync.user@justice.gov.uk" to false)
      assertThat(userEmailsRepository.findByIdOrNull(existingPrimary.id!!)?.isPrimary).isFalse()
    }

    @Test
    fun `clears all emails when request has empty email list`() {
      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .body(BodyInserters.fromValue(minimalSyncRequest(emails = emptyList())))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("$.userId").isNotEmpty
        .jsonPath("$.staffId").isEqualTo(legacyStaffId)

      webTestClient.get().uri("/reconciliation/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(RECONCILIATION_ROLE)))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("emails.length()").isEqualTo(0)
    }

    // ── Account field updates ────────────────────────────────────────────────

    @Test
    fun `updates account scalar fields including lastLoggedIn`() {
      val lastLoggedIn = LocalDateTime.of(2024, 5, 10, 8, 30)

      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .body(
          BodyInserters.fromValue(
            minimalSyncRequest(
              accounts = listOf(
                syncAccount(
                  username = "SYNC_USER",
                  accountStatus = AccountStatus.LOCKED,
                  activeCaseloadId = "MDI",
                  lastLoggedIn = lastLoggedIn,
                  caseloads = listOf(syncCaseload("MDI")),
                ),
                syncAccount(
                  username = "SYNC_USER_ADMIN",
                  activeCaseloadId = "MDI",
                  caseloads = listOf(syncCaseload("MDI")),
                ),
              ),
            ),
          ),
        )
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("$.userId").isNotEmpty
        .jsonPath("$.staffId").isEqualTo(legacyStaffId)

      webTestClient.get().uri("/reconciliation/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(RECONCILIATION_ROLE)))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("accounts[0].username").isEqualTo("SYNC_USER")
        .jsonPath("accounts[0].accountStatus").isEqualTo("LOCKED")
        .jsonPath("accounts[0].activeCaseloadId").isEqualTo("MDI")
        .jsonPath("accounts[0].lastLoggedIn").isEqualTo("2024-05-10T08:30:00")
    }

    // ── Role replacement ─────────────────────────────────────────────────────

    @Test
    fun `replaces all roles on an account`() {
      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .body(
          BodyInserters.fromValue(
            minimalSyncRequest(
              accounts = listOf(
                syncAccount(
                  username = "SYNC_USER",
                  activeCaseloadId = "LEI",
                  caseloads = listOf(syncCaseload("LEI")),
                  roles = listOf(
                    syncRole("ROLE_NEW_ONE"),
                    syncRole("ROLE_NEW_TWO"),
                    syncRole("ROLE_NEW_THREE"),
                  ),
                ),
                syncAccount(
                  username = "SYNC_USER_ADMIN",
                  activeCaseloadId = "MDI",
                  caseloads = listOf(syncCaseload("MDI")),
                ),
              ),
            ),
          ),
        )
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("$.userId").isNotEmpty
        .jsonPath("$.staffId").isEqualTo(legacyStaffId)

      webTestClient.get().uri("/reconciliation/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(RECONCILIATION_ROLE)))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("accounts[0].username").isEqualTo("SYNC_USER")
        .jsonPath("accounts[0].roles.length()").isEqualTo(3)
        .jsonPath("accounts[0].roles[0].roleCode").isEqualTo("ROLE_NEW_ONE")
        .jsonPath("accounts[0].roles[1].roleCode").isEqualTo("ROLE_NEW_THREE")
        .jsonPath("accounts[0].roles[2].roleCode").isEqualTo("ROLE_NEW_TWO")
        // OLD roles should be gone
        .jsonPath("accounts[1].username").isEqualTo("SYNC_USER_ADMIN")
        .jsonPath("accounts[1].roles.length()").isEqualTo(0)
    }

    // ── Accessible caseload replacement ──────────────────────────────────────

    @Test
    fun `replaces all accessible caseloads on an account`() {
      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .body(
          BodyInserters.fromValue(
            minimalSyncRequest(
              accounts = listOf(
                syncAccount(
                  username = "SYNC_USER",
                  activeCaseloadId = "WWI",
                  caseloads = listOf(
                    syncCaseload("WWI"),
                  ),
                ),
                syncAccount(
                  username = "SYNC_USER_ADMIN",
                  activeCaseloadId = "MDI",
                  caseloads = listOf(syncCaseload("MDI")),
                ),
              ),
            ),
          ),
        )
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("$.userId").isNotEmpty
        .jsonPath("$.staffId").isEqualTo(legacyStaffId)

      webTestClient.get().uri("/reconciliation/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(RECONCILIATION_ROLE)))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("accounts[0].username").isEqualTo("SYNC_USER")
        .jsonPath("accounts[0].caseloads.length()").isEqualTo(1)
        .jsonPath("accounts[0].caseloads[0].caseloadId").isEqualTo("WWI")
    }

    @Test
    fun `replaces administration and member caseload collections`() {
      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .body(
          BodyInserters.fromValue(
            minimalSyncRequest(
              accounts = listOf(
                syncAccount(
                  username = "SYNC_USER",
                  activeCaseloadId = "WWI",
                  caseloads = listOf(syncCaseload("WWI")),
                  memberCaseloads = listOf(
                    syncMemberCaseload(
                      caseloadId = "WWI",
                      active = false,
                      startDate = LocalDate.of(2024, 6, 1),
                      expiryDate = LocalDate.of(2026, 2, 28),
                      modifiedTimestamp = modifiedAt,
                      modifiedBy = "SYNC_TEST",
                    ),
                  ),
                ),
                syncAccount(
                  username = "SYNC_USER_ADMIN",
                  activeCaseloadId = "LEI",
                  caseloads = listOf(syncCaseload("LEI")),
                  administrationCaseloads = listOf(
                    syncAdministrationCaseload(
                      caseloadId = "LEI",
                      active = false,
                      expiryDate = LocalDate.of(2026, 2, 28),
                      modifiedTimestamp = modifiedAt,
                      modifiedBy = "SYNC_TEST",
                    ),
                  ),
                ),
              ),
            ),
          ),
        )
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("$.userId").isNotEmpty
        .jsonPath("$.staffId").isEqualTo(legacyStaffId)

      val administrators = userCaseloadAdministratorRepository.findAllByIdUsernameIn(listOf("SYNC_USER", "SYNC_USER_ADMIN"))
      assertThat(administrators).hasSize(1)
      assertThat(administrators.single().id.username).isEqualTo("SYNC_USER_ADMIN")
      assertThat(administrators.single().id.caseloadId).isEqualTo("LEI")
      assertThat(administrators.single().active).isFalse()
      assertThat(administrators.single().expiryDate).isEqualTo(LocalDate.of(2026, 2, 28))
      assertThat(administrators.single().modifiedBy).isEqualTo("SYNC_TEST")
      assertThat(administrators.single().modifiedTimestamp).isEqualTo(modifiedAt)

      val members = userCaseloadMemberRepository.findAllByIdUsernameIn(listOf("SYNC_USER", "SYNC_USER_ADMIN"))
      assertThat(members).hasSize(1)
      assertThat(members.single().id.username).isEqualTo("SYNC_USER")
      assertThat(members.single().id.caseloadId).isEqualTo("WWI")
      assertThat(members.single().active).isFalse()
      assertThat(members.single().startDate).isEqualTo(LocalDate.of(2024, 6, 1))
      assertThat(members.single().expiryDate).isEqualTo(LocalDate.of(2026, 2, 28))
      assertThat(members.single().modifiedBy).isEqualTo("SYNC_TEST")
      assertThat(members.single().modifiedTimestamp).isEqualTo(modifiedAt)
    }

    // ── Account removal ──────────────────────────────────────────────────────

    @Test
    fun `removes accounts absent from the request`() {
      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .body(
          BodyInserters.fromValue(
            minimalSyncRequest(
              accounts = listOf(
                // Only keep SYNC_USER_ADMIN; SYNC_USER should be removed
                syncAccount(
                  username = "SYNC_USER_ADMIN",
                  activeCaseloadId = "MDI",
                  caseloads = listOf(syncCaseload("MDI")),
                ),
              ),
            ),
          ),
        )
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("$.userId").isNotEmpty
        .jsonPath("$.staffId").isEqualTo(legacyStaffId)

      webTestClient.get().uri("/reconciliation/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(RECONCILIATION_ROLE)))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("accounts.length()").isEqualTo(1)
        .jsonPath("accounts[0].username").isEqualTo("SYNC_USER_ADMIN")
    }

    // ── Account creation ─────────────────────────────────────────────────────

    @Test
    fun `creates new accounts present in the request but not in the database`() {
      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .body(
          BodyInserters.fromValue(
            minimalSyncRequest(
              accounts = listOf(
                syncAccount(
                  username = "SYNC_USER",
                  activeCaseloadId = "LEI",
                  caseloads = listOf(syncCaseload("LEI")),
                ),
                syncAccount(
                  username = "SYNC_USER_ADMIN",
                  activeCaseloadId = "MDI",
                  caseloads = listOf(syncCaseload("MDI")),
                ),
                syncAccount(
                  username = "SYNC_USER_NEW",
                  activeCaseloadId = "WWI",
                  caseloads = listOf(syncCaseload("WWI")),
                  roles = listOf(syncRole("ROLE_BRAND_NEW")),
                ),
              ),
            ),
          ),
        )
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("$.userId").isNotEmpty
        .jsonPath("$.staffId").isEqualTo(legacyStaffId)

      webTestClient.get().uri("/reconciliation/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(RECONCILIATION_ROLE)))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("accounts.length()").isEqualTo(3)
        .jsonPath("accounts[2].username").isEqualTo("SYNC_USER_NEW")
        .jsonPath("accounts[2].activeCaseloadId").isEqualTo("WWI")
        .jsonPath("accounts[2].caseloads.length()").isEqualTo(1)
        .jsonPath("accounts[2].caseloads[0].caseloadId").isEqualTo("WWI")
        .jsonPath("accounts[2].roles.length()").isEqualTo(1)
        .jsonPath("accounts[2].roles[0].roleCode").isEqualTo("ROLE_BRAND_NEW")
    }

    // ── Caseload not found ───────────────────────────────────────────────────

    @Test
    fun `returns 404 when a caseload in the request does not exist`() {
      webTestClient.put().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .body(
          BodyInserters.fromValue(
            minimalSyncRequest(
              accounts = listOf(
                syncAccount(
                  username = "SYNC_USER",
                  activeCaseloadId = "LEI",
                  caseloads = listOf(syncCaseload("DOES_NOT_EXIST")),
                ),
              ),
            ),
          ),
        )
        .exchange()
        .expectStatus().isNotFound
        .expectBody()
        .jsonPath("userMessage").value<String> { msg ->
          assert(msg.contains("DOES_NOT_EXIST")) { "Expected message to mention the missing caseload but was: $msg" }
        }
    }
  }

  @DisplayName("DELETE /sync/user/{legacyStaffId}")
  @Nested
  inner class DeletePrisonUserForSync {

    private val legacyStaffId = 222222L

    @BeforeEach
    internal fun createUser() {
      migrateService.migrateUser(
        minimalSyncRequest(
          accounts = listOf(
            syncAccount(
              username = "SYNC_USER",
              activeCaseloadId = "LEI",
              caseloads = listOf(syncCaseload("LEI"), syncCaseload("MDI")),
              roles = listOf(syncRole("ROLE_DELETE_ME")),
              memberCaseloads = listOf(
                syncMemberCaseload(
                  caseloadId = "LEI",
                  active = true,
                  startDate = LocalDate.of(2024, 1, 1),
                  expiryDate = LocalDate.of(2025, 1, 31),
                ),
              ),
            ),
            syncAccount(
              username = "SYNC_USER_ADMIN",
              activeCaseloadId = "MDI",
              caseloads = listOf(syncCaseload("MDI")),
              administrationCaseloads = listOf(
                syncAdministrationCaseload(
                  caseloadId = "MDI",
                  active = true,
                  expiryDate = LocalDate.of(2025, 1, 31),
                ),
              ),
            ),
          ),
        ).toMigrationRequest(legacyStaffId),
      )
    }

    @AfterEach
    internal fun deleteUsers() = dataBuilder.deleteAll()

    @Test
    fun `access unauthorized when no authority`() {
      webTestClient.delete().uri("/sync/user/$legacyStaffId")
        .exchange()
        .expectStatus().isUnauthorized
    }

    @Test
    fun `access forbidden when no role`() {
      webTestClient.delete().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf()))
        .exchange()
        .expectStatus().isForbidden
    }

    @Test
    fun `access forbidden with wrong role`() {
      webTestClient.delete().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf("ROLE_BANANAS")))
        .exchange()
        .expectStatus().isForbidden
    }

    @Test
    fun `waits for a concurrent lock on the user before deleting`() {
      userLockHelper.assertWaitsForUserLock(legacyStaffId) {
        webTestClient.delete().uri("/sync/user/$legacyStaffId")
          .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
          .exchange()
          .expectStatus().isNoContent
      }

      assertFalse(usersRepository.existsUsersByLegacyStaffId(legacyStaffId))
    }

    @Test
    fun `returns conflict and does not delete the user when the lock wait times out`() {
      userLockHelper.whileUserLockHeld(legacyStaffId) {
        webTestClient.delete().uri("/sync/user/$legacyStaffId")
          .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
          .exchange()
          .expectStatus().isEqualTo(409)
          .expectBody()
          .jsonPath("$.status").isEqualTo(409)
          .jsonPath("$.userMessage").isEqualTo("Conflict: Unable to acquire user lock")
      }

      assertThat(usersRepository.existsUsersByLegacyStaffId(legacyStaffId)).isTrue()
    }

    @Test
    fun `deletes user and all linked data`() {
      webTestClient.delete().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .exchange()
        .expectStatus().isNoContent

      assertFalse(usersRepository.existsUsersByLegacyStaffId(legacyStaffId))
      assertFalse(userAccountRepository.existsByUsername("SYNC_USER"))
      assertFalse(userAccountRepository.existsByUsername("SYNC_USER_ADMIN"))
      assertTrue(userAccessibleCaseloadRepository.findAllByIdUsernameIn(listOf("SYNC_USER", "SYNC_USER_ADMIN")).isEmpty())
      assertTrue(userRoleRepository.findAllByIdUsernameIn(listOf("SYNC_USER", "SYNC_USER_ADMIN")).isEmpty())
      assertTrue(userCaseloadAdministratorRepository.findAllByIdUsernameIn(listOf("SYNC_USER", "SYNC_USER_ADMIN")).isEmpty())
      assertTrue(userCaseloadMemberRepository.findAllByIdUsernameIn(listOf("SYNC_USER", "SYNC_USER_ADMIN")).isEmpty())
      assertTrue(userEmailsRepository.findAllByUserLegacyStaffId(legacyStaffId).isEmpty())

      webTestClient.get().uri("/reconciliation/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(RECONCILIATION_ROLE)))
        .exchange()
        .expectStatus().isNotFound
        .expectBody()
        .jsonPath("userMessage").isEqualTo("User not found: User with legacy staff id $legacyStaffId not found")

      webTestClient.delete().uri("/sync/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf(SYNC_ROLE)))
        .exchange()
        .expectStatus().isNotFound
        .expectBody()
        .jsonPath("userMessage").isEqualTo("User not found: User with legacy staff id $legacyStaffId not found")
    }
  }

  // ── Builder helpers ──────────────────────────────────────────────────────

  private fun minimalSyncRequest(
    firstName: String = "Original",
    lastName: String = "Name",
    status: UserStatus = UserStatus.ACTIVE,
    modifiedTimestamp: LocalDateTime? = null,
    modifiedBy: String? = null,
    emails: List<NomisUserEmail> = listOf(
      syncEmail("sync.user@example.org"),
      syncEmail("sync.user@justice.gov.uk"),
    ),
    accounts: List<NomisUserAccount> = listOf(
      syncAccount(username = "SYNC_USER", activeCaseloadId = "LEI", caseloads = listOf(syncCaseload("LEI"))),
      syncAccount(
        username = "SYNC_USER_ADMIN",
        activeCaseloadId = "MDI",
        caseloads = listOf(syncCaseload("MDI")),
      ),
    ),
  ) = PrisonUserSyncRequest(
    firstName = firstName,
    lastName = lastName,
    status = status,
    createdTimestamp = LocalDateTime.of(2024, 1, 1, 12, 0),
    createdBy = "SYNC_TEST",
    modifiedTimestamp = modifiedTimestamp,
    modifiedBy = modifiedBy,
    emails = emails,
    accounts = accounts,
  )

  private fun PrisonUserSyncRequest.toMigrationRequest(legacyStaffId: Long) = PrisonUserMigrationRequest(
    legacyStaffId = legacyStaffId,
    firstName = firstName,
    lastName = lastName,
    status = status,
    createdTimestamp = createdTimestamp,
    createdBy = createdBy,
    modifiedTimestamp = modifiedTimestamp,
    modifiedBy = modifiedBy,
    emails = emails,
    accounts = accounts,
  )

  private fun syncEmail(email: String) = NomisUserEmail(
    email = email,
    createdTimestamp = LocalDateTime.of(2024, 1, 1, 12, 0),
    createdBy = "SYNC_TEST",
  )

  private fun syncAccount(
    username: String,
    accountType: UsageType = UsageType.GENERAL,
    accountStatus: AccountStatus = AccountStatus.OPEN,
    activeCaseloadId: String? = null,
    lastLoggedIn: LocalDateTime? = null,
    caseloads: List<NomisUserCaseload> = emptyList(),
    roles: List<NomisUserRole> = emptyList(),
    administrationCaseloads: List<NomisUserCaseloadAdministrator> = emptyList(),
    memberCaseloads: List<NomisUserCaseloadMember> = emptyList(),
  ) = NomisUserAccount(
    username = username,
    accountType = accountType,
    accountStatus = accountStatus,
    activeCaseloadId = activeCaseloadId,
    lastLoggedIn = lastLoggedIn,
    caseloads = caseloads,
    roles = roles,
    administrationCaseloads = administrationCaseloads,
    memberCaseloads = memberCaseloads,
    createdTimestamp = LocalDateTime.of(2024, 1, 1, 12, 0),
    createdBy = "SYNC_TEST",
  )

  private fun syncCaseload(caseloadId: String) = NomisUserCaseload(
    caseloadId = caseloadId,
    createdTimestamp = LocalDateTime.of(2024, 1, 1, 12, 0),
    createdBy = "SYNC_TEST",
  )

  private fun syncRole(roleCode: String) = NomisUserRole(
    roleCode = roleCode,
    createdTimestamp = LocalDateTime.of(2024, 1, 1, 12, 0),
    createdBy = "SYNC_TEST",
  )

  private fun syncAdministrationCaseload(
    caseloadId: String,
    active: Boolean,
    expiryDate: LocalDate,
    modifiedTimestamp: LocalDateTime? = null,
    modifiedBy: String? = null,
  ) = NomisUserCaseloadAdministrator(
    caseloadId = caseloadId,
    active = active,
    expiryDate = expiryDate,
    createdTimestamp = LocalDateTime.of(2024, 1, 1, 12, 0),
    createdBy = "SYNC_TEST",
    modifiedTimestamp = modifiedTimestamp,
    modifiedBy = modifiedBy,
  )

  private fun syncMemberCaseload(
    caseloadId: String,
    active: Boolean,
    startDate: LocalDate,
    expiryDate: LocalDate,
    modifiedTimestamp: LocalDateTime? = null,
    modifiedBy: String? = null,
  ) = NomisUserCaseloadMember(
    caseloadId = caseloadId,
    active = active,
    startDate = startDate,
    expiryDate = expiryDate,
    createdTimestamp = LocalDateTime.of(2024, 1, 1, 12, 0),
    createdBy = "SYNC_TEST",
    modifiedTimestamp = modifiedTimestamp,
    modifiedBy = modifiedBy,
  )

  private fun syncPrisonUserAccount(
    username: String,
    activeCaseloadId: String,
    caseloads: List<NomisUserCaseload> = listOf(),
    roles: List<NomisUserRole> = listOf(),
    administrationCaseloads: List<NomisUserCaseloadAdministrator> = listOf(),
    memberCaseloads: List<NomisUserCaseloadMember> = listOf(),
  ) = NomisUserAccount(
    username = username,
    accountType = UsageType.GENERAL,
    accountStatus = AccountStatus.OPEN,
    activeCaseloadId = activeCaseloadId,
    createdTimestamp = LocalDateTime.of(2024, 1, 1, 12, 0),
    createdBy = "MIGRATION_TEST",
    caseloads = caseloads,
    roles = roles,
    administrationCaseloads = administrationCaseloads,
    memberCaseloads = memberCaseloads,
  )

  private fun syncUserEmail(email: String) = NomisUserEmail(
    email = email,
    createdTimestamp = LocalDateTime.of(2024, 1, 1, 12, 0),
    createdBy = "MIGRATION_TEST",
  )

  private fun syncPrisonUserCaseload(caseloadId: String) = NomisUserCaseload(
    caseloadId = caseloadId,
    createdTimestamp = LocalDateTime.of(2024, 1, 1, 12, 0),
    createdBy = "MIGRATION_TEST",
  )

  private fun syncPrisonUserRole(roleCode: String) = NomisUserRole(
    roleCode = roleCode,
    createdTimestamp = LocalDateTime.of(2024, 1, 1, 12, 0),
    createdBy = "MIGRATION_TEST",
  )

  private fun syncPrisonUserAdministrationCaseload(
    caseloadId: String,
    active: Boolean,
    expiryDate: LocalDate,
    modifiedTimestamp: LocalDateTime? = null,
    modifiedBy: String? = null,
  ) = NomisUserCaseloadAdministrator(
    caseloadId = caseloadId,
    active = active,
    expiryDate = expiryDate,
    createdTimestamp = LocalDateTime.of(2024, 1, 1, 12, 0),
    createdBy = "MIGRATION_TEST",
    modifiedTimestamp = modifiedTimestamp,
    modifiedBy = modifiedBy,
  )

  private fun syncPrisonUserMemberCaseload(
    caseloadId: String,
    active: Boolean,
    startDate: LocalDate,
    expiryDate: LocalDate,
    modifiedTimestamp: LocalDateTime? = null,
    modifiedBy: String? = null,
  ) = NomisUserCaseloadMember(
    caseloadId = caseloadId,
    active = active,
    startDate = startDate,
    expiryDate = expiryDate,
    createdTimestamp = LocalDateTime.of(2024, 1, 1, 12, 0),
    createdBy = "MIGRATION_TEST",
    modifiedTimestamp = modifiedTimestamp,
    modifiedBy = modifiedBy,
  )
}

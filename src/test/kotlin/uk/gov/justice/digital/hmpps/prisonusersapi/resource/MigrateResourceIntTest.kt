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
import uk.gov.justice.digital.hmpps.prisonusersapi.integration.IntegrationTestBase
import uk.gov.justice.digital.hmpps.prisonusersapi.integration.helper.DataBuilder
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserAccountRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserCaseloadAdministratorRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserCaseloadMemberRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UsersRepository
import java.time.LocalDate
import java.time.LocalDateTime

private const val MIGRATION_ROLE = "ROLE_PRISON_USERS_API__MIGRATION__RW"
private val CREATED_AT: LocalDateTime = LocalDateTime.of(2024, 1, 1, 12, 0)

class MigrateResourceIntTest(
  @Autowired private val dataBuilder: DataBuilder,
  @Autowired private val usersRepository: UsersRepository,
  @Autowired private val userAccountRepository: UserAccountRepository,
  @Autowired private val userCaseloadAdministratorRepository: UserCaseloadAdministratorRepository,
  @Autowired private val userCaseloadMemberRepository: UserCaseloadMemberRepository,
) : IntegrationTestBase() {

  @DisplayName("POST /migrate/user")
  @Nested
  inner class MigratePrisonUser {

    @Nested
    inner class Security {
      @Test
      fun `access unauthorized when no authority`() {
        webTestClient.post().uri("/migrate/user")
          .bodyValue(migrationRequest(legacyStaffId = 333333))
          .exchange()
          .expectStatus().isUnauthorized
      }

      @Test
      fun `access forbidden when no role`() {
        webTestClient.post().uri("/migrate/user")
          .headers(setAuthorisation(roles = listOf()))
          .bodyValue(migrationRequest(legacyStaffId = 333333))
          .exchange()
          .expectStatus().isForbidden
      }

      @Test
      fun `access forbidden with sync role`() {
        webTestClient.post().uri("/migrate/user")
          .headers(setAuthorisation(roles = listOf("ROLE_PRISON_USERS_API__SYNC__RW")))
          .bodyValue(migrationRequest(legacyStaffId = 333333))
          .exchange()
          .expectStatus().isForbidden

        assertThat(usersRepository.existsUsersByLegacyStaffId(333333)).isFalse()
      }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    inner class Validation {
      private val existingLegacyStaffId = 444444L

      @BeforeAll
      fun createExistingUser() {
        dataBuilder.generalUser()
          .username("EXISTING_USER")
          .firstName("Existing")
          .lastName("User")
          .legacyStaffId(existingLegacyStaffId)
          .atPrison("LEI")
          .buildAndSave()
      }

      @AfterAll
      fun deleteUsers() = dataBuilder.deleteAll()

      @Test
      fun `rejects migration when user already exists`() {
        webTestClient.post().uri("/migrate/user")
          .headers(setAuthorisation(roles = listOf(MIGRATION_ROLE)))
          .bodyValue(
            migrationRequest(
              legacyStaffId = existingLegacyStaffId,
              firstName = "Changed",
              accounts = listOf(account(username = "ANOTHER_USER", activeCaseloadId = "MDI", caseloads = listOf(caseload("MDI")))),
            ),
          )
          .exchange()
          .expectStatus().isBadRequest
          .expectBody()
          .jsonPath("$.status").isEqualTo(400)
          .jsonPath("$.userMessage").isEqualTo("Validation failure: User with legacy staff id $existingLegacyStaffId already exists")

        val user = usersRepository.findByLegacyStaffId(existingLegacyStaffId).orElseThrow()
        assertThat(user.firstName).isEqualTo("Existing")
        assertThat(userAccountRepository.findWithUserAndActiveCaseloadByUsername("ANOTHER_USER")).isEmpty
      }

      @Test
      fun `rejects migration when an account username is already in use`() {
        webTestClient.post().uri("/migrate/user")
          .headers(setAuthorisation(roles = listOf(MIGRATION_ROLE)))
          .bodyValue(
            migrationRequest(
              legacyStaffId = 555555,
              accounts = listOf(
                account(username = "NEW_USERNAME", activeCaseloadId = "MDI", caseloads = listOf(caseload("MDI"))),
                account(username = "EXISTING_USER", activeCaseloadId = "MDI", caseloads = listOf(caseload("MDI"))),
              ),
            ),
          )
          .exchange()
          .expectStatus().isBadRequest
          .expectBody()
          .jsonPath("$.status").isEqualTo(400)
          .jsonPath("$.userMessage").isEqualTo("Validation failure: Username(s) [EXISTING_USER] already in use")

        assertThat(usersRepository.existsUsersByLegacyStaffId(555555)).isFalse()
        assertThat(userAccountRepository.findWithUserAndActiveCaseloadByUsername("NEW_USERNAME")).isEmpty
        val existingAccount = userAccountRepository.findWithUserAndActiveCaseloadByUsername("EXISTING_USER").orElseThrow()
        assertThat(existingAccount.user.legacyStaffId).isEqualTo(existingLegacyStaffId)
        assertThat(existingAccount.activeCaseload?.id).isEqualTo("LEI")
      }

      @Test
      fun `rejects migration when the same username appears more than once in the request`() {
        webTestClient.post().uri("/migrate/user")
          .headers(setAuthorisation(roles = listOf(MIGRATION_ROLE)))
          .bodyValue(
            migrationRequest(
              legacyStaffId = 555555,
              accounts = listOf(
                account(username = "DUPLICATE_USER", activeCaseloadId = "MDI", caseloads = listOf(caseload("MDI"))),
                account(username = "DUPLICATE_USER", activeCaseloadId = "LEI", caseloads = listOf(caseload("LEI"))),
              ),
            ),
          )
          .exchange()
          .expectStatus().isBadRequest
          .expectBody()
          .jsonPath("$.userMessage").isEqualTo("Validation failure: Username(s) [DUPLICATE_USER] appear more than once in the request")

        assertThat(usersRepository.existsUsersByLegacyStaffId(555555)).isFalse()
        assertThat(userAccountRepository.findWithUserAndActiveCaseloadByUsername("DUPLICATE_USER")).isEmpty
      }

      @Test
      fun `rejects request without legacyStaffId`() {
        val request = mapOf(
          "firstName" to "Test",
          "lastName" to "User",
          "status" to UserStatus.ACTIVE,
          "createdTimestamp" to CREATED_AT,
          "createdBy" to "MIGRATION_TEST",
        )

        webTestClient.post().uri("/migrate/user")
          .headers(setAuthorisation(roles = listOf(MIGRATION_ROLE)))
          .bodyValue(request)
          .exchange()
          .expectStatus().isBadRequest
          .expectBody()
          .jsonPath("$.userMessage").value<String> { assertThat(it).startsWith("Validation failure: JSON parse error").contains("legacyStaffId") }
      }

      @Test
      fun `rejects request with null legacyStaffId`() {
        val request = mapOf(
          "legacyStaffId" to null,
          "firstName" to "Test",
          "lastName" to "User",
          "status" to UserStatus.ACTIVE,
          "createdTimestamp" to CREATED_AT,
          "createdBy" to "MIGRATION_TEST",
        )

        webTestClient.post().uri("/migrate/user")
          .headers(setAuthorisation(roles = listOf(MIGRATION_ROLE)))
          .bodyValue(request)
          .exchange()
          .expectStatus().isBadRequest
      }

      @Test
      fun `rejects incomplete user`() {
        webTestClient.post().uri("/migrate/user")
          .headers(setAuthorisation(roles = listOf(MIGRATION_ROLE)))
          .bodyValue(mapOf("legacyStaffId" to 555555, "firstName" to "Test"))
          .exchange()
          .expectStatus().isBadRequest
          .expectBody()
          .jsonPath("$.userMessage").isNotEmpty

        assertThat(usersRepository.existsUsersByLegacyStaffId(555555)).isFalse()
      }

      @Test
      fun `returns 404 and creates nothing when a caseload does not exist`() {
        webTestClient.post().uri("/migrate/user")
          .headers(setAuthorisation(roles = listOf(MIGRATION_ROLE)))
          .bodyValue(
            migrationRequest(
              legacyStaffId = 555555,
              accounts = listOf(account(username = "MIGRATE_USER", activeCaseloadId = "MDI", caseloads = listOf(caseload("NOT_A_CASELOAD")))),
            ),
          )
          .exchange()
          .expectStatus().isNotFound
          .expectBody()
          .jsonPath("$.userMessage").isEqualTo("Caseload not found: Caseload(s) [NOT_A_CASELOAD] not found")

        assertThat(usersRepository.existsUsersByLegacyStaffId(555555)).isFalse()
      }

      @Test
      fun `returns 404 and creates nothing when the active caseload does not exist`() {
        webTestClient.post().uri("/migrate/user")
          .headers(setAuthorisation(roles = listOf(MIGRATION_ROLE)))
          .bodyValue(
            migrationRequest(
              legacyStaffId = 555555,
              accounts = listOf(account(username = "MIGRATE_USER", activeCaseloadId = "NOT_A_CASELOAD", caseloads = listOf(caseload("MDI")))),
            ),
          )
          .exchange()
          .expectStatus().isNotFound
          .expectBody()
          .jsonPath("$.userMessage").isEqualTo("Caseload not found: Caseload(s) [NOT_A_CASELOAD] not found")

        assertThat(usersRepository.existsUsersByLegacyStaffId(555555)).isFalse()
        assertThat(userAccountRepository.findWithUserAndActiveCaseloadByUsername("MIGRATE_USER")).isEmpty
      }

      @Test
      fun `returns 400 and creates nothing when active caseload is not an accessible caseload`() {
        webTestClient.post().uri("/migrate/user")
          .headers(setAuthorisation(roles = listOf(MIGRATION_ROLE)))
          .bodyValue(
            migrationRequest(
              legacyStaffId = 555555,
              accounts = listOf(account(username = "MIGRATE_USER", activeCaseloadId = "LEI", caseloads = listOf(caseload("MDI")))),
            ),
          )
          .exchange()
          .expectStatus().isBadRequest
          .expectBody()
          .jsonPath("$.userMessage").isEqualTo("Validation failure: Active caseload LEI not found in user accessible caseloads for user MIGRATE_USER")

        assertThat(usersRepository.existsUsersByLegacyStaffId(555555)).isFalse()
        assertThat(userAccountRepository.findWithUserAndActiveCaseloadByUsername("MIGRATE_USER")).isEmpty
      }
    }

    @Nested
    inner class HappyPath {
      @AfterEach
      fun deleteUsers() = dataBuilder.deleteAll()

      @Test
      fun `creates user with all linked data`() {
        webTestClient.post().uri("/migrate/user")
          .headers(setAuthorisation(roles = listOf(MIGRATION_ROLE)))
          .bodyValue(
            migrationRequest(
              legacyStaffId = 666666,
              firstName = "MigratedFirst",
              lastName = "MigratedLast",
              emails = listOf(email("migrated.user@example.org"), email("migrated.user@justice.gov.uk")),
              accounts = listOf(
                account(
                  username = "MIGRATED_USER",
                  activeCaseloadId = "LEI",
                  caseloads = listOf(caseload("LEI"), caseload("MDI")),
                  roles = listOf(role("ROLE_ONE"), role("ROLE_TWO")),
                  memberCaseloads = listOf(
                    NomisUserCaseloadMember(
                      caseloadId = "LEI",
                      active = true,
                      startDate = LocalDate.of(2024, 1, 1),
                      expiryDate = LocalDate.of(2026, 1, 31),
                      createdTimestamp = CREATED_AT,
                      createdBy = "MIGRATION_TEST",
                    ),
                  ),
                ),
                account(
                  username = "MIGRATED_USER_ADMIN",
                  accountType = UsageType.ADMIN,
                  activeCaseloadId = "MDI",
                  caseloads = listOf(caseload("MDI")),
                  administrationCaseloads = listOf(
                    NomisUserCaseloadAdministrator(
                      caseloadId = "MDI",
                      active = true,
                      expiryDate = LocalDate.of(2026, 1, 31),
                      createdTimestamp = CREATED_AT,
                      createdBy = "MIGRATION_TEST",
                    ),
                  ),
                ),
              ),
            ),
          )
          .exchange()
          .expectStatus().isCreated
          .expectBody()
          .jsonPath("$.userId").isNotEmpty
          .jsonPath("$.staffId").isEqualTo(666666)

        webTestClient.get().uri("/reconciliation/user/666666")
          .headers(setAuthorisation(roles = listOf(MIGRATION_ROLE)))
          .exchange()
          .expectStatus().isOk
          .expectBody()
          .jsonPath("staffId").isEqualTo(666666)
          .jsonPath("firstName").isEqualTo("MigratedFirst")
          .jsonPath("lastName").isEqualTo("MigratedLast")
          .jsonPath("status").isEqualTo("ACTIVE")
          .jsonPath("emails.length()").isEqualTo(2)
          .jsonPath("$.emails[?(@.email == 'migrated.user@justice.gov.uk')].isPrimary").isEqualTo(true)
          .jsonPath("$.emails[?(@.email == 'migrated.user@example.org')].isPrimary").isEqualTo(false)
          .jsonPath("accounts.length()").isEqualTo(2)
          .jsonPath("$.accounts[?(@.username == 'MIGRATED_USER')].activeCaseloadId").isEqualTo("LEI")
          .jsonPath("$.accounts[?(@.username == 'MIGRATED_USER')].roles.length()").isEqualTo(2)
          .jsonPath("$.accounts[?(@.username == 'MIGRATED_USER')].caseloads.length()").isEqualTo(2)
          .jsonPath("$.accounts[?(@.username == 'MIGRATED_USER_ADMIN')].activeCaseloadId").isEqualTo("MDI")

        val administrators = userCaseloadAdministratorRepository.findAllByIdUsernameIn(listOf("MIGRATED_USER", "MIGRATED_USER_ADMIN"))
        assertThat(administrators).hasSize(1)
        assertThat(administrators.single().id.username).isEqualTo("MIGRATED_USER_ADMIN")
        assertThat(administrators.single().id.caseloadId).isEqualTo("MDI")
        assertThat(administrators.single().expiryDate).isEqualTo(LocalDate.of(2026, 1, 31))

        val members = userCaseloadMemberRepository.findAllByIdUsernameIn(listOf("MIGRATED_USER", "MIGRATED_USER_ADMIN"))
        assertThat(members).hasSize(1)
        assertThat(members.single().id.username).isEqualTo("MIGRATED_USER")
        assertThat(members.single().id.caseloadId).isEqualTo("LEI")
        assertThat(members.single().startDate).isEqualTo(LocalDate.of(2024, 1, 1))
      }

      @Test
      fun `stores emails in lower case and removes case-insensitive duplicates`() {
        webTestClient.post().uri("/migrate/user")
          .headers(setAuthorisation(roles = listOf(MIGRATION_ROLE)))
          .bodyValue(
            migrationRequest(
              legacyStaffId = 888888,
              emails = listOf(
                email("Migrated.User@Example.ORG"),
                email("MIGRATED.USER@JUSTICE.GOV.UK"),
                email("migrated.user@example.org"),
              ),
            ),
          )
          .exchange()
          .expectStatus().isCreated

        webTestClient.get().uri("/reconciliation/user/888888")
          .headers(setAuthorisation(roles = listOf(MIGRATION_ROLE)))
          .exchange()
          .expectStatus().isOk
          .expectBody()
          .jsonPath("emails.length()").isEqualTo(2)
          .jsonPath("$.emails[?(@.email == 'migrated.user@justice.gov.uk')].isPrimary").isEqualTo(true)
          .jsonPath("$.emails[?(@.email == 'migrated.user@example.org')].isPrimary").isEqualTo(false)
      }

      @Test
      fun `creates user with no emails or accounts`() {
        webTestClient.post().uri("/migrate/user")
          .headers(setAuthorisation(roles = listOf(MIGRATION_ROLE)))
          .bodyValue(migrationRequest(legacyStaffId = 777777))
          .exchange()
          .expectStatus().isCreated
          .expectBody()
          .jsonPath("$.staffId").isEqualTo(777777)

        val user = usersRepository.findByLegacyStaffId(777777).orElseThrow()
        assertThat(user.firstName).isEqualTo("Migrated")
        assertThat(user.userEmails).isEmpty()
      }
    }
  }

  private fun migrationRequest(
    legacyStaffId: Long,
    firstName: String = "Migrated",
    lastName: String = "User",
    emails: List<NomisUserEmail> = emptyList(),
    accounts: List<NomisUserAccount> = emptyList(),
  ) = PrisonUserMigrationRequest(
    legacyStaffId = legacyStaffId,
    firstName = firstName,
    lastName = lastName,
    status = UserStatus.ACTIVE,
    createdTimestamp = CREATED_AT,
    createdBy = "MIGRATION_TEST",
    emails = emails,
    accounts = accounts,
  )

  private fun email(email: String) = NomisUserEmail(email = email, createdTimestamp = CREATED_AT, createdBy = "MIGRATION_TEST")

  private fun account(
    username: String,
    accountType: UsageType = UsageType.GENERAL,
    activeCaseloadId: String? = null,
    caseloads: List<NomisUserCaseload> = emptyList(),
    roles: List<NomisUserRole> = emptyList(),
    administrationCaseloads: List<NomisUserCaseloadAdministrator> = emptyList(),
    memberCaseloads: List<NomisUserCaseloadMember> = emptyList(),
  ) = NomisUserAccount(
    username = username,
    accountType = accountType,
    accountStatus = AccountStatus.OPEN,
    activeCaseloadId = activeCaseloadId,
    caseloads = caseloads,
    roles = roles,
    administrationCaseloads = administrationCaseloads,
    memberCaseloads = memberCaseloads,
    createdTimestamp = CREATED_AT,
    createdBy = "MIGRATION_TEST",
  )

  private fun caseload(caseloadId: String) = NomisUserCaseload(caseloadId = caseloadId, createdTimestamp = CREATED_AT, createdBy = "MIGRATION_TEST")

  private fun role(roleCode: String) = NomisUserRole(roleCode = roleCode, createdTimestamp = CREATED_AT, createdBy = "MIGRATION_TEST")
}

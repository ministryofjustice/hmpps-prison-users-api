package uk.gov.justice.digital.hmpps.prisonusersapi.resource

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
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
import uk.gov.justice.digital.hmpps.prisonusersapi.service.MigrateService
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class ReconciliationResourceIntTest : IntegrationTestBase() {

  @Autowired
  private lateinit var migrateService: MigrateService

  @Autowired
  private lateinit var dataBuilder: DataBuilder

  @DisplayName("GET /reconciliation/user/{legacyStaffId}")
  @Nested
  inner class GetPrisonUserForReconciliation {
    private val legacyStaffId = 111111L

    @BeforeEach
    internal fun createUser() {
      migrateService.migrateUser(
        PrisonUserMigrationRequest(
          legacyStaffId = legacyStaffId,
          firstName = "Recon",
          lastName = "User",
          status = UserStatus.ACTIVE,
          createdTimestamp = LocalDateTime.now(),
          createdBy = "MIGRATION_TEST",
          emails = listOf(
            syncPrisonUserEmail("person@example.org"),
            syncPrisonUserEmail("person@justice.gov.uk"),
          ),
          accounts = listOf(
            userAccount(
              username = "RECON_USER",
              activeCaseloadId = "LEI",
              caseloads = listOf(
                accessibleCaseload(caseloadId = "LEI"),
                accessibleCaseload(caseloadId = "MDI"),
              ),
              roles = listOf(
                userRole(roleCode = "ROLE_ALPHA"),
                userRole(roleCode = "ROLE_BRAVO"),
              ),
              administrationCaseloads = listOf(
                userCaseloadAdministrator(caseloadId = "LEI", active = true, expiryDate = LocalDate.of(2026, 1, 1)),
                userCaseloadAdministrator(caseloadId = "MDI", active = false),
              ),
              memberCaseloads = listOf(
                userCaseloadMember(caseloadId = "MDI", active = true, startDate = LocalDate.of(2025, 1, 1)),
              ),
            ),
            userAccount(
              username = "RECON_USER_2",
              activeCaseloadId = "MDI",
              caseloads = listOf(
                accessibleCaseload(caseloadId = "MDI"),
              ),
              roles = listOf(
                userRole(roleCode = "ROLE_CHARLIE"),
              ),
              administrationCaseloads = listOf(
                userCaseloadAdministrator(caseloadId = "MDI", active = true),
              ),
              memberCaseloads = listOf(
                userCaseloadMember(caseloadId = "MDI", active = false, startDate = LocalDate.of(2024, 5, 5), expiryDate = LocalDate.of(2025, 12, 31)),
              ),
            ),
          ),
        ),
      )
    }

    @AfterEach
    internal fun deleteUsers() = dataBuilder.deleteAll()

    @Test
    fun `access unauthorized when no authority`() {
      webTestClient.get().uri("/reconciliation/user/$legacyStaffId")
        .exchange()
        .expectStatus().isUnauthorized
    }

    @Test
    fun `access forbidden when no role`() {
      webTestClient.get().uri("/reconciliation/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf()))
        .exchange()
        .expectStatus().isForbidden
    }

    @Test
    fun `access forbidden with wrong role`() {
      webTestClient.get().uri("/reconciliation/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf("ROLE_BANANAS")))
        .exchange()
        .expectStatus().isForbidden
    }

    @Test
    fun `user not found`() {
      webTestClient.get().uri("/reconciliation/user/999999")
        .headers(setAuthorisation(roles = listOf("ROLE_PRISON_USERS_API__MIGRATION__RW")))
        .exchange()
        .expectStatus().isNotFound
        .expectBody()
        .jsonPath("userMessage").isEqualTo("User not found: User with legacy staff id 999999 not found")
    }

    @Test
    fun `get full reconciliation user payload`() {
      webTestClient.get().uri("/reconciliation/user/$legacyStaffId")
        .headers(setAuthorisation(roles = listOf("ROLE_PRISON_USERS_API__MIGRATION__RW")))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("userId").exists()
        .jsonPath("staffId").isEqualTo(legacyStaffId)
        .jsonPath("firstName").isEqualTo("Recon")
        .jsonPath("lastName").isEqualTo("User")
        .jsonPath("status").isEqualTo("ACTIVE")
        .jsonPath("emails.length()").isEqualTo(2)
        .jsonPath("emails[0].email").isEqualTo("person@justice.gov.uk")
        .jsonPath("emails[0].isPrimary").isEqualTo(true)
        .jsonPath("accounts.length()").isEqualTo(2)
        .jsonPath("accounts[0].username").isEqualTo("RECON_USER")
        .jsonPath("accounts[0].lastLoggedIn").isEqualTo(LocalDateTime.of(2022, 1, 1, 1, 1).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME))
        .jsonPath("accounts[0].roles.length()").isEqualTo(2)
        .jsonPath("accounts[0].roles[0].roleCode").isEqualTo("ROLE_ALPHA")
        .jsonPath("accounts[0].roles[1].roleCode").isEqualTo("ROLE_BRAVO")
        .jsonPath("accounts[0].caseloads.length()").isEqualTo(2)
        .jsonPath("accounts[0].caseloads[0].caseloadId").isEqualTo("LEI")
        .jsonPath("accounts[0].caseloads[1].caseloadId").isEqualTo("MDI")
        .jsonPath("accounts[0].administrationCaseloads.length()").isEqualTo(2)
        .jsonPath("accounts[0].administrationCaseloads[0].caseloadId").isEqualTo("LEI")
        .jsonPath("accounts[0].administrationCaseloads[0].active").isEqualTo(true)
        .jsonPath("accounts[0].administrationCaseloads[1].caseloadId").isEqualTo("MDI")
        .jsonPath("accounts[0].administrationCaseloads[1].active").isEqualTo(false)
        .jsonPath("accounts[0].memberCaseloads.length()").isEqualTo(1)
        .jsonPath("accounts[0].memberCaseloads[0].caseloadId").isEqualTo("MDI")
        .jsonPath("accounts[0].memberCaseloads[0].startDate").isEqualTo("2025-01-01")
        .jsonPath("accounts[1].username").isEqualTo("RECON_USER_2")
        .jsonPath("accounts[1].roles[0].roleCode").isEqualTo("ROLE_CHARLIE")
        .jsonPath("accounts[1].activeCaseloadId").isEqualTo("MDI")
        .jsonPath("accounts[1].administrationCaseloads[0].caseloadId").isEqualTo("MDI")
        .jsonPath("accounts[1].memberCaseloads[0].caseloadId").isEqualTo("MDI")
        .jsonPath("accounts[1].memberCaseloads[0].active").isEqualTo(false)
    }
  }

  private fun userAccount(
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
    lastLoggedIn = LocalDateTime.of(2022, 1, 1, 1, 1),
    createdTimestamp = LocalDateTime.now(),
    createdBy = "MIGRATION_TEST",
    caseloads = caseloads,
    roles = roles,
    administrationCaseloads = administrationCaseloads,
    memberCaseloads = memberCaseloads,
  )

  private fun syncPrisonUserEmail(email: String) = NomisUserEmail(
    email = email,
    createdTimestamp = LocalDateTime.now(),
    createdBy = "MIGRATION_TEST",
  )

  private fun accessibleCaseload(caseloadId: String) = NomisUserCaseload(
    caseloadId = caseloadId,
    createdTimestamp = LocalDateTime.now(),
    createdBy = "MIGRATION_TEST",
  )

  private fun userRole(roleCode: String) = NomisUserRole(
    roleCode = roleCode,
    createdTimestamp = LocalDateTime.now(),
    createdBy = "MIGRATION_TEST",
  )

  private fun userCaseloadAdministrator(
    caseloadId: String,
    active: Boolean,
    expiryDate: LocalDate? = null,
  ) = NomisUserCaseloadAdministrator(
    caseloadId = caseloadId,
    active = active,
    expiryDate = expiryDate,
    createdTimestamp = LocalDateTime.now(),
    createdBy = "MIGRATION_TEST",
  )

  private fun userCaseloadMember(
    caseloadId: String,
    active: Boolean,
    startDate: LocalDate,
    expiryDate: LocalDate? = null,
  ) = NomisUserCaseloadMember(
    caseloadId = caseloadId,
    active = active,
    startDate = startDate,
    expiryDate = expiryDate,
    createdTimestamp = LocalDateTime.now(),
    createdBy = "MIGRATION_TEST",
  )
}

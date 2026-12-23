package uk.gov.justice.digital.hmpps.prisonusersapi.resource

import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType.APPLICATION_JSON
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.test.json.JsonCompareMode
import org.springframework.test.web.reactive.server.WebTestClient
import uk.gov.justice.digital.hmpps.prisonusersapi.data.AccountStatus
import uk.gov.justice.digital.hmpps.prisonusersapi.integration.IntegrationTestBase
import uk.gov.justice.digital.hmpps.prisonusersapi.integration.helper.DataBuilder
import uk.gov.justice.digital.hmpps.prisonusersapi.integration.helper.defaultUser
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserEmail
import java.time.LocalDate
import java.time.LocalDateTime

class UserResourceIntTest(
  @Autowired private var dataBuilder: DataBuilder,
  @Autowired private var jdbcTemplate: NamedParameterJdbcTemplate,
) : IntegrationTestBase() {

  @DisplayName("GET /users/staff/{staffId}")
  @Nested
  @TestInstance(TestInstance.Lifecycle.PER_CLASS)
  inner class GetStaffDetails {
    @BeforeAll
    fun createUsers() {
      dataBuilder.generalUser()
        .username("STAFF_GENERAL")
        .firstName("JANE")
        .lastName("SMITH")
        .withPrimaryEmail("jane@example.com")
        .status(AccountStatus.LOCKED)
        .withAdminAccount("STAFF_ADMIN")
        .buildAndSave()
      dataBuilder.saveUser(defaultUser().copy(legacyStaffId = 123457, firstName = "NO", lastName = "ACCOUNT"))
    }

    @AfterAll
    fun deleteUsers() = dataBuilder.deleteAll()

    @Test
    fun `requires authentication`() {
      webTestClient.get().uri("/users/staff/123456").exchange().expectStatus().isUnauthorized
    }

    @Test
    fun `requires an authorised role`() {
      webTestClient.get().uri("/users/staff/123456")
        .headers(setAuthorisation(roles = listOf("ROLE_MANAGE_NOMIS_USER_ACCOUNT")))
        .exchange().expectStatus().isForbidden
    }

    @ParameterizedTest
    @ValueSource(strings = ["ROLE_MAINTAIN_ACCESS_ROLES_ADMIN", "ROLE_MAINTAIN_ACCESS_ROLES", "ROLE_VIEW_NOMIS_STAFF_DETAILS"])
    fun `accepts authorised roles`(role: String) {
      webTestClient.get().uri("/users/staff/123456")
        .headers(setAuthorisation(roles = listOf(role)))
        .exchange().expectStatus().isOk
    }

    @Test
    fun `unknown staff ID returns not found`() {
      webTestClient.get().uri("/users/staff/999999")
        .headers(setAuthorisation(roles = listOf("ROLE_VIEW_NOMIS_STAFF_DETAILS")))
        .exchange().expectStatus().isNotFound
    }

    @Test
    fun `non-numeric staff ID returns bad request`() {
      webTestClient.get().uri("/users/staff/not-a-number")
        .headers(setAuthorisation(roles = listOf("ROLE_VIEW_NOMIS_STAFF_DETAILS")))
        .exchange().expectStatus().isBadRequest
    }

    @Test
    fun `returns both accounts including inactive accounts and caseloads`() {
      webTestClient.get().uri("/users/staff/123456")
        .headers(setAuthorisation(roles = listOf("ROLE_VIEW_NOMIS_STAFF_DETAILS")))
        .exchange().expectStatus().isOk
        .expectBody()
        .jsonPath("$.staffId").isEqualTo(123456)
        .jsonPath("$.firstName").isEqualTo("Jane")
        .jsonPath("$.lastName").isEqualTo("Smith")
        .jsonPath("$.status").isEqualTo("ACTIVE")
        .jsonPath("$.primaryEmail").isEqualTo("jane@example.com")
        .jsonPath("$.generalAccount.username").isEqualTo("STAFF_GENERAL")
        .jsonPath("$.generalAccount.active").isEqualTo(false)
        .jsonPath("$.generalAccount.accountType").isEqualTo("GENERAL")
        .jsonPath("$.generalAccount.activeCaseload.id").isEqualTo("WWI")
        .jsonPath("$.generalAccount.caseloads[0].id").isEqualTo("WWI")
        .jsonPath("$.adminAccount.username").isEqualTo("STAFF_ADMIN")
        .jsonPath("$.adminAccount.active").isEqualTo(true)
        .jsonPath("$.adminAccount.accountType").isEqualTo("ADMIN")
        .jsonPath("$.adminAccount.activeCaseload").doesNotExist()
        .jsonPath("$.adminAccount.caseloads").isArray
        .jsonPath("$.adminAccount.caseloads.length()").isEqualTo(0)
    }

    @Test
    fun `omits missing accounts and email`() {
      webTestClient.get().uri("/users/staff/123457")
        .headers(setAuthorisation(roles = listOf("ROLE_VIEW_NOMIS_STAFF_DETAILS")))
        .exchange().expectStatus().isOk
        .expectBody().json(
          """{"staffId":123457,"firstName":"No","lastName":"Account","status":"ACTIVE"}""",
          JsonCompareMode.STRICT,
        )
    }
  }

  @DisplayName("GET /users/staff/{staffId}/emails")
  @Nested
  @TestInstance(TestInstance.Lifecycle.PER_CLASS)
  inner class GetStaffEmails {
    @BeforeAll
    fun createUsers() {
      val withEmails = defaultUser().copy(legacyStaffId = 223456, firstName = "WITH", lastName = "EMAILS")
      listOf("primary@justice.gov.uk" to true, "other@example.com" to false).forEach { [address, primary] ->
        withEmails.addUserEmail(
          UserEmail(email = address, isPrimary = primary, createdBy = "TEST", createdTimestamp = LocalDateTime.now(), user = withEmails),
        )
      }
      dataBuilder.saveUser(withEmails)
      dataBuilder.saveUser(defaultUser().copy(legacyStaffId = 223457, firstName = "NO", lastName = "EMAILS"))
    }

    @AfterAll
    fun deleteUsers() = dataBuilder.deleteAll()

    @Test
    fun `requires authentication`() {
      webTestClient.get().uri("/users/staff/223456/emails").exchange().expectStatus().isUnauthorized
    }

    @Test
    fun `requires an authorised role`() {
      webTestClient.get().uri("/users/staff/223456/emails")
        .headers(setAuthorisation(roles = listOf("ROLE_MANAGE_NOMIS_USER_ACCOUNT")))
        .exchange().expectStatus().isForbidden
    }

    @ParameterizedTest
    @ValueSource(
      strings = [
        "ROLE_MAINTAIN_ACCESS_ROLES_ADMIN",
        "ROLE_MAINTAIN_ACCESS_ROLES",
        "ROLE_VIEW_NOMIS_STAFF_DETAILS",
        "ROLE_STAFF_SEARCH",
      ],
    )
    fun `accepts authorised roles`(role: String) {
      webTestClient.get().uri("/users/staff/223456/emails")
        .headers(setAuthorisation(roles = listOf(role)))
        .exchange().expectStatus().isOk
    }

    @Test
    fun `unknown staff ID returns not found`() {
      webTestClient.get().uri("/users/staff/999999/emails")
        .headers(setAuthorisation(roles = listOf("ROLE_VIEW_NOMIS_STAFF_DETAILS")))
        .exchange().expectStatus().isNotFound
    }

    @Test
    fun `non-numeric staff ID returns bad request`() {
      webTestClient.get().uri("/users/staff/not-a-number/emails")
        .headers(setAuthorisation(roles = listOf("ROLE_VIEW_NOMIS_STAFF_DETAILS")))
        .exchange().expectStatus().isBadRequest
    }

    @Test
    fun `returns all emails for staff`() {
      webTestClient.get().uri("/users/staff/223456/emails")
        .headers(setAuthorisation(roles = listOf("ROLE_VIEW_NOMIS_STAFF_DETAILS")))
        .exchange().expectStatus().isOk
        .expectBody().json(
          """["primary@justice.gov.uk","other@example.com"]""",
          JsonCompareMode.LENIENT,
        )
        .jsonPath("$.length()").isEqualTo(2)
    }

    @Test
    fun `returns empty list when staff has no emails`() {
      webTestClient.get().uri("/users/staff/223457/emails")
        .headers(setAuthorisation(roles = listOf("ROLE_VIEW_NOMIS_STAFF_DETAILS")))
        .exchange().expectStatus().isOk
        .expectBody().json("[]", JsonCompareMode.STRICT)
    }
  }

  @DisplayName("GET /users/basic/{username}")
  @Nested
  inner class GetUserAccountBasicDetailsByUsername {

    @BeforeEach
    internal fun createUsers() {
      with(dataBuilder) {
        generalUser()
          .username("marco.rossi")
          .firstName("Marco")
          .lastName("Rossi")
          .status(AccountStatus.EXPIRED_GRACE)
          .buildAndSave()
      }
    }

    @AfterEach
    internal fun deleteUsers() {
      dataBuilder.deleteAll()
    }

    @Test
    fun `access unauthorized when no authority`() {
      webTestClient.get().uri("/users/basic/marco.rossi")
        .exchange()
        .expectStatus().isUnauthorized
    }

    @Test
    fun `access forbidden when no role`() {
      webTestClient.get().uri("/users/basic/marco.rossi")
        .headers(setAuthorisation(roles = listOf()))
        .exchange()
        .expectStatus().isForbidden
    }

    @Test
    fun `access forbidden with wrong role`() {
      webTestClient.get().uri("/users/basic/marco.rossi")
        .headers(setAuthorisation(roles = listOf("ROLE_BANANAS")))
        .exchange()
        .expectStatus().isForbidden
    }

    @Test
    fun `get user not found`() {
      webTestClient.get().uri("/users/basic/dummy")
        .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
        .exchange()
        .expectStatus().isNotFound
    }

    @Test
    fun `get user with role ROLE_MAINTAIN_ACCESS_ROLES_ADMIN`() {
      webTestClient.get().uri("/users/basic/marco.rossi")
        .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("username").isEqualTo("marco.rossi")
        .jsonPath("accountStatus").isEqualTo("EXPIRED_GRACE")
        .jsonPath("firstName").isEqualTo("Marco")
        .jsonPath("lastName").isEqualTo("Rossi")
        .jsonPath("enabled").isEqualTo("true")
        .jsonPath("activeCaseloadId").isEqualTo("WWI")
        .jsonPath("staffId").exists()
    }

    @Test
    fun `get user with role ROLE_MAINTAIN_ACCESS_ROLES`() {
      webTestClient.get().uri("/users/basic/marco.rossi")
        .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES")))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("staffId").exists()
    }

    @Test
    fun `get user with role ROLE_MANAGE_NOMIS_USER_ACCOUNT`() {
      webTestClient.get().uri("/users/basic/marco.rossi")
        .headers(setAuthorisation(roles = listOf("ROLE_MANAGE_NOMIS_USER_ACCOUNT")))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("staffId").exists()
    }

    @Test
    fun `get user with role ROLE_VIEW_NOMIS_STAFF_DETAILS`() {
      webTestClient.get().uri("/users/basic/marco.rossi")
        .headers(setAuthorisation(roles = listOf("ROLE_VIEW_NOMIS_STAFF_DETAILS")))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("staffId").exists()
    }
  }

  @DisplayName("POST /users/basic/find-by-usernames")
  @Nested
  inner class FindUserAccountBasicDetailsByUsernames {
    val uri = "/users/basic/find-by-usernames"

    @BeforeEach
    internal fun createUsers() {
      with(dataBuilder) {
        generalUser().username("marco.rossi").firstName("Marco").lastName("Rossi").status(AccountStatus.EXPIRED_GRACE)
          .buildAndSave()
      }
    }

    @AfterEach
    internal fun deleteUsers() = dataBuilder.deleteAll()

    @Test
    fun `access unauthorised when no authorisation`() {
      val usernames = listOf<String>()
      webTestClient.post().uri(uri)
        .bodyValue(usernames)
        .exchange()
        .expectStatus().isUnauthorized
    }

    @Test
    fun `access forbidden when no role`() {
      val usernames = listOf("marco.rossi")
      webTestClient.post().uri(uri)
        .bodyValue(usernames)
        .headers(setAuthorisation(roles = listOf()))
        .exchange()
        .expectStatus().isForbidden
    }

    @Test
    fun `user forbidden with wrong role`() {
      val usernames = listOf("marco.rossi")
      webTestClient.post().uri(uri)
        .bodyValue(usernames)
        .headers(setAuthorisation(roles = listOf("ROLE_BANANAS")))
        .exchange()
        .expectStatus().isForbidden
    }

    @Test
    fun `user not found`() {
      val usernames = listOf("not.found")
      webTestClient.post().uri(uri)
        .bodyValue(usernames)
        .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
        .exchange()
        .expectStatus().isOk
        .expectHeader().contentType(APPLICATION_JSON)
        .expectBody()
        .json("{}")
    }

    @ParameterizedTest(name = "access ok with authorised role {0}")
    @ValueSource(
      strings = [
        "ROLE_MAINTAIN_ACCESS_ROLES_ADMIN",
        "ROLE_MAINTAIN_ACCESS_ROLES",
        "ROLE_MANAGE_NOMIS_USER_ACCOUNT",
        "ROLE_VIEW_NOMIS_STAFF_DETAILS",
      ],
    )
    fun `access ok with authorised role {0}`(authorisedRole: String) {
      val username = "marco.rossi"
      val usernames = listOf(username)

      val spec = webTestClient.post().uri(uri)
        .bodyValue(usernames)
        .headers(setAuthorisation(roles = listOf(authorisedRole)))
        .exchange()
        .expectStatus().isOk
        .expectBody()

      assertUserJson(spec, username)
    }

    private fun assertUserJson(spec: WebTestClient.BodyContentSpec, username: String) {
      spec
        .jsonPath("['$username'].username").isEqualTo(username)
        .jsonPath("['$username'].accountStatus").isEqualTo("EXPIRED_GRACE")
        .jsonPath("['$username'].firstName").isEqualTo("Marco")
        .jsonPath("['$username'].lastName").isEqualTo("Rossi")
        .jsonPath("['$username'].enabled").isEqualTo("true")
        .jsonPath("['$username'].activeCaseloadId").isEqualTo("WWI")
        .jsonPath("['$username'].staffId").exists()
    }
  }

  @DisplayName("GET /users/{username}")
  @Nested
  inner class GetUserByUsername {
    private val expectedLastLogonDate = LocalDateTime.of(2026, 7, 1, 9, 10, 11)

    @BeforeEach
    internal fun createUsers() {
      with(dataBuilder) {
        generalUser()
          .username("marco.rossi")
          .firstName("Marco")
          .lastName("Rossi")
          .withRoleCodes("DPS_USER", "DPS_ADMIN")
          .withPrimaryEmail("marco.rossi@justice.gov.uk")
          .withLastLogonDate(expectedLastLogonDate)
          .buildAndSave()
      }
    }

    @AfterEach
    internal fun deleteUsers() = dataBuilder.deleteAll()

    @Test
    fun `access forbidden when no authority`() {
      webTestClient.get().uri("/users/marco.rossi")
        .exchange()
        .expectStatus().isUnauthorized
    }

    @Test
    fun `access forbidden when no role`() {
      webTestClient.get().uri("/users/marco.rossi")
        .headers(setAuthorisation(roles = listOf()))
        .exchange()
        .expectStatus().isForbidden
    }

    @Test
    fun `get user forbidden with wrong role`() {
      webTestClient.get().uri("/users/marco.rossi")
        .headers(setAuthorisation(roles = listOf("ROLE_BANANAS")))
        .exchange()
        .expectStatus().isForbidden
    }

    @Test
    fun `get user not found`() {
      webTestClient.get().uri("/users/dummy")
        .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
        .exchange()
        .expectStatus().isNotFound
    }

    @Test
    fun `get user with role ROLE_MAINTAIN_ACCESS_ROLES_ADMIN`() {
      webTestClient.get().uri("/users/marco.rossi")
        .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES_ADMIN")))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("username").isEqualTo("marco.rossi")
        .jsonPath("staffId").isEqualTo(123456)
        .jsonPath("firstName").isEqualTo("Marco")
        .jsonPath("lastName").isEqualTo("Rossi")
        .jsonPath("activeCaseloadId").isEqualTo("WWI")
        .jsonPath("accountStatus").isEqualTo("OPEN")
        .jsonPath("accountType").isEqualTo("GENERAL")
        .jsonPath("dpsRoleCodes.length()").isEqualTo(2)
        .jsonPath("dpsRoleCodes[?(@ == 'DPS_USER')]").exists()
        .jsonPath("dpsRoleCodes[?(@ == 'DPS_ADMIN')]").exists()
        .jsonPath("accountNonLocked").isEqualTo(true)
        .jsonPath("credentialsNonExpired").isEqualTo(true)
        .jsonPath("enabled").isEqualTo(true)
        .jsonPath("admin").isEqualTo(false)
        .jsonPath("active").isEqualTo(true)
        .jsonPath("staffStatus").isEqualTo("ACTIVE")
        .jsonPath("primaryEmail").isEqualTo("marco.rossi@justice.gov.uk")
        .jsonPath("lastLogonDate").isEqualTo("2026-07-01T09:10:11")
    }

    @Test
    fun `get user with role ROLE_MAINTAIN_ACCESS_ROLES`() {
      webTestClient.get().uri("/users/marco.rossi")
        .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES")))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("staffId").exists()
    }

    @Test
    fun `get user with role ROLE_MANAGE_NOMIS_USER_ACCOUNT`() {
      webTestClient.get().uri("/users/marco.rossi")
        .headers(setAuthorisation(roles = listOf("ROLE_MANAGE_NOMIS_USER_ACCOUNT")))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("staffId").exists()
    }

    @Test
    fun `get user with role ROLE_VIEW_NOMIS_STAFF_DETAILS`() {
      webTestClient.get().uri("/users/marco.rossi")
        .headers(setAuthorisation(roles = listOf("ROLE_VIEW_NOMIS_STAFF_DETAILS")))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("staffId").exists()
    }
  }

  @DisplayName("GET /users/{username}/administered-by/{localAdministratorUsername}")
  @Nested
  inner class IsUserAdministeredBy {
    @BeforeEach
    internal fun createUsers() {
      with(dataBuilder) {
        generalUser().username("JON_LSA").legacyStaffId(700001).atPrisons("WWI").buildAndSave()
        generalUser().username("mike.dean").legacyStaffId(700002).atPrisons("WWI").buildAndSave()
        generalUser().username("mark.brown").legacyStaffId(700003).atPrisons("BXI").buildAndSave()
      }

      addCaseloadAdministrator("JON_LSA", "WWI")
      addCaseloadMember("mike.dean", "WWI")
      addCaseloadMember("mark.brown", "BXI")
    }

    @AfterEach
    internal fun deleteUsers() = dataBuilder.deleteAll()

    @Test
    fun `access unauthorized when no authority`() {
      webTestClient.get().uri("/users/mike.dean/administered-by/JON_LSA")
        .exchange()
        .expectStatus().isUnauthorized
    }

    @Test
    fun `access unauthorized with wrong role`() {
      webTestClient.get().uri("/users/mike.dean/administered-by/JON_LSA")
        .headers(setAuthorisation(roles = listOf("ROLE_VIEW_NOMIS_STAFF_DETAILS")))
        .exchange()
        .expectStatus().isForbidden
    }

    @Test
    fun `true when the user is in a local admin authority the local administrator administers`() {
      webTestClient.get().uri("/users/mike.dean/administered-by/JON_LSA")
        .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES"), username = "JON_LSA"))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("username").isEqualTo("mike.dean")
        .jsonPath("localAdministratorUsername").isEqualTo("JON_LSA")
        .jsonPath("administered").isEqualTo(true)
    }

    @Test
    fun `false when the user is only in another local admin authority`() {
      webTestClient.get().uri("/users/mark.brown/administered-by/JON_LSA")
        .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES"), username = "JON_LSA"))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("administered").isEqualTo(false)
    }

    @Test
    fun `false when the user does not exist`() {
      webTestClient.get().uri("/users/dummy/administered-by/JON_LSA")
        .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES")))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("administered").isEqualTo(false)
    }

    @Test
    fun `false when the local administrator does not exist`() {
      webTestClient.get().uri("/users/mike.dean/administered-by/dummy")
        .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES")))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("administered").isEqualTo(false)
    }

    @Test
    fun `false when the user's membership of the authority is inactive`() {
      dataBuilder.generalUser()
        .username("sam.inactive")
        .legacyStaffId(700004)
        .atPrisons("WWI")
        .buildAndSave()
      addCaseloadMember("sam.inactive", "WWI", active = false)

      webTestClient.get().uri("/users/sam.inactive/administered-by/JON_LSA")
        .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES")))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("administered").isEqualTo(false)
    }

    @Test
    fun `false when the administrator's assignment to the authority is inactive`() {
      dataBuilder.generalUser()
        .username("OLD_LSA")
        .legacyStaffId(700004)
        .atPrisons("WWI")
        .buildAndSave()
      addCaseloadAdministrator("OLD_LSA", "WWI", active = false)

      webTestClient.get().uri("/users/mike.dean/administered-by/OLD_LSA")
        .headers(setAuthorisation(roles = listOf("ROLE_MAINTAIN_ACCESS_ROLES")))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .jsonPath("administered").isEqualTo(false)
    }

    private fun addCaseloadAdministrator(username: String, caseloadId: String, active: Boolean = true) {
      jdbcTemplate.update(
        "INSERT INTO user_caseload_administrators (username, caseload_id, active, created_by) VALUES (:username, :caseloadId, :active, 'TEST')",
        mapOf("username" to username, "caseloadId" to caseloadId, "active" to active),
      )
    }

    private fun addCaseloadMember(username: String, caseloadId: String, active: Boolean = true) {
      jdbcTemplate.update(
        "INSERT INTO user_caseload_members (username, caseload_id, start_date, active, created_by) VALUES (:username, :caseloadId, :startDate, :active, 'TEST')",
        mapOf("username" to username, "caseloadId" to caseloadId, "startDate" to LocalDate.now(), "active" to active),
      )
    }
  }

  @DisplayName("GET /users/attributes/lastnames")
  @Nested
  @TestInstance(TestInstance.Lifecycle.PER_CLASS)
  inner class FindAllUserLastNames {

    @BeforeAll
    internal fun createUsers() {
      with(dataBuilder) {
        generalUser().username("michael.jones").legacyStaffId(800001).lastName("JONES")
          .status(AccountStatus.EXPIRED_GRACE).buildAndSave()
        generalUser().username("sarah.roberts").legacyStaffId(800002).lastName("Roberts")
          .status(AccountStatus.LOCKED_TIMED).buildAndSave()
      }
    }

    @AfterAll
    internal fun deleteUsers() = dataBuilder.deleteAll()

    @Test
    fun `access unauthorized when no authority`() {
      webTestClient.get().uri("/users/attributes/lastnames")
        .exchange()
        .expectStatus().isUnauthorized
    }

    @Test
    fun `access forbidden when no role`() {
      webTestClient.get().uri("/users/attributes/lastnames")
        .headers(setAuthorisation(roles = listOf()))
        .exchange()
        .expectStatus().isForbidden
    }

    @Test
    fun `access forbidden with wrong role`() {
      webTestClient.get().uri("/users/attributes/lastnames")
        .headers(setAuthorisation(roles = listOf("ROLE_BANANAS")))
        .exchange()
        .expectStatus().isForbidden
    }

    @Test
    fun `get all usernames and capitalised last names`() {
      webTestClient.get().uri("/users/attributes/lastnames")
        .headers(setAuthorisation(roles = listOf("ROLE_VIEW_NOMIS_STAFF_DETAILS")))
        .exchange()
        .expectStatus().isOk
        .expectBody()
        .json(
          """
          [
            {"username": "michael.jones", "lastName": "Jones"},
            {"username": "sarah.roberts", "lastName": "Roberts"}
          ]
          """.trimIndent(),
        )
        .jsonPath("$.length()").isEqualTo(2)
    }
  }
}

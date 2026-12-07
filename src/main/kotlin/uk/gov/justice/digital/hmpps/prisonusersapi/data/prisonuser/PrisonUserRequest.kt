package uk.gov.justice.digital.hmpps.prisonusersapi.data.prisonuser

import com.fasterxml.jackson.annotation.JsonInclude
import io.swagger.v3.oas.annotations.media.Schema
import uk.gov.justice.digital.hmpps.prisonusersapi.data.AccountStatus
import uk.gov.justice.digital.hmpps.prisonusersapi.data.EmailHolder
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UsageType
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserStatus
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Collections.emptyList

/**
 * Common NOMIS user details shared by the sync and migration requests.
 */
interface PrisonUserRequest {
  val firstName: String
  val lastName: String
  val status: UserStatus
  val createdTimestamp: LocalDateTime
  val createdBy: String
  val modifiedTimestamp: LocalDateTime?
  val modifiedBy: String?
  val emails: List<NomisUserEmail>
  val accounts: List<NomisUserAccount>
}

@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "User email from NOMIS", type = "object")
data class NomisUserEmail(

  @Schema(
    required = true,
    description = "The email address for the user",
    type = "string",
    example = "test@email.com",
  )
  override val email: String,

  @Schema(
    required = true,
    description = "Record creation timestamp",
    type = "string",
    format = "date-time",
    example = "2022-01-01T12:00:00",
  )
  val createdTimestamp: LocalDateTime,

  @Schema(
    required = true,
    description = "Username of the record creator",
    type = "string",
    example = "TEST_USER",
  )
  val createdBy: String,

  @Schema(
    description = "Record modification timestamp",
    type = "string",
    format = "date-time",
    example = "2022-01-01T12:00:00",
  )
  val modifiedTimestamp: LocalDateTime? = null,

  @Schema(description = "Username of the record modifier", type = "string", example = "TEST_USER")
  val modifiedBy: String? = null,
) : EmailHolder

@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "User account details from NOMIS", type = "object")
data class NomisUserAccount(
  @Schema(
    required = true,
    description = "Username for the user account",
    type = "string",
    example = "TEST_USER",
  )
  val username: String,

  @Schema(
    required = true,
    description = "The user account type e.g. ADMIN/GENERAL",
    type = "string",
    allowableValues = ["ADMIN", "GENERAL"],
  )
  val accountType: UsageType,

  @Schema(
    required = true,
    description = "The user account status indicating if it is open, locked or expired",
    type = "string",
    allowableValues = ["OPEN", "EXPIRED", "EXPIRED_GRACE", "LOCKED_TIMED", "LOCKED", "EXPIRED_LOCKED_TIMED", "EXPIRED_GRACE_LOCKED_TIMED", "EXPIRED_LOCKED", "EXPIRED_GRACE_LOCKED"],
  )
  val accountStatus: AccountStatus,

  @Schema(required = false, description = "The caseloads assigned to the user account")
  val caseloads: List<NomisUserCaseload>,

  @Schema(required = false, description = "The roles assigned to the user account")
  val roles: List<NomisUserRole>,

  @Schema(
    description = "The timestamp of the last login for the account",
    type = "string",
    format = "date-time",
    example = "2022-01-01T12:00:00",
  )
  val lastLoggedIn: LocalDateTime? = null,

  @Schema(
    description = "Identifier for the active caseload for the account",
    type = "string",
    example = "MRI",
  )
  val activeCaseloadId: String? = null,

  @Schema(description = "The list of administration caseloads assigned to this user account")
  val administrationCaseloads: List<NomisUserCaseloadAdministrator> = emptyList(),

  @Schema(description = "The list of member caseloads assigned to this user account")
  val memberCaseloads: List<NomisUserCaseloadMember> = emptyList(),

  @Schema(
    required = true,
    description = "Record creation timestamp",
    type = "string",
    format = "date-time",
    example = "2022-01-01T12:00:00",
  )
  val createdTimestamp: LocalDateTime,

  @Schema(
    required = true,
    description = "Username of the record creator",
    type = "string",
    example = "TEST_USER",
  )
  val createdBy: String,

  @Schema(
    description = "Record modification timestamp",
    type = "string",
    format = "date-time",
    example = "2022-01-01T12:00:00",
  )
  val modifiedTimestamp: LocalDateTime? = null,

  @Schema(description = "Username of the record modifier", type = "string", example = "TEST_USER")
  val modifiedBy: String? = null,
)

@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "Role assigned to a user account", type = "object")
data class NomisUserRole(
  @Schema(
    required = true,
    description = "The role code the user account will be assigned",
    type = "string",
    example = "TEST_ROLE",
  )
  val roleCode: String,

  @Schema(
    required = true,
    description = "Record creation timestamp",
    type = "string",
    format = "date-time",
    example = "2022-01-01T12:00:00",
  )
  val createdTimestamp: LocalDateTime,

  @Schema(
    required = true,
    description = "Username of the record creator",
    type = "string",
    example = "TEST_USER",
  )
  val createdBy: String,
)

@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "Caseload assigned to a user account", type = "object")
data class NomisUserCaseload(
  @Schema(
    required = true,
    description = "Identifier for the caseload the user account can access",
    type = "string",
    example = "MRI",
  )
  val caseloadId: String,

  @Schema(
    required = true,
    description = "Record creation timestamp",
    type = "string",
    format = "date-time",
    example = "2022-01-01T12:00:00",
  )
  val createdTimestamp: LocalDateTime,

  @Schema(
    required = true,
    description = "Username of the record creator",
    type = "string",
    example = "TEST_USER",
  )
  val createdBy: String,
)

@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "Caseload administered by a user account", type = "object")
data class NomisUserCaseloadAdministrator(

  @Schema(
    required = true,
    description = "Identifier for the caseload the user account can access",
    type = "string",
    example = "MRI",
  )
  val caseloadId: String,

  @Schema(
    required = true,
    description = "Indicates that the user is active",
    example = "true",
  )
  val active: Boolean,

  @Schema(
    required = false,
    description = "Record expiry date",
    type = "string",
    format = "date",
    example = "2022-01-01",
  )
  val expiryDate: LocalDate? = null,

  @Schema(
    required = true,
    description = "Record creation timestamp",
    type = "string",
    format = "date-time",
    example = "2022-01-01T12:00:00",
  )
  val createdTimestamp: LocalDateTime,

  @Schema(
    required = true,
    description = "Username of the record creator",
    type = "string",
    example = "TEST_USER",
  )
  val createdBy: String,

  @Schema(
    description = "Record modification timestamp",
    type = "string",
    format = "date-time",
    example = "2022-01-01T12:00:00",
  )
  val modifiedTimestamp: LocalDateTime? = null,

  @Schema(
    description = "Username of the record modifier",
    type = "string",
    example = "TEST_USER",
  )
  val modifiedBy: String? = null,
)

@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "Caseload that a user account is a member of", type = "object")
data class NomisUserCaseloadMember(

  @Schema(
    required = true,
    description = "Identifier for the caseload the user account can access",
    type = "string",
    example = "MRI",
  )
  val caseloadId: String,

  @Schema(
    required = true,
    description = "Indicates that the user is active",
    example = "true",
  )
  val active: Boolean,

  @Schema(
    required = true,
    description = "Record start date",
    type = "string",
    format = "date",
    example = "2022-01-01",
  )
  val startDate: LocalDate,

  @Schema(
    required = false,
    description = "Record expiry date",
    type = "string",
    format = "date",
    example = "2022-01-01",
  )
  val expiryDate: LocalDate? = null,

  @Schema(
    required = true,
    description = "Record creation timestamp",
    type = "string",
    format = "date-time",
    example = "2022-01-01T12:00:00",
  )
  val createdTimestamp: LocalDateTime,

  @Schema(
    required = true,
    description = "Username of the record creator",
    type = "string",
    example = "TEST_USER",
  )
  val createdBy: String,

  @Schema(
    description = "Record modification timestamp",
    type = "string",
    format = "date-time",
    example = "2022-01-01T12:00:00",
  )
  val modifiedTimestamp: LocalDateTime? = null,

  @Schema(
    description = "Username of the record modifier",
    type = "string",
    example = "TEST_USER",
  )
  val modifiedBy: String? = null,
)

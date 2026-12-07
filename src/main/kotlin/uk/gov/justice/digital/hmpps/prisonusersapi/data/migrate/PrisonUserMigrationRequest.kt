package uk.gov.justice.digital.hmpps.prisonusersapi.data.migrate

import com.fasterxml.jackson.annotation.JsonInclude
import io.swagger.v3.oas.annotations.media.Schema
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserStatus
import uk.gov.justice.digital.hmpps.prisonusersapi.data.prisonuser.NomisUserAccount
import uk.gov.justice.digital.hmpps.prisonusersapi.data.prisonuser.NomisUserEmail
import uk.gov.justice.digital.hmpps.prisonusersapi.data.prisonuser.PrisonUserRequest
import java.time.LocalDateTime
import java.util.Collections.emptyList

@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "NOMIS-to-Prison-User migration request", type = "object")
data class PrisonUserMigrationRequest(
  @Schema(
    required = true,
    description = "The legacy NOMIS staff Id",
    example = "123456",
  )
  val legacyStaffId: Long,

  @Schema(
    required = true,
    description = "First name of the user",
    type = "string",
    example = "John",
  )
  override val firstName: String,

  @Schema(
    required = true,
    description = "The last name of the user",
    type = "string",
    example = "Smith",
  )
  override val lastName: String,

  @Schema(
    required = true,
    description = "The status of the user e.g. ACTIVE/INACT",
    type = "string",
    allowableValues = ["ACTIVE", "CAREER", "INACT", "MAT", "PAT", "SAB", "SICK", "SUS"],
  )
  override val status: UserStatus,

  @Schema(
    required = true,
    description = "Record creation timestamp",
    type = "string",
    format = "date-time",
    example = "2022-01-01T12:00:00",
  )
  override val createdTimestamp: LocalDateTime,

  @Schema(
    required = true,
    description = "Username of the record creator",
    type = "string",
    example = "TEST_USER",
  )
  override val createdBy: String,

  @Schema(
    description = "Record modification timestamp",
    type = "string",
    format = "date-time",
    example = "2022-01-01T12:00:00",
  )
  override val modifiedTimestamp: LocalDateTime? = null,

  @Schema(description = "Username of the record modifier", type = "string", example = "TEST_USER")
  override val modifiedBy: String? = null,

  @Schema(description = "The email addresses for the user")
  override val emails: List<NomisUserEmail> = emptyList(),

  @Schema(description = "The list of accounts associated with the user")
  override val accounts: List<NomisUserAccount> = emptyList(),
) : PrisonUserRequest

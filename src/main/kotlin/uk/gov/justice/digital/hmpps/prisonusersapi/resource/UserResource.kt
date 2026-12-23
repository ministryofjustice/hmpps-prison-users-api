package uk.gov.justice.digital.hmpps.prisonusersapi.resource

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import org.slf4j.LoggerFactory
import org.springframework.http.MediaType
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import uk.gov.justice.digital.hmpps.prisonusersapi.config.ErrorResponse
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserAccountDetails
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserAdministeredBy
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserDetails
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserLastName
import uk.gov.justice.digital.hmpps.prisonusersapi.service.UserQueryService

@RestController
@Validated
@RequestMapping("/users", produces = [MediaType.APPLICATION_JSON_VALUE])
class UserResource(
  private val userQueryService: UserQueryService,
) {
  @PreAuthorize("hasAnyRole('ROLE_MAINTAIN_ACCESS_ROLES_ADMIN', 'ROLE_MAINTAIN_ACCESS_ROLES', 'ROLE_MANAGE_NOMIS_USER_ACCOUNT', 'ROLE_VIEW_NOMIS_STAFF_DETAILS')")
  @GetMapping("/basic/{username}")
  @Operation(
    summary = "Get user basic details",
    description = "Information on a specific user. Requires role ROLE_MAINTAIN_ACCESS_ROLES_ADMIN or ROLE_MAINTAIN_ACCESS_ROLES or ROLE_MANAGE_NOMIS_USER_ACCOUNT or ROLE_VIEW_NOMIS_STAFF_DETAILS",
    security = [
      SecurityRequirement(name = "MAINTAIN_ACCESS_ROLES_ADMIN"), SecurityRequirement(name = "MAINTAIN_ACCESS_ROLES"),
      SecurityRequirement(name = "MANAGE_NOMIS_USER_ACCOUNT"), SecurityRequirement(name = "VIEW_NOMIS_STAFF_DETAILS"),
    ],
    responses = [
      ApiResponse(
        responseCode = "200",
        description = "User Information Returned",
      ),
      ApiResponse(
        responseCode = "400",
        description = "Incorrect request to get user information",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "401",
        description = "Unauthorized to access this endpoint",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "403",
        description = "Incorrect permissions to get a user",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "404",
        description = "user not found",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
    ],
  )
  fun getUserBasicDetailsInfo(
    @Schema(description = "Username", example = "testuser1", required = true)
    @PathVariable
    username: String,
  ) = userQueryService.findUserBasicDetails(username)

  @PreAuthorize("hasAnyRole('ROLE_MAINTAIN_ACCESS_ROLES_ADMIN', 'ROLE_MAINTAIN_ACCESS_ROLES', 'ROLE_MANAGE_NOMIS_USER_ACCOUNT', 'ROLE_VIEW_NOMIS_STAFF_DETAILS')")
  @PostMapping("/basic/find-by-usernames")
  @Operation(
    summary = "Get user basic details",
    description = "Information on specific users. Requires role ROLE_MAINTAIN_ACCESS_ROLES_ADMIN or ROLE_MAINTAIN_ACCESS_ROLES or ROLE_MANAGE_NOMIS_USER_ACCOUNT or ROLE_VIEW_NOMIS_STAFF_DETAILS",
    security = [
      SecurityRequirement(name = "MAINTAIN_ACCESS_ROLES_ADMIN"), SecurityRequirement(name = "MAINTAIN_ACCESS_ROLES"),
      SecurityRequirement(name = "MANAGE_NOMIS_USER_ACCOUNT"), SecurityRequirement(name = "VIEW_NOMIS_STAFF_DETAILS"),
    ],
    responses = [
      ApiResponse(
        responseCode = "200",
        description = "User Information Returned",
      ),
      ApiResponse(
        responseCode = "400",
        description = "Incorrect request to get user information",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "401",
        description = "Unauthorized to access this endpoint",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "403",
        description = "Incorrect permissions to get a user",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
    ],
  )
  fun getUserBasicDetailsByUsernames(
    @Schema(description = "Usernames", example = "[\"username1\",\"username2\"]", required = true)
    @RequestBody
    usernames: List<String>,
  ) = userQueryService.findUserBasicDetails(usernames)

  @PreAuthorize("hasAnyRole('ROLE_MAINTAIN_ACCESS_ROLES_ADMIN', 'ROLE_MAINTAIN_ACCESS_ROLES', 'ROLE_VIEW_NOMIS_STAFF_DETAILS')")
  @GetMapping("/staff/{staffId}")
  @Operation(
    summary = "Get staff details by legacy staff ID",
    description = "Returns staff details and any general and admin accounts. Requires role ROLE_MAINTAIN_ACCESS_ROLES_ADMIN, ROLE_MAINTAIN_ACCESS_ROLES or ROLE_VIEW_NOMIS_STAFF_DETAILS",
    security = [
      SecurityRequirement(name = "MAINTAIN_ACCESS_ROLES_ADMIN"),
      SecurityRequirement(name = "MAINTAIN_ACCESS_ROLES"),
      SecurityRequirement(name = "VIEW_NOMIS_STAFF_DETAILS"),
    ],
    responses = [
      ApiResponse(responseCode = "200", description = "Staff information returned"),
      ApiResponse(responseCode = "400", description = "Invalid staff ID", content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))]),
      ApiResponse(responseCode = "401", description = "Unauthorized", content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))]),
      ApiResponse(responseCode = "403", description = "Forbidden", content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))]),
      ApiResponse(responseCode = "404", description = "Staff not found", content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))]),
    ],
  )
  fun getUserDetailsByStaffId(
    @Schema(description = "Legacy staff ID", example = "234232", required = true)
    @PathVariable staffId: Long,
  ): UserDetails = userQueryService.findByStaffId(staffId)

  @PreAuthorize("hasAnyRole('ROLE_MAINTAIN_ACCESS_ROLES_ADMIN', 'ROLE_MAINTAIN_ACCESS_ROLES', 'ROLE_VIEW_NOMIS_STAFF_DETAILS', 'ROLE_STAFF_SEARCH')")
  @GetMapping("/staff/{staffId}/emails")
  @Operation(
    summary = "Get staff emails by legacy staff ID",
    description = "Returns staff emails. Requires role ROLE_MAINTAIN_ACCESS_ROLES_ADMIN, ROLE_MAINTAIN_ACCESS_ROLES, ROLE_VIEW_NOMIS_STAFF_DETAILS or ROLE_STAFF_SEARCH",
    security = [
      SecurityRequirement(name = "MAINTAIN_ACCESS_ROLES_ADMIN"),
      SecurityRequirement(name = "MAINTAIN_ACCESS_ROLES"),
      SecurityRequirement(name = "VIEW_NOMIS_STAFF_DETAILS"),
      SecurityRequirement(name = "STAFF_SEARCH"),
    ],
    responses = [
      ApiResponse(responseCode = "200", description = "Staff emails returned"),
      ApiResponse(responseCode = "400", description = "Invalid staff ID", content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))]),
      ApiResponse(responseCode = "401", description = "Unauthorized", content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))]),
      ApiResponse(responseCode = "403", description = "Forbidden", content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))]),
      ApiResponse(responseCode = "404", description = "Staff not found", content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))]),
    ],
  )
  fun getUserEmailsByStaffId(
    @Schema(description = "Legacy staff ID", example = "234232", required = true)
    @PathVariable staffId: Long,
  ): List<String> = userQueryService.findEmailsByStaffId(staffId)

  @PreAuthorize("hasAnyRole('ROLE_MAINTAIN_ACCESS_ROLES_ADMIN', 'ROLE_MAINTAIN_ACCESS_ROLES', 'ROLE_MANAGE_NOMIS_USER_ACCOUNT', 'ROLE_VIEW_NOMIS_STAFF_DETAILS')")
  @GetMapping("/{username}")
  @Operation(
    summary = "Get specified user details",
    description = "Information on a specific user. Requires role ROLE_MAINTAIN_ACCESS_ROLES_ADMIN or ROLE_MAINTAIN_ACCESS_ROLES or ROLE_MANAGE_NOMIS_USER_ACCOUNT or ROLE_VIEW_NOMIS_STAFF_DETAILS",
    security = [
      SecurityRequirement(name = "MAINTAIN_ACCESS_ROLES_ADMIN"), SecurityRequirement(name = "MAINTAIN_ACCESS_ROLES"),
      SecurityRequirement(name = "MANAGE_NOMIS_USER_ACCOUNT"), SecurityRequirement(name = "VIEW_NOMIS_STAFF_DETAILS"),
    ],
    responses = [
      ApiResponse(
        responseCode = "200",
        description = "User Information Returned",
      ),
      ApiResponse(
        responseCode = "400",
        description = "Incorrect request to get user information",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "401",
        description = "Unauthorized to access this endpoint",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "403",
        description = "Incorrect permissions to get a user",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "404",
        description = "user not found",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
    ],
  )
  fun getUserDetails(
    @Schema(description = "Username", example = "testuser1", required = true)
    @PathVariable
    username: String,
  ): UserAccountDetails {
    log.info("Fetching user details for : {}", username)
    val userDetail = userQueryService.findByUsername(username)
    log.info("Returning user details for : {}", username)
    return userDetail
  }

  @PreAuthorize("hasRole('ROLE_MAINTAIN_ACCESS_ROLES')")
  @GetMapping("/{username}/administered-by/{localAdministratorUsername}")
  @Operation(
    summary = "Check if a local administrator looks after a user",
    description = "Returns true if the user belongs to a local admin authority that the local administrator manages, otherwise false. " +
      "Also returns false if either user doesn't exist. Requires role ROLE_MAINTAIN_ACCESS_ROLES",
    security = [SecurityRequirement(name = "MAINTAIN_ACCESS_ROLES")],
    responses = [
      ApiResponse(
        responseCode = "200",
        description = "Whether the user is administered by the local administrator",
      ),
      ApiResponse(
        responseCode = "401",
        description = "Unauthorized to access this endpoint",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "403",
        description = "Missing the role needed to run this check",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
    ],
  )
  fun isUserAdministeredBy(
    @Schema(description = "Username", example = "testuser1", required = true)
    @PathVariable
    username: String,
    @Schema(description = "Local administrator's username", example = "testlsa1", required = true)
    @PathVariable
    localAdministratorUsername: String,
  ): UserAdministeredBy = userQueryService.isAdministeredBy(username, localAdministratorUsername)

  @PreAuthorize("hasRole('ROLE_VIEW_NOMIS_STAFF_DETAILS')")
  @GetMapping("/attributes/lastnames")
  @Operation(
    summary = "Get the username and last name of every user account",
    description = "Returns one entry per user account, so a user with more than one account appears more than once. Requires role ROLE_VIEW_NOMIS_STAFF_DETAILS",
    security = [SecurityRequirement(name = "VIEW_NOMIS_STAFF_DETAILS")],
    responses = [
      ApiResponse(
        responseCode = "200",
        description = "List of usernames and last names",
        content = [Content(mediaType = "application/json", array = ArraySchema(schema = Schema(implementation = UserLastName::class)))],
      ),
      ApiResponse(
        responseCode = "401",
        description = "Unauthorized to access this endpoint",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "403",
        description = "Incorrect permissions to get user last names",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
    ],
  )
  fun findAllUserLastNames(): List<UserLastName> = userQueryService.findAllUserLastNames()

  companion object {
    private val log = LoggerFactory.getLogger(UserResource::class.java)
  }
}

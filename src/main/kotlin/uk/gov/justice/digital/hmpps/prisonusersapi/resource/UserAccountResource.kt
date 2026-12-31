package uk.gov.justice.digital.hmpps.prisonusersapi.resource

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import uk.gov.justice.digital.hmpps.prisonusersapi.config.ErrorResponse
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserAccountDetails
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserDetails
import uk.gov.justice.digital.hmpps.prisonusersapi.data.account.CreateLinkedLocalAdminUserRequest
import uk.gov.justice.digital.hmpps.prisonusersapi.data.account.CreateLocalAdminUserRequest
import uk.gov.justice.digital.hmpps.prisonusersapi.service.AdditionalInformation
import uk.gov.justice.digital.hmpps.prisonusersapi.service.EventPublishService
import uk.gov.justice.digital.hmpps.prisonusersapi.service.LocalAdminAccountService
import uk.gov.justice.digital.hmpps.prisonusersapi.service.PrisonUserDomainEventType
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserAccountDetails

@RestController
@Validated
@RequestMapping("/users", produces = [MediaType.APPLICATION_JSON_VALUE])
class UserAccountResource(
  private val localAdminAccountService: LocalAdminAccountService,
  private val eventPublishService: EventPublishService,
) {

  @PreAuthorize("hasRole('ROLE_CREATE_USER')")
  @PostMapping("/local-admin-account")
  @ResponseStatus(HttpStatus.CREATED)
  @Operation(
    summary = "Create local admin user account",
    description = "Creates a local admin user account and staff user information. Requires role ROLE_CREATE_USER",
    security = [SecurityRequirement(name = "CREATE_USER")],
    requestBody = io.swagger.v3.oas.annotations.parameters.RequestBody(
      content = [
        Content(
          mediaType = "application/json",
          schema = Schema(implementation = CreateLocalAdminUserRequest::class),
        ),
      ],
    ),
    responses = [
      ApiResponse(
        responseCode = "201",
        description = "Local Admin user information returned",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = UserAccountDetails::class))],
      ),
      ApiResponse(
        responseCode = "400",
        description = "Incorrect request to create user information, or username already in use",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "401",
        description = "Unauthorized to access this endpoint",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "403",
        description = "Incorrect permissions to create a user",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "404",
        description = "Local admin group (caseload) not found",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
    ],
  )
  fun createLocalAdminUser(
    @RequestBody @Valid
    createLocalAdminUserRequest: CreateLocalAdminUserRequest,
  ): UserAccountDetails {
    val userAccount = localAdminAccountService.createLocalAdminUser(createLocalAdminUserRequest)

    eventPublishService.publishEvent(
      eventType = PrisonUserDomainEventType.USER_CREATED,
      additionalInformation = AdditionalInformation(
        userId = userAccount.user.userId!!,
        legacyStaffId = userAccount.user.legacyStaffId,
        username = userAccount.username,
      ),
    )
    return userAccount.toUserAccountDetails()
  }

  @PreAuthorize("hasRole('ROLE_CREATE_USER')")
  @PostMapping("/link-local-admin-account/{linkedUsername}")
  @ResponseStatus(HttpStatus.CREATED)
  @Operation(
    summary = "Link a local admin user account to an existing general account.",
    description = "Creates a local admin account for the user who owns the given general account. The user must not already have an admin account. Requires role ROLE_CREATE_USER",
    security = [SecurityRequirement(name = "CREATE_USER")],
    requestBody = io.swagger.v3.oas.annotations.parameters.RequestBody(
      content = [
        Content(
          mediaType = "application/json",
          schema = Schema(implementation = CreateLinkedLocalAdminUserRequest::class),
        ),
      ],
    ),
    responses = [
      ApiResponse(
        responseCode = "201",
        description = "Local admin account linked; the user's details are returned",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = UserDetails::class))],
      ),
      ApiResponse(
        responseCode = "400",
        description = "Incorrect request, username already in use, linked account is not a general account, or user already has an admin account",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "401",
        description = "Unauthorized to access this endpoint",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "403",
        description = "Incorrect permissions to link a local admin account",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "404",
        description = "Linked user account or local admin group (caseload) not found",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "409",
        description = "Data integrity violation or user lock could not be acquired",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
    ],
  )
  fun linkLocalAdminAccount(
    @Schema(description = "Attach account to an existing general user account", example = "TESTUSER2", required = true)
    @PathVariable
    @Size(max = 30, min = 1, message = "Username must be between 1 and 30")
    linkedUsername: String,
    @RequestBody @Valid
    linkedLocalAdminUserRequest: CreateLinkedLocalAdminUserRequest,
  ): UserDetails {
    val (adminAccount, linkedUserDetails) = localAdminAccountService.linkLocalAdminAccount(linkedUsername, linkedLocalAdminUserRequest)

    eventPublishService.publishEvent(
      eventType = PrisonUserDomainEventType.LINKED_LOCAL_ADMIN_ACCOUNT_CREATED,
      additionalInformation = AdditionalInformation(
        userId = adminAccount.user.userId!!,
        legacyStaffId = adminAccount.user.legacyStaffId,
        username = adminAccount.username,
      ),
    )

    return linkedUserDetails
  }
}

package uk.gov.justice.digital.hmpps.prisonusersapi.resource

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import uk.gov.justice.digital.hmpps.prisonusersapi.config.ErrorResponse
import uk.gov.justice.digital.hmpps.prisonusersapi.data.migrate.PrisonUserMigrationRequest
import uk.gov.justice.digital.hmpps.prisonusersapi.data.migrate.PrisonUserMigrationResponse
import uk.gov.justice.digital.hmpps.prisonusersapi.service.MigrateService

@RestController
@RequestMapping("/migrate")
class MigrateResource(
  private val migrateService: MigrateService,
) {

  @PreAuthorize("hasRole('ROLE_PRISON_USERS_API__MIGRATION__RW')")
  @PostMapping("/user")
  @Operation(
    summary = "Migrate a user from NOMIS to Prison Users API",
    description = "Creates a Prison User from NOMIS data. Rejects the request if a user with the legacy staffId already exists or if any account username is already in use. Requires role ROLE_PRISON_USERS_API__MIGRATION__RW",
    security = [SecurityRequirement(name = "ROLE_PRISON_USERS_API__MIGRATION__RW")],
    requestBody = io.swagger.v3.oas.annotations.parameters.RequestBody(
      content = [
        Content(
          mediaType = "application/json",
          schema = Schema(implementation = PrisonUserMigrationRequest::class),
        ),
      ],
    ),
    responses = [
      ApiResponse(
        responseCode = "201",
        description = "Prison User migration successful.",
      ),
      ApiResponse(
        responseCode = "400",
        description = "Invalid request, user already exists or username already in use",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "401",
        description = "Unauthorized to access this endpoint",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "403",
        description = "Forbidden to access this endpoint",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "404",
        description = "Caseload not found",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "409",
        description = "Data integrity violation, e.g. a concurrent request created the same user",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
    ],
  )
  fun migratePrisonUser(
    @RequestBody request: PrisonUserMigrationRequest,
  ): ResponseEntity<PrisonUserMigrationResponse> = ResponseEntity.status(HttpStatus.CREATED).body(migrateService.migrateUser(request))
}

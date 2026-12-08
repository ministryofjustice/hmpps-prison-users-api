package uk.gov.justice.digital.hmpps.prisonusersapi.resource

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import uk.gov.justice.digital.hmpps.prisonusersapi.config.ErrorResponse
import uk.gov.justice.digital.hmpps.prisonusersapi.data.sync.PrisonUserSyncRequest
import uk.gov.justice.digital.hmpps.prisonusersapi.data.sync.PrisonUserSyncResponse
import uk.gov.justice.digital.hmpps.prisonusersapi.service.SyncService

@RestController
@RequestMapping("/sync")
class SyncResource(
  private val syncService: SyncService,
) {

  @PreAuthorize("hasRole('ROLE_PRISON_USERS_API__SYNC__RW')")
  @PutMapping("/user/{legacyStaffId}")
  @Operation(
    summary = "Sync user updates from NOMIS to Prison Users API",
    description = "Updates an existing Prison User by the legacy staffId. The user must already exist (e.g. via migration); otherwise 404 is returned. Requires role ROLE_PRISON_USERS_API__SYNC__RW",
    security = [SecurityRequirement(name = "ROLE_PRISON_USERS_API__SYNC__RW")],
    requestBody = io.swagger.v3.oas.annotations.parameters.RequestBody(
      content = [
        Content(
          mediaType = "application/json",
          schema = Schema(implementation = PrisonUserSyncRequest::class),
        ),
      ],
    ),
    responses = [
      ApiResponse(
        responseCode = "200",
        description = "Prison User sync successful.",
      ),
      ApiResponse(
        responseCode = "400",
        description = "Invalid request",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "401",
        description = "Unauthorized to access this endpoint",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "404",
        description = "User or caseload not found",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "409",
        description = "Data integrity violation or sync lock could not be acquired within max wait time",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
    ],
  )
  fun putPrisonUserForSync(
    @Schema(description = "The legacy NOMIS staff Id", example = "123456", required = true)
    @PathVariable
    legacyStaffId: Long,
    @RequestBody request: PrisonUserSyncRequest,
  ): ResponseEntity<PrisonUserSyncResponse> {
    val response = syncService.syncUser(legacyStaffId, request)
    return ResponseEntity.ok(response)
  }

  @PreAuthorize("hasRole('ROLE_PRISON_USERS_API__SYNC__RW')")
  @DeleteMapping("/user/{legacyStaffId}")
  @Operation(
    summary = "Delete a Prison User and all linked data",
    description = "Deletes a Prison User by the legacy staffId, including linked accounts, roles, emails, and caseload links. Requires role ROLE_PRISON_USERS_API__SYNC__RW",
    security = [SecurityRequirement(name = "ROLE_PRISON_USERS_API__SYNC__RW")],
    responses = [
      ApiResponse(
        responseCode = "204",
        description = "Prison User delete successful.",
      ),
      ApiResponse(
        responseCode = "401",
        description = "Unauthorized to access this endpoint",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "404",
        description = "User not found",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
      ApiResponse(
        responseCode = "409",
        description = "Sync lock could not be acquired within max wait time",
        content = [Content(mediaType = "application/json", schema = Schema(implementation = ErrorResponse::class))],
      ),
    ],
  )
  fun deletePrisonUserForSync(
    @Schema(description = "The legacy NOMIS staff Id", example = "123456", required = true)
    @PathVariable
    legacyStaffId: Long,
  ): ResponseEntity<Void> {
    syncService.deleteUser(legacyStaffId)
    return ResponseEntity.noContent().build()
  }
}

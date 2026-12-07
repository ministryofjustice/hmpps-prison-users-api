package uk.gov.justice.digital.hmpps.prisonusersapi.service

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uk.gov.justice.digital.hmpps.prisonusersapi.data.migrate.PrisonUserMigrationRequest
import uk.gov.justice.digital.hmpps.prisonusersapi.data.migrate.PrisonUserMigrationResponse
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserAccountRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UsersRepository

@Transactional
@Service
class MigrateService(
  private val usersRepository: UsersRepository,
  private val userAccountRepository: UserAccountRepository,
  private val prisonUserWriteService: PrisonUserWriteService,
) {

  fun migrateUser(request: PrisonUserMigrationRequest): PrisonUserMigrationResponse {
    if (usersRepository.existsUsersByLegacyStaffId(request.legacyStaffId)) {
      throw UserAlreadyExistsException("User with legacy staff id ${request.legacyStaffId} already exists")
    }
    val usernames = request.accounts.map { it.username }
    val duplicateUsernames = usernames.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
    if (duplicateUsernames.isNotEmpty()) {
      throw UsernameAlreadyInUseException("Username(s) ${duplicateUsernames.sorted()} appear more than once in the request")
    }
    if (usernames.isNotEmpty()) {
      val existingUsernames = userAccountRepository.findExistingUsernames(usernames)
      if (existingUsernames.isNotEmpty()) {
        throw UsernameAlreadyInUseException("Username(s) ${existingUsernames.sorted()} already in use")
      }
    }
    val user = prisonUserWriteService.createOrUpdateUser(request.legacyStaffId, request)
    return PrisonUserMigrationResponse(user.userId.toString(), user.legacyStaffId)
  }
}

class UserAlreadyExistsException(message: String?) : RuntimeException(message)

class UsernameAlreadyInUseException(message: String?) : RuntimeException(message)

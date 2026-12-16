package uk.gov.justice.digital.hmpps.prisonusersapi.service

import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserAccount
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserAccountRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UsersRepository

/**
 * Takes the per-user row lock before loading the account. Must run inside the caller's transaction so the lock
 * is held until that transaction commits or rolls back.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class UserAccountLocker(
  private val usersRepository: UsersRepository,
  private val userAccountRepository: UserAccountRepository,
) {

  fun <T> withLockedUserAccount(username: String, action: (UserAccount) -> T): T {
    val legacyStaffId = userAccountRepository.findLegacyStaffIdByUsername(username)
      .orElseThrow(UserNotFoundException("User $username not found"))
    usersRepository.lockByLegacyStaffId(legacyStaffId)
      .orElseThrow(UserNotFoundException("User $username not found"))
    val userAccount = userAccountRepository.findById(username)
      .filter { it.user.legacyStaffId == legacyStaffId }
      .orElseThrow(UserNotFoundException("User $username not found"))
    return action(userAccount)
  }
}

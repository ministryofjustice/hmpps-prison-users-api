package uk.gov.justice.digital.hmpps.prisonusersapi.service

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uk.gov.justice.digital.hmpps.prisonusersapi.data.AccountStatus
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UsageType
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserDetails
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserStatus
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserAccount
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserEmail
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserAccountRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UsersRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserDetails
import uk.gov.justice.hmpps.kotlin.auth.HmppsAuthenticationHolder
import java.time.Clock
import java.time.LocalDateTime

@Service
@Transactional
class UserAccountManagementService(
  private val usersRepository: UsersRepository,
  private val userAccountRepository: UserAccountRepository,
  private val userAccountLocker: UserAccountLocker,
  private val clock: Clock,
  private val hmppsAuthenticationHolder: HmppsAuthenticationHolder,
) {

  fun unlockUser(username: String): UserAccount = userAccountLocker.withLockedUserAccount(username) { userAccount ->
    unlockUserAccount(userAccount)
  }

  fun updateFirstAndLastName(username: String, firstName: String, lastName: String): Pair<UserDetails, UserAccount> = userAccountLocker.withLockedUserAccount(username) { userAccount ->
    Pair(updateUserName(userAccount, firstName, lastName), userAccount)
  }

  fun updateEmail(username: String, email: String): Pair<UserDetails, UserAccount> = userAccountLocker.withLockedUserAccount(username) { userAccount ->
    Pair(updateUserEmail(userAccount, email), userAccount)
  }

  fun recordLogonDate(username: String): UserAccount = userAccountLocker.withLockedUserAccount(username) { userAccount ->
    updateLastLoggedIn(userAccount)
  }

  private fun updateUserEmail(userAccount: UserAccount, email: String): UserDetails {
    userAccount.user.userEmails.clear()
    usersRepository.flush()
    userAccount.user.addUserEmail(
      UserEmail(
        email = email.lowercase(),
        isPrimary = true,
        createdBy = hmppsAuthenticationHolder.principal,
        createdTimestamp = LocalDateTime.now(clock),
        user = userAccount.user,
      ),
    )
    usersRepository.save(userAccount.user)
    return createUserDetails(userAccount)
  }

  private fun updateUserName(
    userAccount: UserAccount,
    firstName: String,
    lastName: String,
  ): UserDetails {
    userAccount.user.firstName = firstName
    userAccount.user.lastName = lastName
    userAccount.user.modifiedBy = hmppsAuthenticationHolder.principal
    userAccount.user.modifiedTimestamp = LocalDateTime.now(clock)
    usersRepository.save(userAccount.user)
    return createUserDetails(userAccount)
  }

  private fun updateLastLoggedIn(userAccount: UserAccount): UserAccount {
    val now = LocalDateTime.now(clock)
    userAccount.lastLoggedIn = now
    userAccount.modifiedBy = hmppsAuthenticationHolder.principal
    userAccount.modifiedTimestamp = now
    return userAccountRepository.save(userAccount)
  }

  private fun unlockUserAccount(userAccount: UserAccount): UserAccount {
    userAccount.user.status = UserStatus.ACTIVE
    userAccount.user.modifiedBy = hmppsAuthenticationHolder.principal
    userAccount.user.modifiedTimestamp = LocalDateTime.now(clock)
    userAccount.accountStatus = AccountStatus.OPEN
    userAccount.modifiedBy = hmppsAuthenticationHolder.principal
    userAccount.modifiedTimestamp = LocalDateTime.now(clock)

    return userAccountRepository.save(userAccount)
  }

  private fun createUserDetails(userAccount: UserAccount): UserDetails {
    val userAccounts = userAccountRepository.findAllByUserUserId(userAccount.user.userId!!)
    val generalAccount = userAccounts.firstOrNull { it.isActive() && it.accountType == UsageType.GENERAL }
    val adminAccount = userAccounts.firstOrNull { it.isActive() && it.accountType == UsageType.ADMIN }
    return userAccount.user.toUserDetails(generalAccount, adminAccount)
  }
}

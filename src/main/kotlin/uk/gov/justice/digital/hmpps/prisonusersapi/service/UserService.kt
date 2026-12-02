package uk.gov.justice.digital.hmpps.prisonusersapi.service

import org.slf4j.LoggerFactory
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uk.gov.justice.digital.hmpps.prisonusersapi.data.AccountStatus
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UsageType
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserAccountBasicDetails
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserAccountCaseloadDetail
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserAccountDetails
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserAdministeredBy
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserDetails
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserStatus
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserAccount
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserEmail
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.CaseloadRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserAccountRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserCaseloadMemberRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UsersRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserAccountBasicDetails
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserAccountCaseloadDetail
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserAccountDetails
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserDetails
import uk.gov.justice.hmpps.kotlin.auth.HmppsAuthenticationHolder
import java.time.Clock
import java.time.LocalDateTime
import java.util.function.Supplier

@Service
@Transactional
class UserService(
  private val usersRepository: UsersRepository,
  private val userAccountRepository: UserAccountRepository,
  private val syncLockTemplate: SyncLockTemplate,
  private val userCaseloadMemberRepository: UserCaseloadMemberRepository,
  private val caseloadRepository: CaseloadRepository,
  private val clock: Clock,
  private val hmppsAuthenticationHolder: HmppsAuthenticationHolder,
) {

  @Transactional(readOnly = true)
  fun getCaseloads(username: String): UserAccountCaseloadDetail = userAccountRepository.findById(username).orElseThrow(UserNotFoundException("User $username not found"))
    .toUserAccountCaseloadDetail(removeDpsCaseload = true)

  @Transactional(readOnly = true)
  fun findUserBasicDetails(username: String) = userAccountRepository.findWithUserAndActiveCaseloadByUsername(username).orElseThrow(UserNotFoundException("User not found: $username not found")).toUserAccountBasicDetails()

  @Transactional(readOnly = true)
  fun findUserBasicDetails(usernames: List<String>): Map<String, UserAccountBasicDetails> {
    if (usernames.isEmpty()) return emptyMap()
    log.info("Fetching user basic details for {} usernames", usernames.size)
    val userDetails = userAccountRepository.findWithUserAndActiveCaseloadByUsernameIn(usernames)
      .map { it.toUserAccountBasicDetails() }
      .associateBy { it.username }
    log.info("Returning {} user basic details for {} usernames", userDetails.size, usernames.size)
    return userDetails
  }

  @Transactional(readOnly = true)
  fun findByUsername(username: String): UserAccountDetails {
    val userAccount = userAccountRepository.findWithUserAndActiveCaseloadAndUserRoleCodesByUsername(username)
      .orElseThrow(UserNotFoundException("User $username not found"))
    return userAccount.toUserAccountDetails()
  }

  fun unlockUser(username: String): UserAccount {
    val legacyStaffId = userAccountRepository.findLegacyStaffIdByUsername(username)
      .orElseThrow(UserNotFoundException("User $username not found"))

    return syncLockTemplate.execute(legacyStaffId) {
      val userAccount = userAccountRepository.findById(username)
        .orElseThrow(UserNotFoundException("User $username not found"))
      unlockUserAccount(userAccount)
    }
  }

  @Transactional(readOnly = true)
  fun isAdministeredBy(username: String, localAdministratorUsername: String) = UserAdministeredBy(
    username = username,
    localAdministratorUsername = localAdministratorUsername,
    administered = userCaseloadMemberRepository.isAdministeredBy(username, localAdministratorUsername),
  )

  fun updateFirstAndLastName(username: String, firstName: String, lastName: String): Pair<UserDetails, UserAccount> {
    val legacyStaffId = userAccountRepository.findLegacyStaffIdByUsername(username)
      .orElseThrow(UserNotFoundException("User $username not found"))
    return syncLockTemplate.execute(legacyStaffId) {
      val userAccount = userAccountRepository.findById(username)
        .filter { it.user.legacyStaffId == legacyStaffId }
        .orElseThrow(UserNotFoundException("User $username not found"))
      Pair(updateUserName(userAccount, firstName, lastName), userAccount)
    }
  }

  fun updateEmail(username: String, email: String): Pair<UserDetails, UserAccount> {
    val legacyStaffId = userAccountRepository.findLegacyStaffIdByUsername(username)
      .orElseThrow(UserNotFoundException("User $username not found"))
    return syncLockTemplate.execute(legacyStaffId) {
      val userAccount = userAccountRepository.findById(username)
        .filter { it.user.legacyStaffId == legacyStaffId }
        .orElseThrow(UserNotFoundException("User $username not found"))
      Pair(updateUserEmail(userAccount, email), userAccount)
    }
  }

  fun recordLogonDate(username: String): UserAccount {
    val legacyStaffId = userAccountRepository.findLegacyStaffIdByUsername(username)
      .orElseThrow(UserNotFoundException("User $username not found"))
    return syncLockTemplate.execute(legacyStaffId) {
      val userAccount = userAccountRepository.findById(username)
        .filter { it.user.legacyStaffId == legacyStaffId }
        .orElseThrow(UserNotFoundException("User $username not found"))
      updateLastLoggedIn(userAccount)
    }
  }

  fun setActiveCaseload(username: String, defaultCaseloadId: String): Pair<UserAccountCaseloadDetail, UserAccount> {
    val legacyStaffId = userAccountRepository.findLegacyStaffIdByUsername(username)
      .orElseThrow(UserNotFoundException("User $username not found"))
    return syncLockTemplate.execute(legacyStaffId) {
      val userAccount = userAccountRepository.findById(username)
        .filter { it.user.legacyStaffId == legacyStaffId }
        .orElseThrow(UserNotFoundException("User $username not found"))
      updateActiveCaseload(userAccount, defaultCaseloadId)
      Pair(userAccount.toUserAccountCaseloadDetail(removeDpsCaseload = true), userAccount)
    }
  }

  fun addCaseloadsToUser(username: String, caseloadIds: List<String>): Pair<UserAccountCaseloadDetail, UserAccount> {
    val legacyStaffId = userAccountRepository.findLegacyStaffIdByUsername(username)
      .orElseThrow(UserNotFoundException("User $username not found"))
    return syncLockTemplate.execute(legacyStaffId) {
      val userAccount = userAccountRepository.findById(username)
        .filter { it.user.legacyStaffId == legacyStaffId }
        .orElseThrow(UserNotFoundException("User $username not found"))

      caseloadIds.forEach { addCaseload(userAccount, it) }
      userAccountRepository.save(userAccount)
      Pair(userAccount.toUserAccountCaseloadDetail(removeDpsCaseload = true), userAccount)
    }
  }

  private fun addCaseload(userAccount: UserAccount, caseloadId: String) {
    val caseload = caseloadRepository.findByIdOrNull(caseloadId)
      ?: throw CaseloadNotFoundException("Caseload $caseloadId not found")

    userAccount.addUserAccessibleCaseload(caseload, hmppsAuthenticationHolder.principal, LocalDateTime.now(clock))
  }

  private fun updateActiveCaseload(userAccount: UserAccount, defaultCaseloadId: String): UserAccount {
    val defaultCaseload = caseloadRepository.findByIdOrNull(defaultCaseloadId)
      ?: throw CaseloadNotFoundException("Caseload $defaultCaseloadId not found")
    if (userAccount.userAccessibleCaseloads.none { it.caseload.id == defaultCaseloadId }) {
      throw ActiveCaseloadNotInUserAccessibleCaseloadsException("Active caseload $defaultCaseloadId not found in user accessible caseloads for user ${userAccount.username}")
    }
    userAccount.activeCaseload = defaultCaseload
    userAccount.modifiedBy = hmppsAuthenticationHolder.principal
    userAccount.modifiedTimestamp = LocalDateTime.now(clock)
    return userAccountRepository.save(userAccount)
  }

  private fun updateUserEmail(userAccount: UserAccount, email: String): UserDetails {
    userAccount.user.userEmails.clear()
    usersRepository.flush()
    userAccount.user.addUserEmail(
      UserEmail(
        email = email,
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

  companion object {
    private val log = LoggerFactory.getLogger(UserService::class.java)
  }
}

class UserAccessibleCaseloadAlreadyExistsException(message: String?) : RuntimeException(message)

class UserNotFoundException(message: String?) :
  RuntimeException(message),
  Supplier<UserNotFoundException> {
  override fun get(): UserNotFoundException = UserNotFoundException(message)
}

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
import uk.gov.justice.digital.hmpps.prisonusersapi.data.account.CreateLocalAdminUserRequest
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.CENTRAL_ADMIN_CASELOAD
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.DPS_CASELOAD
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserAccount
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserEmail
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.CaseloadRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserAccountRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserCaseloadAdministratorRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserCaseloadMemberRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UsersRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toLocalAdminUserAccount
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUser
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserAccountBasicDetails
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserAccountCaseloadDetail
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserAccountDetails
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserCaseloadAdministrator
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
  private val userCaseloadMemberRepository: UserCaseloadMemberRepository,
  private val userCaseloadAdministratorRepository: UserCaseloadAdministratorRepository,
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

  @Transactional(readOnly = true)
  fun isAdministeredBy(username: String, localAdministratorUsername: String) = UserAdministeredBy(
    username = username,
    localAdministratorUsername = localAdministratorUsername,
    administered = userCaseloadMemberRepository.isAdministeredBy(username, localAdministratorUsername),
  )

  fun unlockUser(username: String): UserAccount = withLockedUserAccount(username) { userAccount ->
    unlockUserAccount(userAccount)
  }

  fun updateFirstAndLastName(username: String, firstName: String, lastName: String): Pair<UserDetails, UserAccount> = withLockedUserAccount(username) { userAccount ->
    Pair(updateUserName(userAccount, firstName, lastName), userAccount)
  }

  fun updateEmail(username: String, email: String): Pair<UserDetails, UserAccount> = withLockedUserAccount(username) { userAccount ->
    Pair(updateUserEmail(userAccount, email), userAccount)
  }

  fun recordLogonDate(username: String): UserAccount = withLockedUserAccount(username) { userAccount ->
    updateLastLoggedIn(userAccount)
  }

  fun setActiveCaseload(username: String, defaultCaseloadId: String): Pair<UserAccountCaseloadDetail, UserAccount> = withLockedUserAccount(username) { userAccount ->
    updateActiveCaseload(userAccount, defaultCaseloadId)
    Pair(userAccount.toUserAccountCaseloadDetail(removeDpsCaseload = true), userAccount)
  }

  fun addCaseloadsToUser(username: String, caseloadIds: List<String>): Pair<UserAccountCaseloadDetail, UserAccount> = withLockedUserAccount(username) { userAccount ->
    caseloadIds.forEach { addCaseload(userAccount, it) }
    userAccountRepository.save(userAccount)
    Pair(userAccount.toUserAccountCaseloadDetail(removeDpsCaseload = true), userAccount)
  }

  fun addCaseloadToUser(username: String, caseloadId: String): Pair<UserAccountCaseloadDetail, UserAccount> = withLockedUserAccount(username) { userAccount ->
    addCaseload(userAccount, caseloadId)
    userAccountRepository.save(userAccount)
    Pair(userAccount.toUserAccountCaseloadDetail(removeDpsCaseload = true), userAccount)
  }

  fun removeCaseloadFromUser(username: String, caseloadId: String): Pair<UserAccountCaseloadDetail, UserAccount> = withLockedUserAccount(username) { userAccount ->
    removeCaseload(userAccount, caseloadId)
    userAccountRepository.save(userAccount)
    Pair(userAccount.toUserAccountCaseloadDetail(removeDpsCaseload = true), userAccount)
  }

  fun createLocalAdminUser(createLocalAdminUserRequest: CreateLocalAdminUserRequest): UserAccount {
    checkIfAccountAlreadyExists(createLocalAdminUserRequest.username.uppercase())
    val localAdminGroup = caseloadRepository.findByIdOrNull(createLocalAdminUserRequest.localAdminGroup)
      ?: throw CaseloadNotFoundException("Caseload ${createLocalAdminUserRequest.localAdminGroup} not found")

    val principal = hmppsAuthenticationHolder.principal
    val now = LocalDateTime.now(clock)
    val user = usersRepository.save(
      createLocalAdminUserRequest.toUser(usersRepository.getNextLegacyStaffId(), principal, now),
    )
    val userAccount = userAccountRepository.save(
      withAdminCaseloads(createLocalAdminUserRequest.toLocalAdminUserAccount(user, principal, now), now),
    )
    userCaseloadAdministratorRepository.save(
      userAccount.toUserCaseloadAdministrator(localAdminGroup, principal, now),
    )

    return userAccount
  }

  private fun withAdminCaseloads(userAccount: UserAccount, now: LocalDateTime): UserAccount {
    caseloadRepository.findById(DPS_CASELOAD)
      .ifPresent {
        userAccount.addUserAccessibleCaseload(it, hmppsAuthenticationHolder.principal, now)
      }

    caseloadRepository.findById(CENTRAL_ADMIN_CASELOAD)
      .ifPresent {
        userAccount.activeCaseload = it
        userAccount.addUserAccessibleCaseload(it, hmppsAuthenticationHolder.principal, now)
      }
    return userAccount
  }

  private fun checkIfAccountAlreadyExists(username: String) {
    if (userAccountRepository.existsByUsername(username)) {
      throw UserAlreadyExistsException("User $username already exists")
    }
  }

  private fun <T> withLockedUserAccount(username: String, action: (UserAccount) -> T): T {
    val legacyStaffId = userAccountRepository.findLegacyStaffIdByUsername(username)
      .orElseThrow(UserNotFoundException("User $username not found"))
    usersRepository.lockByLegacyStaffId(legacyStaffId)
      .orElseThrow(UserNotFoundException("User $username not found"))
    val userAccount = userAccountRepository.findById(username)
      .filter { it.user.legacyStaffId == legacyStaffId }
      .orElseThrow(UserNotFoundException("User $username not found"))
    return action(userAccount)
  }

  private fun addCaseload(userAccount: UserAccount, caseloadId: String) {
    val caseload = caseloadRepository.findByIdOrNull(caseloadId)
      ?: throw CaseloadNotFoundException("Caseload $caseloadId not found")

    val now = LocalDateTime.now(clock)
    userAccount.addUserAccessibleCaseload(caseload, hmppsAuthenticationHolder.principal, now)
    userAccount.modifiedBy = hmppsAuthenticationHolder.principal
    userAccount.modifiedTimestamp = now
  }

  private fun removeCaseload(userAccount: UserAccount, caseloadId: String) {
    val caseload = caseloadRepository.findByIdOrNull(caseloadId)
      ?: throw CaseloadNotFoundException("Caseload $caseloadId not found")

    userAccount.removeUserAccessibleCaseload(caseload)
    userAccount.modifiedBy = hmppsAuthenticationHolder.principal
    userAccount.modifiedTimestamp = LocalDateTime.now(clock)
    userCaseloadMemberRepository.deleteAllByUserAccountUsernameAndCaseloadId(userAccount.username, caseloadId)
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

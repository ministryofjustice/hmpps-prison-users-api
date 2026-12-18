package uk.gov.justice.digital.hmpps.prisonusersapi.service

import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uk.gov.justice.digital.hmpps.prisonusersapi.data.prisonuser.NomisUserAccount
import uk.gov.justice.digital.hmpps.prisonusersapi.data.prisonuser.NomisUserEmail
import uk.gov.justice.digital.hmpps.prisonusersapi.data.prisonuser.PrisonUserRequest
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.Caseload
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.User
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserAccessibleCaseload
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserAccessibleCaseloadId
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserAccount
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserEmail
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserRole
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserRoleId
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.CaseloadRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserAccountRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserCaseloadAdministratorRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserCaseloadMemberRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UsersRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserCaseloadAdministrator
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserCaseloadMember
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.withLowerCaseAddresses

/**
 * Updates an existing user and replaces its emails, accounts, roles and caseloads with those in the request.
 * Never creates the user itself; fails with [UserNotFoundException] if it does not exist.
 * Used by sync; callers are responsible for locking.
 */
@Transactional
@Service
class PrisonUserWriteService(
  private val usersRepository: UsersRepository,
  private val userAccountRepository: UserAccountRepository,
  private val caseloadRepository: CaseloadRepository,
  private val userCaseloadAdministratorRepository: UserCaseloadAdministratorRepository,
  private val userCaseloadMemberRepository: UserCaseloadMemberRepository,
  private val primaryEmailDetector: PrimaryEmailDetector,
) {

  fun updateUser(legacyStaffId: Long, request: PrisonUserRequest): User {
    val user = updateUserRecord(legacyStaffId, request)
    syncEmails(user, request)

    val existingAccounts = userAccountRepository.findAllByUserUserId(requireNotNull(user.userId))
    removeAccountsAbsentFromRequest(existingAccounts, request)

    val caseloadsById = findRequestedCaseloads(request)
    val syncedAccountsByUsername = request.accounts.associate { requestAccount ->
      val account = createOrUpdateAccount(user, requestAccount, existingAccounts, caseloadsById)
      syncRoles(account, requestAccount)
      syncAccessibleCaseloads(account, requestAccount, caseloadsById)
      account.username to account
    }

    // Flush all account and role/caseload changes before syncing account-level caseload administrator/member links
    userAccountRepository.flush()
    if (request.accounts.isNotEmpty()) {
      syncCaseloadAdministrators(request, syncedAccountsByUsername, caseloadsById)
      syncCaseloadMembers(request, syncedAccountsByUsername, caseloadsById)
    }

    return user
  }

  private fun updateUserRecord(legacyStaffId: Long, request: PrisonUserRequest): User = usersRepository.findByLegacyStaffId(legacyStaffId)
    .map { mergeRequestIntoUser(it, request) }
    .orElseThrow { UserNotFoundException("User with legacy staff id $legacyStaffId not found") }

  private fun mergeRequestIntoUser(user: User, request: PrisonUserRequest): User = usersRepository.saveAndFlush(
    user.copy(
      firstName = request.firstName,
      lastName = request.lastName,
      status = request.status,
      modifiedTimestamp = request.modifiedTimestamp,
      modifiedBy = request.modifiedBy,
    ),
  )

  /**
   * Deletes emails absent from the request, updates existing emails and creates new emails.
   * Email addresses are always stored in lower case and matched case-insensitively against existing emails.
   */
  private fun syncEmails(user: User, request: PrisonUserRequest) {
    val requestEmails = request.emails.withLowerCaseAddresses()
    val requestEmailsByAddress = requestEmails.associateBy { it.email }
    val primaryEmailAddress = primaryEmailDetector.getPrimaryEmail(requestEmails)
    val existingEmailsByAddress = user.userEmails
      .groupBy { it.email.lowercase() }
      .mapValues { (address, emails) -> emails.firstOrNull { it.email == address } ?: emails.first() }
      .filterKeys { it in requestEmailsByAddress }

    // Delete obsolete emails (including stored duplicates differing only by case) and demote any outgoing primary
    // email first, so the (user_id, email) and one-primary-per-user unique indexes are not violated when flushing.
    val emailsToDelete = user.userEmails.filter { existingEmailsByAddress[it.email.lowercase()] !== it }
    emailsToDelete.forEach { user.userEmails.remove(it) }
    existingEmailsByAddress
      .filter { (address, existing) -> existing.isPrimary && address != primaryEmailAddress }
      .forEach { (address, existing) -> existing.update(address, isPrimary = false, requestEmailsByAddress.getValue(address)) }
    usersRepository.flush()

    requestEmailsByAddress.forEach { (emailAddress, requestEmail) ->
      val existing = existingEmailsByAddress[emailAddress]
      val shouldBePrimary = emailAddress == primaryEmailAddress
      if (existing != null) {
        if (existing.isPrimary != shouldBePrimary || existing.email != emailAddress) {
          existing.update(emailAddress, shouldBePrimary, requestEmail)
        }
      } else {
        user.addUserEmail(
          UserEmail(
            email = emailAddress,
            isPrimary = shouldBePrimary,
            createdBy = requestEmail.createdBy,
            createdTimestamp = requestEmail.createdTimestamp,
            modifiedBy = requestEmail.modifiedBy,
            modifiedTimestamp = requestEmail.modifiedTimestamp,
            user = user,
          ),
        )
      }
    }
    usersRepository.flush()
  }

  private fun UserEmail.update(emailAddress: String, isPrimary: Boolean, requestEmail: NomisUserEmail) {
    this.email = emailAddress
    this.isPrimary = isPrimary
    this.modifiedBy = requestEmail.modifiedBy
    this.modifiedTimestamp = requestEmail.modifiedTimestamp
  }

  private fun removeAccountsAbsentFromRequest(existingAccounts: List<UserAccount>, request: PrisonUserRequest) {
    val requestUsernames = request.accounts.map { it.username }.toSet()
    val accountsToRemove = existingAccounts.filter { it.username !in requestUsernames }
    if (accountsToRemove.isNotEmpty()) {
      userAccountRepository.deleteAll(accountsToRemove)
      userAccountRepository.flush()
    }
  }

  /** Loads all caseloads referenced by accounts in the request, failing if any do not exist. */
  private fun findRequestedCaseloads(request: PrisonUserRequest): Map<String, Caseload> {
    val allRequestedCaseloadIds = request.accounts
      .flatMap { it.caseloads.map { c -> c.caseloadId } }
      .plus(request.accounts.flatMap { it.administrationCaseloads.map { c -> c.caseloadId } })
      .plus(request.accounts.flatMap { it.memberCaseloads.map { c -> c.caseloadId } })
      .toSet()

    if (allRequestedCaseloadIds.isEmpty()) return emptyMap()

    val found = caseloadRepository.findAllById(allRequestedCaseloadIds)
    val missingIds = allRequestedCaseloadIds - found.map { it.id }.toSet()
    if (missingIds.isNotEmpty()) throw CaseloadNotFoundException("Caseload(s) $missingIds not found")
    return found.associateBy { it.id }
  }

  private fun resolveActiveCaseload(requestAccount: NomisUserAccount, caseloadsById: Map<String, Caseload>): Caseload? = requestAccount.activeCaseloadId?.let { activeCaseloadId ->
    if (!caseloadsById.containsKey(activeCaseloadId)) {
      if (caseloadRepository.findByIdOrNull(activeCaseloadId) == null) throw CaseloadNotFoundException("Active caseload $activeCaseloadId not found for user ${requestAccount.username}")
    }

    val accountCaseloads = requestAccount.caseloads.map { caseloadsById[it.caseloadId] }.associateBy { it!!.id }
    accountCaseloads[activeCaseloadId]
      ?: throw ActiveCaseloadNotInUserAccessibleCaseloadsException("Active caseload $activeCaseloadId not found in user accessible caseloads for user ${requestAccount.username}")
  }

  private fun createOrUpdateAccount(
    user: User,
    requestAccount: NomisUserAccount,
    existingAccounts: List<UserAccount>,
    caseloadsById: Map<String, Caseload>,
  ): UserAccount {
    val activeCaseload = resolveActiveCaseload(requestAccount, caseloadsById)
    val existingAccount = existingAccounts.find { it.username == requestAccount.username }

    return userAccountRepository.saveAndFlush(
      existingAccount?.copy(
        accountType = requestAccount.accountType,
        accountStatus = requestAccount.accountStatus,
        activeCaseload = activeCaseload,
        lastLoggedIn = requestAccount.lastLoggedIn,
        modifiedTimestamp = requestAccount.modifiedTimestamp,
        modifiedBy = requestAccount.modifiedBy,
      ) ?: UserAccount(
        username = requestAccount.username,
        user = user,
        accountType = requestAccount.accountType,
        accountStatus = requestAccount.accountStatus,
        activeCaseload = activeCaseload,
        lastLoggedIn = requestAccount.lastLoggedIn,
        createdBy = requestAccount.createdBy,
        createdTimestamp = requestAccount.createdTimestamp,
        modifiedBy = requestAccount.modifiedBy,
        modifiedTimestamp = requestAccount.modifiedTimestamp,
      ),
    )
  }

  /** Deletes roles absent from the request and creates new ones. */
  private fun syncRoles(account: UserAccount, requestAccount: NomisUserAccount) {
    val requestRolesByCode = requestAccount.roles.associateBy { it.roleCode }
    val existingRolesByCode = account.userRoleCodes.associateBy { it.id.roleCode }

    val rolesToDelete = account.userRoleCodes.filter { it.id.roleCode !in requestRolesByCode }
    rolesToDelete.forEach { account.userRoleCodes.remove(it) }

    requestRolesByCode.forEach { (roleCode, requestRole) ->
      if (roleCode !in existingRolesByCode) {
        account.userRoleCodes.add(
          UserRole(
            id = UserRoleId(account.username, requestRole.roleCode),
            userAccount = account,
            createdBy = requestRole.createdBy,
            createdTimestamp = requestRole.createdTimestamp,
          ),
        )
      }
    }
  }

  /** Deletes accessible caseloads absent from the request and creates new ones. */
  private fun syncAccessibleCaseloads(account: UserAccount, requestAccount: NomisUserAccount, caseloadsById: Map<String, Caseload>) {
    val requestCaseloadsByCode = requestAccount.caseloads.associateBy { it.caseloadId }
    val existingCaseloadsByCode = account.userAccessibleCaseloads.associateBy { it.id.caseloadId }

    val caseloadsToDelete = account.userAccessibleCaseloads.filter { it.id.caseloadId !in requestCaseloadsByCode }
    caseloadsToDelete.forEach { account.userAccessibleCaseloads.remove(it) }

    requestCaseloadsByCode.forEach { (caseloadId, requestCaseload) ->
      if (caseloadId !in existingCaseloadsByCode) {
        val caseload = requireNotNull(caseloadsById[requestCaseload.caseloadId])
        account.userAccessibleCaseloads.add(
          UserAccessibleCaseload(
            id = UserAccessibleCaseloadId(account.username, caseload.id),
            caseload = caseload,
            userAccount = account,
            createdBy = requestCaseload.createdBy,
            createdTimestamp = requestCaseload.createdTimestamp,
          ),
        )
      }
    }
  }

  /** Deletes caseload administrators absent from the request, updates existing ones and creates new ones. */
  private fun syncCaseloadAdministrators(
    request: PrisonUserRequest,
    accountsByUsername: Map<String, UserAccount>,
    caseloadsById: Map<String, Caseload>,
  ) {
    val requestAdministrators = request.accounts.flatMap { account ->
      account.administrationCaseloads.map { adminCaseload -> account.username to adminCaseload }
    }
    val existingAdministrators = userCaseloadAdministratorRepository.findAllByIdUsernameIn(accountsByUsername.keys)
    val requestAdministratorsByKey = requestAdministrators.associateBy { (username, caseload) -> username to caseload.caseloadId }
    val existingAdministratorsByKey = existingAdministrators.associateBy { it.id.username to it.id.caseloadId }

    val administratorsToDelete = existingAdministrators.filter { (it.id.username to it.id.caseloadId) !in requestAdministratorsByKey }
    if (administratorsToDelete.isNotEmpty()) {
      userCaseloadAdministratorRepository.deleteAll(administratorsToDelete)
      userCaseloadAdministratorRepository.flush()
    }

    userCaseloadAdministratorRepository.saveAll(
      requestAdministrators.map { (username, requestAdministrator) ->
        existingAdministratorsByKey[username to requestAdministrator.caseloadId]
          ?.copy(
            active = requestAdministrator.active,
            expiryDate = requestAdministrator.expiryDate,
            modifiedBy = requestAdministrator.modifiedBy,
            modifiedTimestamp = requestAdministrator.modifiedTimestamp,
          )
          ?: requestAdministrator.toUserCaseloadAdministrator(
            userAccount = requireNotNull(accountsByUsername[username]),
            caseload = requireNotNull(caseloadsById[requestAdministrator.caseloadId]),
          )
      },
    )
    userCaseloadAdministratorRepository.flush()
  }

  /** Deletes caseload members absent from the request, updates existing ones and creates new ones. */
  private fun syncCaseloadMembers(
    request: PrisonUserRequest,
    accountsByUsername: Map<String, UserAccount>,
    caseloadsById: Map<String, Caseload>,
  ) {
    val requestMembers = request.accounts.flatMap { account ->
      account.memberCaseloads.map { memberCaseload -> account.username to memberCaseload }
    }
    val existingMembers = userCaseloadMemberRepository.findAllByIdUsernameIn(accountsByUsername.keys)
    val requestMembersByKey = requestMembers.associateBy { (username, caseload) -> username to caseload.caseloadId }
    val existingMembersByKey = existingMembers.associateBy { it.id.username to it.id.caseloadId }

    val membersToDelete = existingMembers.filter { (it.id.username to it.id.caseloadId) !in requestMembersByKey }
    if (membersToDelete.isNotEmpty()) {
      userCaseloadMemberRepository.deleteAll(membersToDelete)
      userCaseloadMemberRepository.flush()
    }

    userCaseloadMemberRepository.saveAll(
      requestMembers.map { (username, requestMember) ->
        existingMembersByKey[username to requestMember.caseloadId]
          ?.copy(
            startDate = requestMember.startDate,
            expiryDate = requestMember.expiryDate,
            active = requestMember.active,
            modifiedBy = requestMember.modifiedBy,
            modifiedTimestamp = requestMember.modifiedTimestamp,
          )
          ?: requestMember.toUserCaseloadMember(
            userAccount = requireNotNull(accountsByUsername[username]),
            caseload = requireNotNull(caseloadsById[requestMember.caseloadId]),
          )
      },
    )
    userCaseloadMemberRepository.flush()
  }
}

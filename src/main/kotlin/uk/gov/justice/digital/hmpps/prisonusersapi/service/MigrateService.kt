package uk.gov.justice.digital.hmpps.prisonusersapi.service

import jakarta.persistence.EntityManager
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uk.gov.justice.digital.hmpps.prisonusersapi.data.migrate.PrisonUserMigrationRequest
import uk.gov.justice.digital.hmpps.prisonusersapi.data.migrate.PrisonUserMigrationResponse
import uk.gov.justice.digital.hmpps.prisonusersapi.data.prisonuser.NomisUserAccount
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.Caseload
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.User
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.CaseloadRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserAccountRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UsersRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.addEmailsTo
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUser
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserAccessibleCaseload
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserAccount
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserCaseloadAdministrator
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserCaseloadMember
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserRole

/**
 * Create-only migration of a user and all linked data. Caseloads are reference data and must already exist;
 * every other record is inserted (never updated or deleted).
 */
@Transactional
@Service
class MigrateService(
  private val usersRepository: UsersRepository,
  private val userAccountRepository: UserAccountRepository,
  private val caseloadRepository: CaseloadRepository,
  private val primaryEmailDetector: PrimaryEmailDetector,
  private val entityManager: EntityManager,
) {

  fun migrateUser(request: PrisonUserMigrationRequest): PrisonUserMigrationResponse {
    validateUserAndUsernamesAreNew(request)
    val caseloadsById = findReferencedCaseloads(request.accounts)
    request.accounts.forEach { validateActiveCaseload(it) }

    val user = request.toUser(request.legacyStaffId).also { request.addEmailsTo(it, primaryEmailDetector) }
    entityManager.persist(user)

    request.accounts.forEach { createAccount(user, it, caseloadsById) }
    entityManager.flush()

    return PrisonUserMigrationResponse(user.userId.toString(), user.legacyStaffId)
  }

  private fun validateUserAndUsernamesAreNew(request: PrisonUserMigrationRequest) {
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
  }

  private fun findReferencedCaseloads(accounts: List<NomisUserAccount>): Map<String, Caseload> {
    val caseloadIds = accounts.flatMap { account ->
      account.caseloads.map { it.caseloadId } +
        account.administrationCaseloads.map { it.caseloadId } +
        account.memberCaseloads.map { it.caseloadId } +
        listOfNotNull(account.activeCaseloadId)
    }.toSet()
    if (caseloadIds.isEmpty()) return emptyMap()

    val found = caseloadRepository.findAllById(caseloadIds).associateBy { it.id }
    val missingIds = caseloadIds - found.keys
    if (missingIds.isNotEmpty()) throw CaseloadNotFoundException("Caseload(s) $missingIds not found")
    return found
  }

  private fun validateActiveCaseload(account: NomisUserAccount) {
    val activeCaseloadId = account.activeCaseloadId ?: return
    if (account.caseloads.none { it.caseloadId == activeCaseloadId }) {
      throw ActiveCaseloadNotInUserAccessibleCaseloadsException("Active caseload $activeCaseloadId not found in user accessible caseloads for user ${account.username}")
    }
  }

  private fun createAccount(user: User, request: NomisUserAccount, caseloadsById: Map<String, Caseload>) {
    val account = request.toUserAccount(user, request.activeCaseloadId?.let { caseloadsById.getValue(it) })
    request.roles.distinctBy { it.roleCode }.forEach { account.userRoleCodes.add(it.toUserRole(account)) }
    request.caseloads.distinctBy { it.caseloadId }.forEach {
      account.userAccessibleCaseloads.add(it.toUserAccessibleCaseload(account, caseloadsById.getValue(it.caseloadId)))
    }
    entityManager.persist(account)

    request.administrationCaseloads.distinctBy { it.caseloadId }.forEach {
      entityManager.persist(it.toUserCaseloadAdministrator(account, caseloadsById.getValue(it.caseloadId)))
    }
    request.memberCaseloads.distinctBy { it.caseloadId }.forEach {
      entityManager.persist(it.toUserCaseloadMember(account, caseloadsById.getValue(it.caseloadId)))
    }
  }
}

class UserAlreadyExistsException(message: String?) : RuntimeException(message)

class UsernameAlreadyInUseException(message: String?) : RuntimeException(message)

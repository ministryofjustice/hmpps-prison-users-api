package uk.gov.justice.digital.hmpps.prisonusersapi.service

import jakarta.persistence.EntityManager
import org.hibernate.exception.ConstraintViolationException
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UsageType
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserDetails
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserDetailsCreator
import uk.gov.justice.digital.hmpps.prisonusersapi.data.account.CreateLinkedLocalAdminUserRequest
import uk.gov.justice.digital.hmpps.prisonusersapi.data.account.CreateLocalAdminUserRequest
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.CENTRAL_ADMIN_CASELOAD
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.Caseload
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.DPS_CASELOAD
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserAccount
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.CaseloadRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserAccountRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UsersRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toLocalAdminUserAccount
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUser
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserCaseloadAdministrator
import uk.gov.justice.hmpps.kotlin.auth.HmppsAuthenticationHolder
import java.time.Clock
import java.time.LocalDateTime

@Service
@Transactional
class LocalAdminAccountService(
  private val usersRepository: UsersRepository,
  private val userAccountRepository: UserAccountRepository,
  private val caseloadRepository: CaseloadRepository,
  private val entityManager: EntityManager,
  private val clock: Clock,
  private val hmppsAuthenticationHolder: HmppsAuthenticationHolder,
  private val userAccountLocker: UserAccountLocker,
  private val userDetailsCreator: UserDetailsCreator,
) {

  fun createLocalAdminUser(createLocalAdminUserRequest: CreateLocalAdminUserRequest): UserAccount {
    val username = createLocalAdminUserRequest.username.uppercase()
    checkIfAccountAlreadyExists(username)
    val localAdminGroup = caseloadRepository.findByIdOrNull(createLocalAdminUserRequest.localAdminGroup)
      ?: throw CaseloadNotFoundException("Caseload ${createLocalAdminUserRequest.localAdminGroup} not found")

    val principal = hmppsAuthenticationHolder.principal
    val now = LocalDateTime.now(clock)
    val user = usersRepository.save(
      createLocalAdminUserRequest.toUser(usersRepository.getNextLegacyStaffId(), principal, now),
    )
    val userAccount = withAdminCaseloads(createLocalAdminUserRequest.toLocalAdminUserAccount(user, principal, now), now)
    persistAdminUserAccount(userAccount, localAdminGroup, now)
    return userAccount
  }

  fun linkLocalAdminAccount(linkedUsername: String, linkedUserRequest: CreateLinkedLocalAdminUserRequest): Pair<UserAccount, UserDetails> {
    checkIfAccountAlreadyExists(linkedUserRequest.username.uppercase())

    return userAccountLocker.withLockedUserAccount(linkedUsername.uppercase()) { userAccountToLink ->
      if (userAccountToLink.accountType != UsageType.GENERAL) {
        throw LinkedAccountNotGeneralException("Linked user account ${userAccountToLink.username} is not a general account")
      }
      if (userAccountRepository.existsAdminAccountByUserId(userAccountToLink.user.userId!!)) {
        throw UserAlreadyExistsException("Admin account already exists for this user")
      }
      createLinkedLocalAdminUserAccount(linkedUserRequest, userAccountToLink)
    }
  }

  private fun createLinkedLocalAdminUserAccount(
    linkedUserRequest: CreateLinkedLocalAdminUserRequest,
    userAccountToLink: UserAccount,
  ): Pair<UserAccount, UserDetails> {
    val localAdminGroup = caseloadRepository.findByIdOrNull(linkedUserRequest.localAdminGroup)
      ?: throw CaseloadNotFoundException("Caseload ${linkedUserRequest.localAdminGroup} not found")

    val principal = hmppsAuthenticationHolder.principal
    val now = LocalDateTime.now(clock)
    val user = userAccountToLink.user

    val userAccount = withAdminCaseloads(linkedUserRequest.toLocalAdminUserAccount(user, principal, now), now)
    persistAdminUserAccount(userAccount, localAdminGroup, now)
    return Pair(userAccount, userDetailsCreator.createUserDetails(userAccount))
  }

  private fun persistAdminUserAccount(userAccount: UserAccount, localAdminGroup: Caseload, now: LocalDateTime) {
    entityManager.persist(userAccount)
    entityManager.persist(userAccount.toUserCaseloadAdministrator(localAdminGroup, hmppsAuthenticationHolder.principal, now))
    flushRejectingConcurrentlyCreatedUsername(userAccount.username)
  }

  private fun flushRejectingConcurrentlyCreatedUsername(username: String) {
    try {
      entityManager.flush()
    } catch (e: ConstraintViolationException) {
      if (e.constraintName.equals(USER_ACCOUNT_PRIMARY_KEY, ignoreCase = true)) {
        throw UserAlreadyExistsException("User $username already exists")
      }
      throw e
    }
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

  private companion object {
    const val USER_ACCOUNT_PRIMARY_KEY = "user_account_pkey"
  }
}

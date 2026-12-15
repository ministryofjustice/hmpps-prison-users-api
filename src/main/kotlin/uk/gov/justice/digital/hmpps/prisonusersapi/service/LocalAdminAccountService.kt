package uk.gov.justice.digital.hmpps.prisonusersapi.service

import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uk.gov.justice.digital.hmpps.prisonusersapi.data.account.CreateLocalAdminUserRequest
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.CENTRAL_ADMIN_CASELOAD
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.DPS_CASELOAD
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserAccount
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.CaseloadRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserAccountRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserCaseloadAdministratorRepository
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
  private val userCaseloadAdministratorRepository: UserCaseloadAdministratorRepository,
  private val caseloadRepository: CaseloadRepository,
  private val clock: Clock,
  private val hmppsAuthenticationHolder: HmppsAuthenticationHolder,
) {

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
}

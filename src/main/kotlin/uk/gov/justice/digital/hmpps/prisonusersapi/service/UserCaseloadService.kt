package uk.gov.justice.digital.hmpps.prisonusersapi.service

import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserAccountCaseloadDetail
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserAccount
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.CaseloadRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserAccountRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserCaseloadMemberRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserAccountCaseloadDetail
import uk.gov.justice.hmpps.kotlin.auth.HmppsAuthenticationHolder
import java.time.Clock
import java.time.LocalDateTime

@Service
@Transactional
class UserCaseloadService(
  private val userAccountRepository: UserAccountRepository,
  private val userCaseloadMemberRepository: UserCaseloadMemberRepository,
  private val caseloadRepository: CaseloadRepository,
  private val userAccountLocker: UserAccountLocker,
  private val clock: Clock,
  private val hmppsAuthenticationHolder: HmppsAuthenticationHolder,
) {

  @Transactional(readOnly = true)
  fun getCaseloads(username: String): UserAccountCaseloadDetail = userAccountRepository.findById(username).orElseThrow(UserNotFoundException("User $username not found"))
    .toUserAccountCaseloadDetail(removeDpsCaseload = true)

  fun setActiveCaseload(username: String, defaultCaseloadId: String): Pair<UserAccountCaseloadDetail, UserAccount> = userAccountLocker.withLockedUserAccount(username) { userAccount ->
    updateActiveCaseload(userAccount, defaultCaseloadId)
    Pair(userAccount.toUserAccountCaseloadDetail(removeDpsCaseload = true), userAccount)
  }

  fun addCaseloadsToUser(username: String, caseloadIds: List<String>): Pair<UserAccountCaseloadDetail, UserAccount> = userAccountLocker.withLockedUserAccount(username) { userAccount ->
    caseloadIds.forEach { addCaseload(userAccount, it) }
    userAccountRepository.save(userAccount)
    Pair(userAccount.toUserAccountCaseloadDetail(removeDpsCaseload = true), userAccount)
  }

  fun addCaseloadToUser(username: String, caseloadId: String): Pair<UserAccountCaseloadDetail, UserAccount> = userAccountLocker.withLockedUserAccount(username) { userAccount ->
    addCaseload(userAccount, caseloadId)
    userAccountRepository.save(userAccount)
    Pair(userAccount.toUserAccountCaseloadDetail(removeDpsCaseload = true), userAccount)
  }

  fun removeCaseloadFromUser(username: String, caseloadId: String): Pair<UserAccountCaseloadDetail, UserAccount> = userAccountLocker.withLockedUserAccount(username) { userAccount ->
    removeCaseload(userAccount, caseloadId)
    userAccountRepository.save(userAccount)
    Pair(userAccount.toUserAccountCaseloadDetail(removeDpsCaseload = true), userAccount)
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
}

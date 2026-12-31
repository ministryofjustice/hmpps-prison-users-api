package uk.gov.justice.digital.hmpps.prisonusersapi.service

import org.springframework.stereotype.Component
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UsageType
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserDetails
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserAccount
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserAccountRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserDetails

@Component
class UserDetailsCreator(
  private val userAccountRepository: UserAccountRepository,
) {
  fun createUserDetails(userAccount: UserAccount): UserDetails {
    val userAccounts = userAccountRepository.findAllByUserUserId(userAccount.user.userId!!)
    val generalAccount = userAccounts.firstOrNull { it.isActive() && it.accountType == UsageType.GENERAL }
    val adminAccount = userAccounts.firstOrNull { it.isActive() && it.accountType == UsageType.ADMIN }
    return userAccount.user.toUserDetails(generalAccount, adminAccount)
  }
}

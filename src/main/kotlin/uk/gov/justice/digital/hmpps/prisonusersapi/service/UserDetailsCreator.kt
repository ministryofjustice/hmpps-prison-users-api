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
  fun createUserDetailsWithActiveAccountsOnly(userAccount: UserAccount): UserDetails = createUserDetails(userAccount, true)

  fun createUserDetails(userAccount: UserAccount): UserDetails = createUserDetails(userAccount, false)

  private fun createUserDetails(userAccount: UserAccount, withActiveFilter: Boolean): UserDetails {
    val userAccounts = userAccountRepository.findAllByUserUserId(userAccount.user.userId!!)
    val generalAccount = if (withActiveFilter) userAccounts.firstOrNull { it.isActive() && it.accountType == UsageType.GENERAL } else userAccounts.firstOrNull { it.accountType == UsageType.GENERAL }
    val adminAccount = if (withActiveFilter) userAccounts.firstOrNull { it.isActive() && it.accountType == UsageType.ADMIN } else userAccounts.firstOrNull { it.accountType == UsageType.ADMIN }
    return userAccount.user.toUserDetails(generalAccount, adminAccount)
  }
}

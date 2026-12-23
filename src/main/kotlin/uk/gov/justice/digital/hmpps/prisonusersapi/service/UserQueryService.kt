package uk.gov.justice.digital.hmpps.prisonusersapi.service

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UsageType
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserAccountBasicDetails
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserAccountDetails
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserAdministeredBy
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserDetails
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserLastName
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.User
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserAccountRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserCaseloadMemberRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UsersRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.capitalizeFully
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserAccountBasicDetails
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserAccountDetails
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserDetails

@Service
@Transactional(readOnly = true)
class UserQueryService(
  private val userAccountRepository: UserAccountRepository,
  private val userCaseloadMemberRepository: UserCaseloadMemberRepository,
  private val usersRepository: UsersRepository,
) {

  fun findUserBasicDetails(username: String) = userAccountRepository.findWithUserAndActiveCaseloadByUsername(username).orElseThrow(UserNotFoundException("User not found: $username not found")).toUserAccountBasicDetails()

  fun findUserBasicDetails(usernames: List<String>): Map<String, UserAccountBasicDetails> {
    if (usernames.isEmpty()) return emptyMap()
    log.info("Fetching user basic details for {} usernames", usernames.size)
    val userDetails = userAccountRepository.findWithUserAndActiveCaseloadByUsernameIn(usernames)
      .map { it.toUserAccountBasicDetails() }
      .associateBy { it.username }
    log.info("Returning {} user basic details for {} usernames", userDetails.size, usernames.size)
    return userDetails
  }

  fun findByUsername(username: String): UserAccountDetails {
    val userAccount = userAccountRepository.findWithUserAndActiveCaseloadAndUserRoleCodesByUsername(username)
      .orElseThrow(UserNotFoundException("User $username not found"))
    return userAccount.toUserAccountDetails()
  }

  fun findByStaffId(staffId: Long): UserDetails {
    val user = findStaffUser(staffId)
    val accounts = userAccountRepository.findAllByUserUserId(requireNotNull(user.userId))
    return user.toUserDetails(
      accounts.firstOrNull { it.accountType == UsageType.GENERAL },
      accounts.firstOrNull { it.accountType == UsageType.ADMIN },
    ).copy(firstName = user.firstName.capitalizeFully(), lastName = user.lastName.capitalizeFully())
  }
  fun findEmailsByStaffId(staffId: Long): List<String> {
    val user = findStaffUser(staffId)
    return user.userEmails.map { it.email }
  }

  private fun findStaffUser(staffId: Long): User = usersRepository.findByLegacyStaffId(staffId)
    .orElseThrow(UserNotFoundException("Staff ID $staffId not found"))

  fun isAdministeredBy(username: String, localAdministratorUsername: String) = UserAdministeredBy(
    username = username,
    localAdministratorUsername = localAdministratorUsername,
    administered = userCaseloadMemberRepository.isAdministeredBy(username, localAdministratorUsername),
  )

  fun findAllUserLastNames(): List<UserLastName> = userAccountRepository.findAllUserLastNames().map { it.copy(lastName = it.lastName.capitalizeFully()) }

  private companion object {
    private val log = LoggerFactory.getLogger(UserQueryService::class.java)
  }
}

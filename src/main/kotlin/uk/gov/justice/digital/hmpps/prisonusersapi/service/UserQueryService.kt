package uk.gov.justice.digital.hmpps.prisonusersapi.service

import org.apache.commons.text.WordUtils
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserAccountBasicDetails
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserAccountDetails
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserAdministeredBy
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserLastName
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserAccountRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserCaseloadMemberRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserLastNameRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserAccountBasicDetails
import uk.gov.justice.digital.hmpps.prisonusersapi.service.converters.toUserAccountDetails

@Service
@Transactional(readOnly = true)
class UserQueryService(
  private val userAccountRepository: UserAccountRepository,
  private val userCaseloadMemberRepository: UserCaseloadMemberRepository,
  private val userLastNameRepository: UserLastNameRepository,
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

  fun isAdministeredBy(username: String, localAdministratorUsername: String) = UserAdministeredBy(
    username = username,
    localAdministratorUsername = localAdministratorUsername,
    administered = userCaseloadMemberRepository.isAdministeredBy(username, localAdministratorUsername),
  )

  fun getLastNameAllUsers(): List<UserLastName> = userLastNameRepository.findLastNamesAllUsers().map {
    UserLastName(
      username = it.username,
      lastName = it.lastName.capitalizeFully(),
    )
  }

  private companion object {
    private val log = LoggerFactory.getLogger(UserQueryService::class.java)
  }
}

fun String.capitalizeFully(): String = WordUtils.capitalizeFully(this)

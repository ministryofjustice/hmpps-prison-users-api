package uk.gov.justice.digital.hmpps.prisonusersapi.service

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import uk.gov.justice.digital.hmpps.prisonusersapi.data.AccountStatus
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UsageType
import uk.gov.justice.digital.hmpps.prisonusersapi.integration.helper.defaultGeneralUserAccount
import uk.gov.justice.digital.hmpps.prisonusersapi.integration.helper.defaultUser
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserEmail
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserAccountRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UserCaseloadMemberRepository
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UsersRepository
import java.time.LocalDateTime
import java.util.Optional
import java.util.UUID

class UserQueryServiceTest {
  private val accounts: UserAccountRepository = mock()
  private val users: UsersRepository = mock()
  private val service = UserQueryService(accounts, mock<UserCaseloadMemberRepository>(), users)

  @Test
  fun `finds both account types including inactive accounts`() {
    val userId = UUID.randomUUID()
    val user = defaultUser().copy(userId = userId, firstName = "JANE", lastName = "SMITH")
    val general = defaultGeneralUserAccount().copy(user = user, accountStatus = AccountStatus.LOCKED)
    val admin = general.copy(username = "ADMIN", accountType = UsageType.ADMIN, accountStatus = AccountStatus.OPEN)
    whenever(users.findByLegacyStaffId(123456)).thenReturn(Optional.of(user))
    whenever(accounts.findAllByUserUserId(userId)).thenReturn(listOf(general, admin))

    val result = service.findByStaffId(123456)

    assertThat(result.firstName).isEqualTo("Jane")
    assertThat(result.lastName).isEqualTo("Smith")
    assertThat(result.generalAccount?.active).isFalse()
    assertThat(result.adminAccount?.username).isEqualTo("ADMIN")
    assertThat(result.adminAccount?.active).isTrue()
  }

  @Test
  fun `returns staff without accounts`() {
    val userId = UUID.randomUUID()
    whenever(users.findByLegacyStaffId(123456)).thenReturn(Optional.of(defaultUser().copy(userId = userId)))
    whenever(accounts.findAllByUserUserId(userId)).thenReturn(emptyList())

    val result = service.findByStaffId(123456)

    assertThat(result.generalAccount).isNull()
    assertThat(result.adminAccount).isNull()
    assertThat(result.primaryEmail).isNull()
  }

  @Test
  fun `rejects unknown staff ID`() {
    whenever(users.findByLegacyStaffId(999999)).thenReturn(Optional.empty())

    assertThatThrownBy { service.findByStaffId(999999) }
      .isInstanceOf(UserNotFoundException::class.java)
  }

  @Test
  fun `returns all emails for staff`() {
    val user = defaultUser()
    listOf("primary@justice.gov.uk" to true, "other@example.com" to false).forEach { [address, primary] ->
      user.addUserEmail(UserEmail(email = address, isPrimary = primary, createdBy = "TEST", createdTimestamp = LocalDateTime.now(), user = user))
    }
    whenever(users.findByLegacyStaffId(123456)).thenReturn(Optional.of(user))

    assertThat(service.findEmailsByStaffId(123456)).containsExactly("primary@justice.gov.uk", "other@example.com")
  }

  @Test
  fun `returns empty list when staff has no emails`() {
    whenever(users.findByLegacyStaffId(123456)).thenReturn(Optional.of(defaultUser()))

    assertThat(service.findEmailsByStaffId(123456)).isEmpty()
  }

  @Test
  fun `rejects unknown staff ID when finding emails`() {
    whenever(users.findByLegacyStaffId(999999)).thenReturn(Optional.empty())

    assertThatThrownBy { service.findEmailsByStaffId(999999) }
      .isInstanceOf(UserNotFoundException::class.java)
      .hasMessage("Staff ID 999999 not found")
  }
}

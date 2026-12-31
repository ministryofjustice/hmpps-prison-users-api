package uk.gov.justice.digital.hmpps.prisonusersapi.service.converters

import uk.gov.justice.digital.hmpps.prisonusersapi.data.AccountStatus
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UsageType
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserStatus
import uk.gov.justice.digital.hmpps.prisonusersapi.data.account.CreateLinkedLocalAdminUserRequest
import uk.gov.justice.digital.hmpps.prisonusersapi.data.account.CreateLocalAdminUserRequest
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.User
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserAccount
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserEmail
import java.time.LocalDateTime

fun CreateLocalAdminUserRequest.toUser(legacyStaffId: Long, createdBy: String, createdTimestamp: LocalDateTime): User = User(
  firstName = firstName,
  lastName = lastName,
  status = UserStatus.ACTIVE,
  legacyStaffId = legacyStaffId,
  createdBy = createdBy,
  createdTimestamp = createdTimestamp,
).also {
  it.addUserEmail(
    UserEmail(
      email = email,
      isPrimary = true,
      createdBy = createdBy,
      createdTimestamp = createdTimestamp,
      user = it,
    ),
  )
}

fun CreateLocalAdminUserRequest.toLocalAdminUserAccount(user: User, createdBy: String, createdTimestamp: LocalDateTime): UserAccount = UserAccount(
  username = username.uppercase(),
  user = user,
  accountType = UsageType.ADMIN,
  accountStatus = AccountStatus.OPEN,
  createdBy = createdBy,
  createdTimestamp = createdTimestamp,
)

fun CreateLinkedLocalAdminUserRequest.toLocalAdminUserAccount(user: User, createdBy: String, createdTimestamp: LocalDateTime): UserAccount = UserAccount(
  username = username.uppercase(),
  user = user,
  accountType = UsageType.ADMIN,
  accountStatus = AccountStatus.OPEN,
  createdBy = createdBy,
  createdTimestamp = createdTimestamp,
)

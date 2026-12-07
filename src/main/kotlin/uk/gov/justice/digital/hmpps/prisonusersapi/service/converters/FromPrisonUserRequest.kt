package uk.gov.justice.digital.hmpps.prisonusersapi.service.converters

import uk.gov.justice.digital.hmpps.prisonusersapi.data.prisonuser.NomisUserAccount
import uk.gov.justice.digital.hmpps.prisonusersapi.data.prisonuser.NomisUserCaseload
import uk.gov.justice.digital.hmpps.prisonusersapi.data.prisonuser.NomisUserCaseloadAdministrator
import uk.gov.justice.digital.hmpps.prisonusersapi.data.prisonuser.NomisUserCaseloadMember
import uk.gov.justice.digital.hmpps.prisonusersapi.data.prisonuser.NomisUserEmail
import uk.gov.justice.digital.hmpps.prisonusersapi.data.prisonuser.NomisUserRole
import uk.gov.justice.digital.hmpps.prisonusersapi.data.prisonuser.PrisonUserRequest
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.Caseload
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.User
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserAccessibleCaseload
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserAccessibleCaseloadId
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserAccount
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserCaseloadAdministrator
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserCaseloadAdministratorId
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserCaseloadMember
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserCaseloadMemberId
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserEmail
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserRole
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserRoleId
import uk.gov.justice.digital.hmpps.prisonusersapi.service.PrimaryEmailDetector

fun PrisonUserRequest.toUser(legacyStaffId: Long): User = User(
  firstName = firstName,
  lastName = lastName,
  status = status,
  legacyStaffId = legacyStaffId,
  createdTimestamp = createdTimestamp,
  createdBy = createdBy,
  modifiedTimestamp = modifiedTimestamp,
  modifiedBy = modifiedBy,
  userEmails = mutableListOf(),
)

fun PrisonUserRequest.addEmailsTo(user: User, primaryEmailDetector: PrimaryEmailDetector): User {
  val emails: List<NomisUserEmail> = this.emails.distinctBy { it.email }
  val primaryEmail: String? = primaryEmailDetector.getPrimaryEmail(emails)
  emails.forEach {
    user.addUserEmail(
      UserEmail(
        email = it.email,
        isPrimary = it.email == primaryEmail,
        createdBy = it.createdBy,
        createdTimestamp = it.createdTimestamp,
        modifiedBy = it.modifiedBy,
        modifiedTimestamp = it.modifiedTimestamp,
        user = user,
      ),
    )
  }

  return user
}

fun NomisUserAccount.toUserAccount(user: User, activeCaseload: Caseload?): UserAccount = UserAccount(
  username = username,
  user = user,
  accountType = accountType,
  accountStatus = accountStatus,
  activeCaseload = activeCaseload,
  lastLoggedIn = lastLoggedIn,
  createdBy = createdBy,
  createdTimestamp = createdTimestamp,
  modifiedBy = modifiedBy,
  modifiedTimestamp = modifiedTimestamp,
)

fun NomisUserRole.toUserRole(userAccount: UserAccount): UserRole = UserRole(
  id = UserRoleId(userAccount.username, roleCode),
  userAccount = userAccount,
  createdBy = createdBy,
  createdTimestamp = createdTimestamp,
)

fun NomisUserCaseload.toUserAccessibleCaseload(userAccount: UserAccount, caseload: Caseload): UserAccessibleCaseload = UserAccessibleCaseload(
  id = UserAccessibleCaseloadId(userAccount.username, caseload.id),
  caseload = caseload,
  userAccount = userAccount,
  createdBy = createdBy,
  createdTimestamp = createdTimestamp,
)

fun NomisUserCaseloadAdministrator.toUserCaseloadAdministrator(userAccount: UserAccount, caseload: Caseload): UserCaseloadAdministrator = UserCaseloadAdministrator(
  id = UserCaseloadAdministratorId(username = userAccount.username, caseloadId = caseloadId),
  caseload = caseload,
  userAccount = userAccount,
  active = active,
  expiryDate = expiryDate,
  createdBy = createdBy,
  createdTimestamp = createdTimestamp,
  modifiedBy = modifiedBy,
  modifiedTimestamp = modifiedTimestamp,
)

fun NomisUserCaseloadMember.toUserCaseloadMember(userAccount: UserAccount, caseload: Caseload): UserCaseloadMember = UserCaseloadMember(
  id = UserCaseloadMemberId(username = userAccount.username, caseloadId = caseloadId),
  caseload = caseload,
  userAccount = userAccount,
  startDate = startDate,
  expiryDate = expiryDate,
  active = active,
  createdBy = createdBy,
  createdTimestamp = createdTimestamp,
  modifiedBy = modifiedBy,
  modifiedTimestamp = modifiedTimestamp,
)

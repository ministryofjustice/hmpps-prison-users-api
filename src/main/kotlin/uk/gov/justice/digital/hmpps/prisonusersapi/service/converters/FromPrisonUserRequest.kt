package uk.gov.justice.digital.hmpps.prisonusersapi.service.converters

import uk.gov.justice.digital.hmpps.prisonusersapi.data.prisonuser.NomisUserEmail
import uk.gov.justice.digital.hmpps.prisonusersapi.data.prisonuser.PrisonUserRequest
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.User
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.UserEmail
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

/** Lower-cases every email address and removes case-insensitive duplicates, keeping the first occurrence. */
fun List<NomisUserEmail>.withLowerCaseAddresses(): List<NomisUserEmail> = map { it.copy(email = it.email.lowercase()) }.distinctBy { it.email }

fun PrisonUserRequest.addEmailsTo(user: User, primaryEmailDetector: PrimaryEmailDetector): User {
  val emails: List<NomisUserEmail> = this.emails.withLowerCaseAddresses()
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

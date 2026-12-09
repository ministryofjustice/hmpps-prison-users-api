package uk.gov.justice.digital.hmpps.prisonusersapi.jpa

import jakarta.persistence.CascadeType
import jakarta.persistence.Column
import jakarta.persistence.Convert
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.NamedAttributeNode
import jakarta.persistence.NamedEntityGraph
import jakarta.persistence.NamedSubgraph
import jakarta.persistence.OneToMany
import jakarta.persistence.OneToOne
import jakarta.persistence.Table
import org.hibernate.Hibernate
import org.hibernate.envers.Audited
import org.hibernate.envers.NotAudited
import org.hibernate.envers.RelationTargetAuditMode
import uk.gov.justice.digital.hmpps.prisonusersapi.data.AccountStatus
import uk.gov.justice.digital.hmpps.prisonusersapi.data.UsageType
import uk.gov.justice.digital.hmpps.prisonusersapi.service.ActiveCaseloadNotInUserAccessibleCaseloadsException
import uk.gov.justice.digital.hmpps.prisonusersapi.service.UserAccessibleCaseloadAlreadyExistsException
import java.time.LocalDateTime

@Entity
@Table(name = "user_account")
@NamedEntityGraph(
  name = "UserAccount.withCaseloads",
  attributeNodes = [
    NamedAttributeNode("username"),
    NamedAttributeNode("accountType"),
    NamedAttributeNode("accountStatus"),
    NamedAttributeNode("activeCaseload"),
    NamedAttributeNode(value = "userAccessibleCaseloads", subgraph = "UserAccount.accessibleCaseloads"),
  ],
  subgraphs = [
    NamedSubgraph(
      name = "UserAccount.accessibleCaseloads",
      attributeNodes = [
        NamedAttributeNode(value = "caseload"),
      ],
    ),
  ],
)
@NamedEntityGraph(
  name = "UserAccount.withUserAndActiveCaseload",
  attributeNodes = [
    NamedAttributeNode("username"),
    NamedAttributeNode("accountStatus"),
    NamedAttributeNode("activeCaseload"),
    NamedAttributeNode("user", subgraph = "UserAccount.user"),
  ],
  subgraphs = [
    NamedSubgraph(
      name = "UserAccount.user",
      attributeNodes = [
        NamedAttributeNode("legacyStaffId"),
        NamedAttributeNode("firstName"),
        NamedAttributeNode("lastName"),
        NamedAttributeNode(value = "userEmails"),
      ],
    ),
  ],
)
@NamedEntityGraph(
  name = "UserAccount.withUserActiveCaseloadUserRoleCodes",
  attributeNodes = [
    NamedAttributeNode("username"),
    NamedAttributeNode("accountStatus"),
    NamedAttributeNode("activeCaseload"),
    NamedAttributeNode("user"),
    NamedAttributeNode("userRoleCodes"),
  ],
)
@Audited
data class UserAccount(

  @Id
  @Column(name = "username", nullable = false)
  val username: String,

  @OneToOne
  @JoinColumn(name = "user_id")
  @NotAudited
  val user: User,

  @Enumerated(EnumType.STRING)
  val accountType: UsageType,

  @Convert(converter = AccountStatusConverter::class)
  var accountStatus: AccountStatus,

  @OneToOne(optional = true)
  @JoinColumn(name = "active_caseload_id")
  @Audited(targetAuditMode = RelationTargetAuditMode.NOT_AUDITED)
  var activeCaseload: Caseload? = null,

  @OneToMany(mappedBy = "userAccount", cascade = [CascadeType.ALL], orphanRemoval = true)
  @NotAudited
  val userAccessibleCaseloads: MutableList<UserAccessibleCaseload> = mutableListOf(),

  @OneToMany(mappedBy = "userAccount", cascade = [CascadeType.ALL], orphanRemoval = true)
  @NotAudited
  val userRoleCodes: MutableList<UserRole> = mutableListOf(),

  val createdTimestamp: LocalDateTime,
  val createdBy: String,

  var lastLoggedIn: LocalDateTime? = null,

  var modifiedTimestamp: LocalDateTime? = null,
  var modifiedBy: String? = null,
) {

  fun isLocked(): Boolean = accountStatus.isLocked
  fun isAccountNonLocked(): Boolean = !isLocked()
  fun isEnabled(): Boolean = isAccountNonLocked()
  fun isAdmin(): Boolean = accountType == UsageType.ADMIN

  fun isCredentialsNonExpired(): Boolean = accountStatus !in setOf(
    AccountStatus.EXPIRED,
    AccountStatus.EXPIRED_LOCKED,
    AccountStatus.EXPIRED_LOCKED_TIMED,
  )

  fun isActive(): Boolean = accountStatus in AccountStatus.activeStatuses()

  fun addUserAccessibleCaseload(caseload: Caseload, createdBy: String, createdTimestamp: LocalDateTime) {
    if (userAccessibleCaseloads.any { it.caseload.id == caseload.id }) {
      throw UserAccessibleCaseloadAlreadyExistsException("User $username already has access to caseload ${caseload.id}")
    }

    userAccessibleCaseloads.add(UserAccessibleCaseload(UserAccessibleCaseloadId(username, caseload.id), caseload, this, createdBy, createdTimestamp))
  }

  fun removeUserAccessibleCaseload(caseload: Caseload) {
    val userCaseload = userAccessibleCaseloads.firstOrNull { it.caseload.id == caseload.id }
      ?: throw ActiveCaseloadNotInUserAccessibleCaseloadsException("Caseload cannot be removed as user does not have ${caseload.id} in their accessible caseloads")

    userAccessibleCaseloads.removeIf { it.caseload.id == caseload.id }
  }

  private fun isUserGroupCaseload(caseload: Caseload) = (accountType == UsageType.GENERAL) && !caseload.isDpsCaseload()

  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other == null || Hibernate.getClass(this) != Hibernate.getClass(other)) return false
    other as UserAccount

    return username == other.username
  }

  override fun hashCode(): Int = username.hashCode()
}

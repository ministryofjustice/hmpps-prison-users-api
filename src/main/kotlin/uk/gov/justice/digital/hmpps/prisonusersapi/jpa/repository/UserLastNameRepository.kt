package uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository

import jakarta.persistence.Entity
import jakarta.persistence.Id
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Repository

@Repository
interface UserLastNameRepository : JpaRepository<UserAccountLastName, String> {

  @Query(
    value =
    "SELECT ua.username, u.LAST_NAME as lastName FROM user_account ua " +
      "      INNER JOIN users u ON u.user_id = ua.user_id ",

    nativeQuery = true,
  )
  fun findLastNamesAllUsers(): List<UserAccountLastName>
}

@Entity
data class UserAccountLastName(
  @Id
  val username: String,
  val lastName: String,
)

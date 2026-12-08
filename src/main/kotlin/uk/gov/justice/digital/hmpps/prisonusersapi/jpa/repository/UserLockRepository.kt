package uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository

import jakarta.persistence.EntityManager
import jakarta.persistence.LockModeType
import org.springframework.beans.factory.annotation.Value
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.User
import java.util.Optional

interface UserLockRepository {
  /**
   * Loads the user with `SELECT ... FOR UPDATE`, waiting at most `sync.lock.timeout-ms` for a concurrent holder
   * to commit or roll back. A timeout surfaces as a `PessimisticLockingFailureException`.
   */
  fun lockByLegacyStaffId(legacyStaffId: Long): Optional<User>
}

class UserLockRepositoryImpl(
  private val entityManager: EntityManager,
  @Value($$"${sync.lock.timeout-ms:5000}") private val lockTimeoutMs: Int,
) : UserLockRepository {
  init {
    require(lockTimeoutMs > 0) { "sync.lock.timeout-ms must be positive" }
  }

  override fun lockByLegacyStaffId(legacyStaffId: Long): Optional<User> = Optional.ofNullable(
    entityManager.createQuery("SELECT u FROM User u WHERE u.legacyStaffId = :legacyStaffId", User::class.java)
      .setParameter("legacyStaffId", legacyStaffId)
      .setLockMode(LockModeType.PESSIMISTIC_WRITE)
      // Hibernate applies this as `SET LOCAL lock_timeout` on PostgreSQL.
      .setHint("jakarta.persistence.lock.timeout", lockTimeoutMs)
      .resultList
      .firstOrNull(),
  )
}

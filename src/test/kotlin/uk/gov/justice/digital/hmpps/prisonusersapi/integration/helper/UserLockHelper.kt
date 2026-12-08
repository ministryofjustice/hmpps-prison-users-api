package uk.gov.justice.digital.hmpps.prisonusersapi.integration.helper

import org.assertj.core.api.Assertions.assertThat
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UsersRepository
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS

@Component
class UserLockHelper(
  private val usersRepository: UsersRepository,
  transactionManager: PlatformTransactionManager,
) {
  private val transactionTemplate = TransactionTemplate(transactionManager)

  /**
   * Runs [block] while another transaction holds the users row lock for [legacyStaffId].
   * Exceptions (including failed assertions) thrown by [block] are rethrown.
   */
  fun <T> whileUserLockHeld(legacyStaffId: Long, block: () -> T): T {
    val lockAcquired = CountDownLatch(1)
    val releaseLock = CountDownLatch(1)
    val executor = Executors.newSingleThreadExecutor()
    try {
      val lockHolder = executor.submit {
        transactionTemplate.executeWithoutResult {
          usersRepository.lockByLegacyStaffId(legacyStaffId).orElseThrow()
          lockAcquired.countDown()
          check(releaseLock.await(30, SECONDS))
        }
      }
      assertThat(lockAcquired.await(10, SECONDS)).describedAs("lock acquired by holder").isTrue()

      val result = block()
      releaseLock.countDown()
      lockHolder.get(10, SECONDS)
      return result
    } catch (e: ExecutionException) {
      throw e.cause ?: e
    } finally {
      releaseLock.countDown()
      executor.shutdownNow()
      check(executor.awaitTermination(10, SECONDS))
    }
  }

  /**
   * Holds the users row lock in another transaction, runs [request] concurrently and asserts that it cannot complete
   * until the lock is released. [blockedForMs] must be less than the configured `sync.lock.timeout-ms`.
   */
  fun <T> assertWaitsForUserLock(legacyStaffId: Long, blockedForMs: Long = 500, request: () -> T): T {
    val executor = Executors.newSingleThreadExecutor()
    try {
      val blockedRequest = whileUserLockHeld(legacyStaffId) {
        executor.submit<T> { request() }.also {
          Thread.sleep(blockedForMs)
          assertThat(it.isDone).describedAs("request completed while user lock was held").isFalse()
        }
      }
      return blockedRequest.get(10, SECONDS)
    } catch (e: ExecutionException) {
      throw e.cause ?: e
    } finally {
      executor.shutdownNow()
      check(executor.awaitTermination(10, SECONDS))
    }
  }
}

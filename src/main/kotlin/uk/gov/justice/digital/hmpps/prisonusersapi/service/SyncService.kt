package uk.gov.justice.digital.hmpps.prisonusersapi.service

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uk.gov.justice.digital.hmpps.prisonusersapi.data.sync.PrisonUserSyncRequest
import uk.gov.justice.digital.hmpps.prisonusersapi.data.sync.PrisonUserSyncResponse
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UsersRepository

@Transactional
@Service
class SyncService(
  private val usersRepository: UsersRepository,
  private val prisonUserWriteService: PrisonUserWriteService,
  private val syncLockTemplate: SyncLockTemplate,
) {

  fun syncUser(legacyStaffId: Long, request: PrisonUserSyncRequest): PrisonUserSyncResponse = syncLockTemplate.execute(legacyStaffId) {
    val user = prisonUserWriteService.createOrUpdateUser(legacyStaffId, request)
    PrisonUserSyncResponse(user.userId.toString(), user.legacyStaffId)
  }

  fun deleteUser(legacyStaffId: Long) {
    syncLockTemplate.execute(legacyStaffId) { processDeleteUser(legacyStaffId) }
  }

  private fun processDeleteUser(legacyStaffId: Long) {
    val user = usersRepository.findByLegacyStaffId(legacyStaffId)
      .orElseThrow { UserNotFoundException("User with legacy staff id $legacyStaffId not found") }

    usersRepository.delete(user)
    usersRepository.flush()
  }
}

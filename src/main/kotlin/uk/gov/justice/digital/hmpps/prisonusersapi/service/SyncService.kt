package uk.gov.justice.digital.hmpps.prisonusersapi.service

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uk.gov.justice.digital.hmpps.prisonusersapi.data.sync.PrisonUserSyncRequest
import uk.gov.justice.digital.hmpps.prisonusersapi.data.sync.PrisonUserSyncResponse
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.User
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UsersRepository

@Transactional
@Service
class SyncService(
  private val usersRepository: UsersRepository,
  private val prisonUserWriteService: PrisonUserWriteService,
) {

  fun syncUser(legacyStaffId: Long, request: PrisonUserSyncRequest): PrisonUserSyncResponse {
    lockUser(legacyStaffId)
    val user = prisonUserWriteService.updateUser(legacyStaffId, request)
    return PrisonUserSyncResponse(user.userId.toString(), user.legacyStaffId)
  }

  fun deleteUser(legacyStaffId: Long) {
    val user = lockUser(legacyStaffId)
    usersRepository.delete(user)
    usersRepository.flush()
  }

  private fun lockUser(legacyStaffId: Long): User = usersRepository.lockByLegacyStaffId(legacyStaffId)
    .orElseThrow { UserNotFoundException("User with legacy staff id $legacyStaffId not found") }
}

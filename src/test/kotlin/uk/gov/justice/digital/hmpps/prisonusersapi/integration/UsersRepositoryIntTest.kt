package uk.gov.justice.digital.hmpps.prisonusersapi.integration

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UsersRepository

class UsersRepositoryIntTest(
  @Autowired private val usersRepository: UsersRepository,
) : IntegrationTestBase() {

  @Test
  fun `getNextLegacyStaffId returns sequential values starting from at least 5000000`() {
    val first = usersRepository.getNextLegacyStaffId()
    val second = usersRepository.getNextLegacyStaffId()

    assertThat(first).isGreaterThanOrEqualTo(5_000_000L)
    assertThat(second).isEqualTo(first + 1)
  }
}

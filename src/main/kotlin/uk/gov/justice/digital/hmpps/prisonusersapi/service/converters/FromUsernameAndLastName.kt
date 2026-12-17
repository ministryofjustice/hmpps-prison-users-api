package uk.gov.justice.digital.hmpps.prisonusersapi.service.converters

import uk.gov.justice.digital.hmpps.prisonusersapi.data.UserLastName
import uk.gov.justice.digital.hmpps.prisonusersapi.jpa.repository.UsernameAndLastName

fun UsernameAndLastName.toUserLastName(): UserLastName = UserLastName(
  username = username,
  lastName = lastName.capitalizeFully(),
)

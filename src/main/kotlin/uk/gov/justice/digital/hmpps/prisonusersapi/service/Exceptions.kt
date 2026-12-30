package uk.gov.justice.digital.hmpps.prisonusersapi.service

import java.util.function.Supplier

class UserNotFoundException(message: String?) :
  RuntimeException(message),
  Supplier<UserNotFoundException> {
  override fun get(): UserNotFoundException = UserNotFoundException(message)
}

class UserAlreadyExistsException(message: String?) : RuntimeException(message)

class UsernameAlreadyInUseException(message: String?) : RuntimeException(message)

class UserAccessibleCaseloadAlreadyExistsException(message: String?) : RuntimeException(message)

class ActiveCaseloadNotInUserAccessibleCaseloadsException(message: String?) : RuntimeException(message)

class CaseloadNotFoundException(message: String?) : RuntimeException(message)

class LinkedAccountNotGeneralException(message: String?) : RuntimeException(message)

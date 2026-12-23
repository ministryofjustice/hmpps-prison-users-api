package uk.gov.justice.digital.hmpps.prisonusersapi.config

import io.swagger.v3.oas.models.Components
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.info.Contact
import io.swagger.v3.oas.models.info.Info
import io.swagger.v3.oas.models.security.SecurityRequirement
import io.swagger.v3.oas.models.security.SecurityScheme
import io.swagger.v3.oas.models.servers.Server
import org.springframework.boot.info.BuildProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class OpenApiConfiguration(buildProperties: BuildProperties) {
  private val version: String = buildProperties.version!!

  @Bean
  fun customOpenAPI(): OpenAPI = OpenAPI()
    .servers(
      listOf(
        Server().url("https://prison-users-api-dev.prison.service.justice.gov.uk").description("Development"),
        Server().url("https://prison-users-api-preprod.prison.service.justice.gov.uk").description("Pre-Production"),
        Server().url("https://prison-users-api.prison.service.justice.gov.uk").description("Production"),
        Server().url("http://localhost:8080").description("Local"),
      ),
    )
    .tags(
      listOf(),
    )
    .info(
      Info().title("HMPPS Prison Users Api").version(version)
        .contact(Contact().name("HMPPS Digital Studio").email("feedback@digital.justice.gov.uk")),
    )
    .components(
      Components().apply {
        addSecuritySchemes(
          BEARER_JWT,
          SecurityScheme().addBearerJwtRequirement().description("Any valid HMPPS Auth access token; no specific role is required."),
        )
        SECURITY_ROLES.forEach { role ->
          addSecuritySchemes(role, SecurityScheme().addBearerJwtRequirement().description("A HMPPS Auth access token with the `ROLE_$role` role."))
        }
      },
    )
    // Role-neutral default shown at the top level; each operation declares its own roles via @SecurityRequirement
    .addSecurityItem(SecurityRequirement().addList(BEARER_JWT))

  companion object {
    const val BEARER_JWT = "bearer-jwt"

    private val SECURITY_ROLES = listOf(
      "MAINTAIN_ACCESS_ROLES",
      "MAINTAIN_ACCESS_ROLES_ADMIN",
      "MANAGE_NOMIS_USER_ACCOUNT",
      "VIEW_NOMIS_STAFF_DETAILS",
      "PRISON_USERS_API__MIGRATION__RW",
      "PRISON_USERS_API__SYNC__RW",
      "CREATE_USER",
      "STAFF_SEARCH",
    )
  }
}

private fun SecurityScheme.addBearerJwtRequirement(): SecurityScheme = type(SecurityScheme.Type.HTTP)
  .scheme("bearer")
  .bearerFormat("JWT")
  .`in`(SecurityScheme.In.HEADER)
  .name("Authorization")

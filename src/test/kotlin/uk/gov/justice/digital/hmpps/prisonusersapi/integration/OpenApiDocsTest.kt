package uk.gov.justice.digital.hmpps.prisonusersapi.integration

import com.jayway.jsonpath.JsonPath
import net.minidev.json.JSONArray
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.http.MediaType
import java.time.LocalDate
import java.time.format.DateTimeFormatter

class OpenApiDocsTest : SqsIntegrationTestBase() {
  @LocalServerPort
  private val port: Int = 0

  @Test
  fun `open api docs are available`() {
    webTestClient.get()
      .uri("/swagger-ui/index.html?configUrl=/v3/api-docs")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isOk
  }

  @Test
  fun `open api docs redirect to correct page`() {
    webTestClient.get()
      .uri("/swagger-ui.html")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().is3xxRedirection
      .expectHeader().value("Location") { it.contains("/swagger-ui/index.html?configUrl=/v3/api-docs/swagger-config") }
  }

  @Test
  fun `the open api json contains documentation`() {
    webTestClient.get()
      .uri("/v3/api-docs")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isOk
      .expectBody()
      .jsonPath("paths").isNotEmpty
  }

  @Test
  fun `the swagger json don't contain any duplicate methods`() {
    // Methods in resource classes with the same name end up with operationIds that have _1 and _2 etc. in the name.
    // When the code is then generated from the api docs we refer to the endpoint by operationId. If a new method is
    // added or one removed then the _1 / _2 etc. can change order and thus we end up calling a completely different
    // endpoint next time the code is generated. This test then prevents that from happening by ensuring all endpoints
    // have method names / operation ids.
    webTestClient.get()
      .uri("/v3/api-docs")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isOk
      .expectBody().jsonPath("*..operationId").value<List<String>> { list ->
        assertThat(list).filteredOn { it.contains("_") }.isEmpty()
      }
  }

  @Test
  fun `the open api json contains the version number`() {
    webTestClient.get()
      .uri("/v3/api-docs")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isOk
      .expectBody().jsonPath("info.version").value<String> {
        assertThat(it).startsWith(DateTimeFormatter.ISO_DATE.format(LocalDate.now()))
      }
  }

  @ParameterizedTest
  @CsvSource(
    value = [
      "MAINTAIN_ACCESS_ROLES, ROLE_MAINTAIN_ACCESS_ROLES",
      "MAINTAIN_ACCESS_ROLES_ADMIN, ROLE_MAINTAIN_ACCESS_ROLES_ADMIN",
      "MANAGE_NOMIS_USER_ACCOUNT, ROLE_MANAGE_NOMIS_USER_ACCOUNT",
      "VIEW_NOMIS_STAFF_DETAILS, ROLE_VIEW_NOMIS_STAFF_DETAILS",
      "PRISON_USERS_API__MIGRATION__RW, ROLE_PRISON_USERS_API__MIGRATION__RW",
      "PRISON_USERS_API__SYNC__RW, ROLE_PRISON_USERS_API__SYNC__RW",
      "CREATE_USER, ROLE_CREATE_USER",
    ],
  )
  fun `the security scheme is setup for bearer tokens`(key: String, role: String) {
    webTestClient.get()
      .uri("/v3/api-docs")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isOk
      .expectBody()
      .jsonPath("$.components.securitySchemes.$key.type").isEqualTo("http")
      .jsonPath("$.components.securitySchemes.$key.scheme").isEqualTo("bearer")
      .jsonPath("$.components.securitySchemes.$key.description").value<String> {
        assertThat(it).contains("`$role`").doesNotContain("ROLE_ROLE_")
      }
      .jsonPath("$.components.securitySchemes.$key.bearerFormat").isEqualTo("JWT")
  }

  @Test
  fun `the default security requirement references a defined scheme`() {
    webTestClient.get()
      .uri("/v3/api-docs")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isOk
      .expectBody()
      .jsonPath("$.security[0]['bearer-jwt']").isEqualTo(JSONArray())
      .jsonPath("$.components.securitySchemes['bearer-jwt'].scheme").isEqualTo("bearer")
      .jsonPath("$.components.securitySchemes['bearer-jwt'].bearerFormat").isEqualTo("JWT")
      .jsonPath("$.paths['/reference-data/caseloads'].get.security[0]['bearer-jwt']").isEqualTo(JSONArray())
  }

  @Test
  fun `every security requirement references a defined security scheme`() {
    val body = webTestClient.get()
      .uri("/v3/api-docs")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isOk
      .expectBody(String::class.java)
      .returnResult().responseBody!!
    val json = JsonPath.parse(body)
    val defined = json.read<Map<String, Any>>("$.components.securitySchemes").keys
    val used = json.read<List<Map<String, Any>>>("$..security[*]").flatMap { it.keys }.toSet()
    assertThat(used).isNotEmpty.isSubsetOf(defined)
  }

  @Test
  fun `all endpoints have a security scheme defined`() {
    webTestClient.get()
      .uri("/v3/api-docs")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isOk
      .expectBody()
      // Queue admin and example endpoints come from the starter / template
      .jsonPath("$.paths[*][*][?(!@.security && @.tags[0] != 'hmpps-queue-resource' && @.tags[0] != 'example-resource')]").doesNotExist()
  }
}

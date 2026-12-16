package uk.gov.justice.digital.hmpps.subjectaccessrequestapi.config

import io.swagger.v3.oas.models.Components
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.info.Info
import io.swagger.v3.oas.models.info.License
import io.swagger.v3.oas.models.security.SecurityRequirement
import io.swagger.v3.oas.models.security.SecurityScheme
import io.swagger.v3.oas.models.servers.Server
import org.springdoc.core.customizers.OpenApiCustomizer
import org.springframework.boot.info.BuildProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class OpenApiConfiguration(buildProperties: BuildProperties) {
  private val version: String = buildProperties.version ?: "unknown"

  @Bean
  fun securityOpenApiCustomizer(): OpenApiCustomizer = OpenApiCustomizer { openApi ->
    openApi.paths?.values?.forEach { pathItem ->
      pathItem.readOperations().forEach { operation ->
        if (operation.security.isNullOrEmpty()) {
          operation.addSecurityItem(SecurityRequirement().addList(SECURITY_SCHEME_NAME, listOf("read")))
        }
      }
    }
  }

  @Bean
  fun customConfiguration(): OpenAPI = OpenAPI()
    .components(
      Components().addSecuritySchemes(
        SECURITY_SCHEME_NAME,
        SecurityScheme()
          .type(SecurityScheme.Type.HTTP)
          .scheme("bearer")
          .bearerFormat("JWT")
          .`in`(SecurityScheme.In.HEADER)
          .name("Authorization")
          .description("A HMPPS Auth access token with the `ROLE_SAR_*` role required by the endpoint."),
      ),
    )
    .addSecurityItem(SecurityRequirement().addList(SECURITY_SCHEME_NAME, listOf("read")))
    .servers(
      listOf(
        Server().url("https://subject-access-request-api.hmpps.service.justice.gov.uk")
          .description("Production"),
        Server().url("https://subject-access-request-api-preprod.hmpps.service.justice.gov.uk")
          .description("Pre-Production"),
        Server().url("https://subject-access-request-api-dev.hmpps.service.justice.gov.uk")
          .description("Development"),
        Server().url("http://localhost:8080").description("Local"),
      ),
    )
    .info(
      Info().title("HMPPS Subject Access Request API Documentation")
        .version(version)
        .description("A service for requesting and downloading Subject Access Request reports")
        .license(License().name("MIT").url("https://opensource.org/licenses/MIT")),
    )

  private companion object {
    const val SECURITY_SCHEME_NAME = "SAR_ACCESS_ROLES"
  }
}

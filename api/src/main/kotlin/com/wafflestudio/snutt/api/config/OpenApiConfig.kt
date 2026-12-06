package com.wafflestudio.snutt.api.config

import com.wafflestudio.snutt.api.auth.CurrentUserId
import com.wafflestudio.snutt.api.auth.Public
import com.wafflestudio.snutt.core.common.client.CurrentClient
import com.wafflestudio.snutt.v1compat.auth.V1CurrentUser
import com.wafflestudio.snutt.v1compat.auth.V1Public
import com.wafflestudio.snutt.v1compat.ev.V1_EV_PATH
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.media.Schema
import io.swagger.v3.oas.models.security.SecurityRequirement
import io.swagger.v3.oas.models.security.SecurityScheme
import org.springdoc.core.models.GroupedOpenApi
import org.springdoc.core.utils.SpringDocUtils
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.method.HandlerMethod

@Configuration
class OpenApiConfig {
    init {
        SpringDocUtils.getConfig().addAnnotationsToIgnore(
            CurrentUserId::class.java,
            CurrentClient::class.java,
            V1CurrentUser::class.java,
        )
    }

    @Bean
    fun v2OpenApi(): GroupedOpenApi =
        v2Group(
            GroupedOpenApi
                .builder()
                .group("v2")
                .pathsToMatch("/v2/**")
                .pathsToExclude(V2_ADMIN_PATHS),
        )

    @Bean
    fun v2AdminOpenApi(): GroupedOpenApi = v2Group(GroupedOpenApi.builder().group("v2-admin").pathsToMatch(V2_ADMIN_PATHS))

    @Bean
    fun v1CompatOpenApi(): GroupedOpenApi =
        v1CompatGroup(
            GroupedOpenApi
                .builder()
                .group("v1compat")
                .pathsToMatch("/v1/**")
                .pathsToExclude("$V1_EV_PATH/**", V1_ADMIN_PATHS),
        )

    @Bean
    fun v1CompatAdminOpenApi(): GroupedOpenApi =
        v1CompatGroup(GroupedOpenApi.builder().group("v1compat-admin").pathsToMatch(V1_ADMIN_PATHS))

    private fun v2Group(builder: GroupedOpenApi.Builder): GroupedOpenApi =
        builder
            .addOpenApiCustomizer {
                it.components.securitySchemes(securitySchemes(OS_TYPE, CLIENT_KEY, BEARER))
                it.addProblemDetailsResponses()
                it.info.description(clientHeadersDescription(CLIENT_HEADERS))
                it.dropNullVariants()
            }.addOperationCustomizer { operation, handler ->
                val requirement = SecurityRequirement().addList(OS_TYPE).addList(CLIENT_KEY)
                if (!handler.has(Public::class.java)) requirement.addList(BEARER)
                operation.addSecurityItem(requirement)
            }.build()

    private fun v1CompatGroup(builder: GroupedOpenApi.Builder): GroupedOpenApi =
        builder
            .addOpenApiCustomizer {
                it.components.securitySchemes(securitySchemes(LEGACY_API_KEY, LEGACY_TOKEN))
                it.info.description(clientHeadersDescription(listOf("x-os-type") + CLIENT_HEADERS))
                it.dropNullVariants()
            }.addOperationCustomizer { operation, handler ->
                val requirement = SecurityRequirement().addList(LEGACY_API_KEY)
                if (!handler.has(V1Public::class.java)) requirement.addList(LEGACY_TOKEN)
                operation.addSecurityItem(requirement)
            }.build()

    private fun securitySchemes(vararg names: String): Map<String, SecurityScheme> = names.associateWith { SECURITY_SCHEMES.getValue(it) }

    private fun clientHeadersDescription(headers: List<String>): String =
        "모든 요청에 클라이언트 정보 헤더를 보낸다: ${headers.joinToString { "`$it`" }}. 응답의 문구 언어는 `x-language`를 따른다."

    private fun OpenAPI.dropNullVariants() {
        components.schemas?.values?.forEach { schema ->
            schema.properties?.replaceAll { _, property -> property.withoutNullVariant() }
        }
    }

    private fun Schema<*>.withoutNullVariant(): Schema<*> {
        val variants = oneOf ?: return this
        val nonNull = variants.filterNot { it.type == "null" || it.types == setOf("null") }
        return if (nonNull.size == 1 && nonNull.size < variants.size) nonNull.single() else this
    }

    private fun HandlerMethod.has(annotation: Class<out Annotation>): Boolean =
        hasMethodAnnotation(annotation) || beanType.isAnnotationPresent(annotation)

    companion object {
        private const val OS_TYPE = "osType"
        private const val CLIENT_KEY = "clientKey"
        private const val BEARER = "bearer"
        private const val LEGACY_API_KEY = "legacyApiKey"
        private const val LEGACY_TOKEN = "legacyToken"

        private const val V2_ADMIN_PATHS = "/v2/admin/**"
        private const val V1_ADMIN_PATHS = "/v1/admin/**"

        private val SECURITY_SCHEMES =
            mapOf(
                OS_TYPE to headerScheme("x-os-type"),
                CLIENT_KEY to headerScheme("x-client-key"),
                BEARER to SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT"),
                LEGACY_API_KEY to headerScheme("x-access-apikey"),
                LEGACY_TOKEN to headerScheme("x-access-token"),
            )

        private val CLIENT_HEADERS = listOf("x-app-version", "x-app-type", "x-os-version", "x-device-id", "x-device-model", "x-language")

        private fun headerScheme(name: String): SecurityScheme =
            SecurityScheme().type(SecurityScheme.Type.APIKEY).`in`(SecurityScheme.In.HEADER).name(name)
    }
}

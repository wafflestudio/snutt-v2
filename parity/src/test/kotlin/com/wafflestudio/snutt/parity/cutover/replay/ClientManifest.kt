package com.wafflestudio.snutt.parity.cutover.replay

import com.wafflestudio.snutt.parity.cutover.lab.labJson
import tools.jackson.databind.JsonNode
import tools.jackson.dataformat.yaml.YAMLMapper

/** 응답 디코더가 요구하는 필드 하나. 형식은 `parity/src/test/resources/cutover/clients/README.md`. */
data class FieldRule(
    val path: String,
    val type: String,
    val required: Boolean,
    val enum: List<Any?>?,
    val format: String?,
)

data class ManifestEndpoint(
    val name: String,
    val method: String,
    val path: String,
    val auth: Boolean,
    val startup: Boolean,
    /** 쿼리 이름과 예시 값. 값이 배열이면 같은 이름을 여러 번 보낸다. */
    val query: List<Pair<String, String>>,
    val body: JsonNode?,
    val success: List<Int>?,
    val fields: List<FieldRule>,
    val source: String?,
    val notes: String?,
    /** 이 엔드포인트의 응답을 검증할 OpenAPI 문서(엔드포인트에 없으면 클라이언트의 `spec`). */
    val spec: String?,
)

data class ClientManifest(
    val client: String,
    val platform: String,
    val label: String,
    val ref: String,
    val apiKeyPlatform: String,
    val headers: Map<String, String>,
    val tokenWhenLoggedOut: String,
    val spec: String?,
    val endpoints: List<ManifestEndpoint>,
) {
    /** 이 클라이언트가 보내는 헤더 그대로. `@{apikey}`·`@{token}`을 채운다. 토큰이 없으면 [tokenWhenLoggedOut]을 따른다. */
    fun headersFor(
        apiKey: String,
        token: String?,
    ): Map<String, String> =
        headers
            .mapNotNull { (name, value) ->
                when {
                    value.contains("@{token}") && token == null -> if (tokenWhenLoggedOut == "empty") name to "" else null
                    else -> name to value.replace("@{apikey}", apiKey).replace("@{token}", token ?: "")
                }
            }.toMap()

    companion object {
        private const val DIR = "cutover/clients"
        private val yaml = YAMLMapper.builder().build()

        val files =
            listOf(
                "android-3.13.2",
                "android-3.13.3-rc",
                "ios-4.3.3",
                "ios-4.4.0-beta",
                "ios-3.11.0",
                "web-pc",
                "web-theme-market",
                "rn-friends",
                "web-ev",
            )

        fun all(): List<ClientManifest> = files.map(::load)

        fun load(name: String): ClientManifest {
            val node = yaml.readTree(resource("$DIR/$name.yml"))
            val spec = node.path("spec").takeIf { it.isString }?.asString()
            return ClientManifest(
                client = node.path("client").asString(),
                platform = node.path("platform").asString(),
                label = node.path("label").asString(),
                ref = node.path("source").path("ref").asString(),
                apiKeyPlatform = node.path("apiKeyPlatform").asString(),
                headers = node.path("headers").properties().associate { (key, value) -> key to value.asString() },
                tokenWhenLoggedOut = node.path("tokenWhenLoggedOut").asString("omit"),
                spec = spec,
                endpoints =
                    node.path("endpoints").values().map { endpoint ->
                        ManifestEndpoint(
                            name = endpoint.path("name").asString(),
                            method = endpoint.path("method").asString(),
                            path = endpoint.path("path").asString(),
                            auth = endpoint.path("auth").asBoolean(false),
                            startup = endpoint.path("startup").asBoolean(false),
                            query =
                                endpoint.path("query").properties().flatMap { (key, value) ->
                                    if (value.isArray) value.values().map { key to it.asString() } else listOf(key to value.asString())
                                },
                            body = endpoint.get("body")?.takeUnless { it.isNull },
                            success = endpoint.get("success")?.values()?.map { it.asInt() },
                            fields =
                                endpoint.path("response").path("fields").values().map { field ->
                                    FieldRule(
                                        path = field.path("path").asString(),
                                        type = field.path("type").asString(),
                                        required = field.path("required").asBoolean(false),
                                        enum = field.get("enum")?.values()?.map { labJson.treeToValue(it, Any::class.java) },
                                        format = field.path("format").takeIf { it.isString }?.asString(),
                                    )
                                },
                            source = endpoint.path("source").takeIf { it.isString }?.asString(),
                            notes = endpoint.path("notes").takeIf { it.isString }?.asString(),
                            spec = endpoint.path("spec").takeIf { it.isString }?.asString() ?: spec,
                        )
                    },
            )
        }

        fun resource(path: String): String =
            checkNotNull(ClientManifest::class.java.classLoader.getResourceAsStream(path)) { "$path 없음" }
                .bufferedReader()
                .readText()

        fun spec(path: String): JsonNode = specs.getOrPut(path) { labJson.readTree(resource("$DIR/$path")) }

        private val specs = HashMap<String, JsonNode>()
    }
}

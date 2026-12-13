package com.wafflestudio.snutt.parity.cutover.lab

import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

val labJson: JsonMapper = JsonMapper.builder().findAndAddModules().build()

fun toJson(value: Any?): String = labJson.writeValueAsString(value)

class LabResponse(
    val status: Int,
    val body: String,
    val headers: Map<String, List<String>>,
) {
    val json: JsonNode? by lazy { runCatching { labJson.readTree(body) }.getOrNull() }

    fun require2xx(what: String): LabResponse {
        check(status in 200..299) { "$what 실패: HTTP $status ${body.take(500)}" }
        return this
    }

    fun text(field: String): String = json?.get(field)?.takeUnless { it.isNull }?.asString() ?: error("응답에 $field 없음: ${body.take(300)}")
}

/** 구 앱처럼 레거시 apikey와 토큰을 실어 보내는 작은 HTTP 클라이언트. 시드와 트리거, replay 테스트가 쓴다. */
class LabHttp(
    var baseUrl: String,
    private val defaultHeaders: Map<String, String>,
) {
    private val client: HttpClient =
        HttpClient
            .newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .build()

    fun call(
        method: String,
        path: String,
        body: Any? = null,
        token: String? = null,
        headers: Map<String, String> = emptyMap(),
        timeout: Duration = Duration.ofSeconds(30),
    ): LabResponse {
        val payload =
            when (body) {
                null -> null
                is String -> body
                else -> toJson(body)
            }
        val builder =
            HttpRequest
                .newBuilder(URI.create(baseUrl + path))
                .timeout(timeout)
                .method(method, payload?.let { HttpRequest.BodyPublishers.ofString(it) } ?: HttpRequest.BodyPublishers.noBody())
        (defaultHeaders + headers).forEach { (name, value) -> builder.header(name, value) }
        if (payload != null && (defaultHeaders + headers).keys.none { it.equals("content-type", true) }) {
            builder.header("Content-Type", "application/json")
        }
        if (token != null) builder.header("x-access-token", token)
        val response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString())
        return LabResponse(response.statusCode(), response.body(), response.headers().map())
    }

    fun get(
        path: String,
        token: String? = null,
    ) = call("GET", path, null, token)

    fun post(
        path: String,
        body: Any? = null,
        token: String? = null,
    ) = call("POST", path, body, token)
}

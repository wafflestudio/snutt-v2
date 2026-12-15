package com.wafflestudio.snutt.api.misc

import com.wafflestudio.snutt.api.AbstractApiIntegrationTest
import com.wafflestudio.snutt.api.testutil.legacyApiKey
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity

// Swift OpenAPI Generator 클라는 스펙의 오류 응답 타입까지 Accept에 넣어 "application/problem+json, application/json"을 보내고,
// 응답 Content-Type이 스펙과 다르면 성공 응답도 오류로 처리한다.
class ContentTypeIntegrationTest : AbstractApiIntegrationTest() {
    @Test
    fun `problem+json을 앞에 둔 Accept에도 v2 성공 응답은 application-json`() {
        val response = getWithAccept("/v2/configs")
        assertEquals(200, response.statusCode.value(), "body=${response.body}")
        assertContentType(MediaType.APPLICATION_JSON, response)
    }

    @Test
    fun `problem+json을 앞에 둔 Accept에도 v1compat 성공 응답은 application-json`() {
        val response = getWithAccept("/v1/configs", v1 = true)
        assertEquals(200, response.statusCode.value(), "body=${response.body}")
        assertContentType(MediaType.APPLICATION_JSON, response)
    }

    @Test
    fun `v2 오류 응답은 application-problem+json`() {
        val response = getWithAccept("/v2/users/me", token = "invalid.token.value")
        assertEquals(401, response.statusCode.value())
        assertContentType(MediaType.APPLICATION_PROBLEM_JSON, response)
        assertEquals(401, body(response)["status"].asInt())
    }

    @Test
    fun `v2 오류 응답은 Accept가 application-json이어도 application-problem+json`() {
        val response = getWithAccept("/v2/users/me", token = "invalid.token.value", accept = MediaType.APPLICATION_JSON_VALUE)
        assertEquals(401, response.statusCode.value())
        assertContentType(MediaType.APPLICATION_PROBLEM_JSON, response)
    }

    @Test
    fun `produces를 지정한 정적 페이지는 text-html 유지`() {
        val response = getWithAccept("/v2/static/privacy-policy", accept = "text/html, */*")
        assertEquals(200, response.statusCode.value())
        assertContentType(MediaType.TEXT_HTML, response)
    }

    private fun getWithAccept(
        uri: String,
        token: String? = null,
        v1: Boolean = false,
        accept: String = "application/problem+json, application/json",
    ): ResponseEntity<String> {
        val spec = client().get().uri(uri).header("Accept", accept)
        if (v1) spec.header("x-access-apikey", legacyApiKey("ios", "0"))
        token?.let { spec.headers { h -> h.setBearerAuth(it) } }
        return spec.retrieve().toEntity(String::class.java)
    }

    private fun assertContentType(
        expected: MediaType,
        response: ResponseEntity<String>,
    ) {
        val actual = response.headers.contentType
        assertTrue(actual != null && expected.equalsTypeAndSubtype(actual), "Content-Type=$actual body=${response.body}")
    }
}

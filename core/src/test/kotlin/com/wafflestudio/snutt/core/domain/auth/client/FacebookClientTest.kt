package com.wafflestudio.snutt.core.domain.auth.client

import com.wafflestudio.snutt.core.domain.auth.oidc.OidcJwtVerifier
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient

class FacebookClientTest {
    private val builder = RestClient.builder()
    private val server = MockRestServiceServer.bindTo(builder).build()
    private val restClient = builder.build()
    private val client = FacebookClient(OidcJwtVerifier(restClient), "app-id", restClient)

    @Test
    fun `액세스 토큰으로 페이스북 사용자 정보를 가져온다`() {
        // Graph API는 JSON을 명시적으로 요구하지 않으면 text/javascript로 응답한다
        server.expect(requestTo("https://graph.facebook.com/me?access_token=access-token")).andRespond { request ->
            val contentType =
                if (MediaType.APPLICATION_JSON in request!!.headers.accept) {
                    MediaType.APPLICATION_JSON
                } else {
                    MediaType.parseMediaType("text/javascript;charset=UTF-8")
                }
            withSuccess("""{"name":"와플","id":"1234"}""", contentType).createResponse(request)
        }

        val me = client.getMe("access-token")

        assertThat(me?.socialId).isEqualTo("1234")
        assertThat(me?.name).isEqualTo("와플")
        assertThat(me?.email).isNull()
        server.verify()
    }
}

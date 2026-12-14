package com.wafflestudio.snutt.parity.cutover.lab

import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import com.wafflestudio.snutt.core.test.external.ExternalApiMock
import com.wafflestudio.snutt.core.test.external.ExternalApiMockConfig
import com.wafflestudio.snutt.core.test.external.ExternalService
import io.jsonwebtoken.Jwts
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import java.time.Instant
import java.util.Base64
import java.util.Date

/**
 * v2가 부르는 소셜 로그인 제공자 stub(WireMock, [ExternalApiMock]). 이관된 소셜 사용자가 "컷오버 뒤 다시 로그인"할 때 쓰는
 * 가짜 제공자 토큰을 받아 그 사용자의 소셜 id를 돌려준다. v1 단계의 v1 서버는 실제 제공자를 부르므로 이 토큰이 통하지 않는다.
 *
 * - Kakao, Google, Facebook(access token): 토큰마다 프로필 응답 stub.
 * - Apple, Facebook(Limited Login id token): lab이 만든 RSA 키로 서명한 id token. JWKS를 stub한다.
 */
object SocialStubs {
    const val APPLE_APP_ID = "test-apple-app-id"
    const val FACEBOOK_APP_ID = "test-facebook-app-id"
    private const val KEY_ID = "cutover-lab"

    private val keyPair: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()

    private class Registration(
        val provider: String,
        val token: String,
        val socialId: String,
        val email: String?,
    )

    private val registered = mutableListOf<Registration>()

    /** 사용자 하나의 로그인 토큰을 만들고 stub을 건다. 반환값을 앱이나 테스트가 `token`으로 보낸다. */
    fun register(
        provider: String,
        socialId: String,
        email: String?,
    ): String {
        val token =
            when (provider) {
                "kakao" -> "lab-kakao-$socialId"
                "google" -> "lab-google-$socialId"
                "facebook" -> "lab-facebook-$socialId"
                "apple" -> idToken("https://appleid.apple.com", APPLE_APP_ID, socialId, email)
                else -> error("모르는 제공자 $provider")
            }
        registered += Registration(provider, token, socialId, email)
        stub(provider, token, socialId, email)
        return token
    }

    /** Facebook Limited Login(id token) 토큰. iOS는 이 방식도 쓴다. */
    fun facebookIdToken(
        socialId: String,
        email: String?,
    ): String = idToken("https://www.facebook.com", FACEBOOK_APP_ID, socialId, email)

    /** WireMock stub이 지워졌을 때(다른 테스트가 resetAll) 다시 건다. */
    fun reapply() {
        stubStatic()
        registered.forEach { stub(it.provider, it.token, it.socialId, it.email) }
    }

    fun clear() {
        registered.clear()
        ExternalApiMock.server.resetAll()
        stubStatic()
    }

    private fun stub(
        provider: String,
        token: String,
        socialId: String,
        email: String?,
    ) {
        val server = ExternalApiMock.server
        val mail = email ?: "$socialId@$provider.lab"
        when (provider) {
            "kakao" ->
                server.stubFor(
                    get(urlPathEqualTo(ExternalApiMock.path(ExternalService.KAKAO, "/v2/user/me")))
                        .withHeader("Authorization", equalTo("Bearer $token"))
                        .willReturn(json("""{"id":$socialId,"kakao_account":{"email":"$mail"}}""")),
                )
            "google" ->
                server.stubFor(
                    get(urlPathEqualTo(ExternalApiMock.path(ExternalService.GOOGLE, "/oauth2/v1/userinfo")))
                        .withHeader("Authorization", equalTo("Bearer $token"))
                        .willReturn(json("""{"id":"$socialId","email":"$mail"}""")),
                )
            "facebook" ->
                server.stubFor(
                    get(urlPathEqualTo(ExternalApiMock.path(ExternalService.FACEBOOK_GRAPH, "/me")))
                        .withQueryParam("access_token", equalTo(token))
                        .willReturn(json("""{"id":"$socialId","email":"$mail","name":"lab $socialId"}""")),
                )
            "apple" -> stubStatic()
        }
    }

    /** v2 피드백(`POST /v1/feedback`)이 만드는 GitHub 이슈. 응답은 api 테스트 fixture `fixtures/github/issue-created.json`과 같은 모양이다. */
    private val githubIssues = ExternalApiMock.path(ExternalService.GITHUB, "/repos/wafflestudio/snutt-feedbacks/issues")

    private fun stubGithub() {
        ExternalApiMock.server.stubFor(
            com.github.tomakehurst.wiremock.client.WireMock
                .post(urlPathEqualTo(githubIssues))
                .willReturn(
                    aResponse()
                        .withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody(
                            """{"id":1,"number":1347,"state":"open","title":"[SNUTT] lab 피드백",""" +
                                """"url":"https://api.github.com/repos/wafflestudio/snutt-feedbacks/issues/1347",""" +
                                """"html_url":"https://github.com/wafflestudio/snutt-feedbacks/issues/1347"}""",
                        ),
                ),
        )
    }

    /** v2가 GitHub에 만든 피드백 이슈(요청 바디). v1 쪽 호출은 잡지 않는다. */
    fun feedbackIssues(): List<Map<String, Any?>> =
        ExternalApiMock.server.allServeEvents
            .filter { it.request.url.substringBefore('?') == githubIssues }
            .sortedBy { it.request.loggedDate }
            .map { event ->
                mapOf(
                    "at" to
                        event.request.loggedDate
                            .toInstant()
                            .toString(),
                    "status" to event.response.status,
                    "body" to runCatching { labJson.readTree(event.request.bodyAsString) }.getOrElse { event.request.bodyAsString },
                )
            }

    private fun stubStatic() {
        stubGithub()
        val jwks = jwks()
        listOf(
            ExternalApiMock.path(ExternalService.APPLE, ExternalApiMockConfig.APPLE_JWKS_PATH),
            ExternalApiMock.path(ExternalService.FACEBOOK, ExternalApiMockConfig.FACEBOOK_JWKS_PATH),
        ).forEach { path -> ExternalApiMock.server.stubFor(get(urlPathEqualTo(path)).willReturn(json(jwks))) }
    }

    private fun json(body: String) = aResponse().withStatus(200).withHeader("Content-Type", "application/json").withBody(body)

    private fun idToken(
        issuer: String,
        audience: String,
        subject: String,
        email: String?,
    ): String =
        Jwts
            .builder()
            .header()
            .keyId(KEY_ID)
            .and()
            .issuer(issuer)
            .audience()
            .add(audience)
            .and()
            .subject(subject)
            .apply { if (email != null) claim("email", email) }
            .issuedAt(Date.from(Instant.now()))
            // UI 테스트가 lab을 오래 띄워 둘 수 있으므로 넉넉히 둔다.
            .expiration(Date.from(Instant.now().plusSeconds(30L * 24 * 3600)))
            .signWith(keyPair.private, Jwts.SIG.RS256)
            .compact()

    private fun jwks(): String {
        val key = keyPair.public as RSAPublicKey
        return """{"keys":[{"kty":"RSA","kid":"$KEY_ID","use":"sig","alg":"RS256","n":"${b64(
            key.modulus,
        )}","e":"${b64(key.publicExponent)}"}]}"""
    }

    private fun b64(value: BigInteger): String {
        val bytes = value.toByteArray().let { if (it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}

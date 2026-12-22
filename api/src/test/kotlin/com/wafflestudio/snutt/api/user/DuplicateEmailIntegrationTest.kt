package com.wafflestudio.snutt.api.user

import com.wafflestudio.snutt.api.AbstractApiIntegrationTest
import com.wafflestudio.snutt.api.testutil.legacyApiKey
import com.wafflestudio.snutt.core.common.client.Language
import com.wafflestudio.snutt.core.domain.auth.OAuth2Client
import com.wafflestudio.snutt.core.domain.auth.OAuth2UserResponse
import com.wafflestudio.snutt.core.domain.user.model.User
import com.wafflestudio.snutt.core.domain.user.repository.UserRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.bean.override.mockito.MockitoBean

class DuplicateEmailIntegrationTest : AbstractApiIntegrationTest() {
    @Autowired
    lateinit var userRepository: UserRepository

    @MockitoBean(name = "GOOGLE")
    private lateinit var googleClient: OAuth2Client

    private fun saveVerifiedLocalUser(email: String) {
        userRepository.save(
            User(
                email = email,
                isEmailVerified = true,
                nickname = "taken",
                nicknameTag = "0000",
                localId = "takenuser",
            ),
        )
    }

    private fun saveVerifiedGoogleUser(email: String) {
        Mockito
            .`when`(googleClient.getMe("google-token"))
            .thenReturn(OAuth2UserResponse(socialId = "g-dup", name = null, email = email))
        val login = post("/v2/auth/login/GOOGLE", """{"token":"google-token"}""")
        assertEquals(200, login.statusCode.value(), "body=${login.body}")
        userRepository.findByIdAndActiveTrue(body(login)["userId"].asLong())!!.let {
            it.isEmailVerified = true
            userRepository.save(it)
        }
    }

    @Test
    fun `로컬 계정이 쓰는 이메일이면 아이디 찾기를 안내한다`() {
        saveVerifiedLocalUser("taken@snu.ac.kr")
        val body = """{"localId":"newuser","password":"password1","email":"taken@snu.ac.kr"}"""

        val ko = post("/v2/auth/register", body)
        assertEquals(409, ko.statusCode.value())
        assertEquals("이미 가입된 이메일입니다. 아이디 찾기를 이용해주세요.", body(ko)["detail"].asString())

        val en = post("/v2/auth/register", body, language = Language.EN)
        assertEquals("This email is already registered. Please use Find ID.", body(en)["detail"].asString())
    }

    @Test
    fun `소셜 계정이 쓰는 이메일이면 연동된 로그인 수단을 안내한다`() {
        saveVerifiedGoogleUser("gdup@snu.ac.kr")
        val body = """{"localId":"newuser","password":"password1","email":"gdup@snu.ac.kr"}"""

        val ko = post("/v2/auth/register", body)
        assertEquals(409, ko.statusCode.value())
        assertEquals("이미 구글과(와) 연동된 계정이 있습니다.", body(ko)["detail"].asString())

        val en = post("/v2/auth/register", body, language = Language.EN)
        assertEquals("This email is already used by an account linked with Google.", body(en)["detail"].asString())
    }

    @Test
    fun `v1 회원가입 중복 이메일은 errcode 40901과 로그인 수단 안내를 돌려준다`() {
        saveVerifiedLocalUser("taken@snu.ac.kr")
        val response =
            client()
                .post()
                .uri("/v1/auth/register_local")
                .header("x-access-apikey", legacyApiKey())
                .body("""{"id":"v1newuser","password":"password1","email":"taken@snu.ac.kr"}""")
                .retrieve()
                .toEntity(String::class.java)
        assertEquals(409, response.statusCode.value())
        assertEquals(40901, body(response)["errcode"].asInt())
        assertEquals("이미 가입된 이메일입니다. 아이디 찾기를 이용해주세요.", body(response)["displayMessage"].asString())
    }

    @Test
    fun `대소문자만 다른 이메일도 인증 요청 시 중복으로 본다`() {
        saveVerifiedGoogleUser("caseuser@snu.ac.kr")
        val token = register("emailuser", "temp@snu.ac.kr")

        val response = post("/v2/users/me/email/verification", """{"email":"CaseUser@SNU.ac.kr"}""", token)
        assertEquals(409, response.statusCode.value())
        assertEquals("이미 사용 중인 이메일입니다", body(response)["title"].asString())
        assertEquals("이미 구글과(와) 연동된 계정이 있습니다.", body(response)["detail"].asString())

        val english = post("/v2/users/me/email/verification", """{"email":"CaseUser@SNU.ac.kr"}""", token, Language.EN)
        assertEquals(409, english.statusCode.value())
        assertEquals("Email already in use", body(english)["title"].asString())
    }

    @Test
    fun `서울대 메일 도메인은 대소문자를 가리지 않고 인증한 이메일은 소문자로 저장한다`() {
        val token = register("emailuser", "temp@snu.ac.kr")
        val response = post("/v2/users/me/email/verification", """{"email":"Upper@SNU.AC.KR"}""", token)
        assertEquals(200, response.statusCode.value(), "body=${response.body}")
        val subject = argumentCaptor<String>()
        verify(mailClient).send(eq("upper@snu.ac.kr"), subject.capture(), any())
        val code = Regex("\\[(\\d{6})]").find(subject.firstValue)!!.groupValues[1]

        assertEquals(200, post("/v2/users/me/email/verification/code", """{"code":"$code"}""", token).statusCode.value())
        val user = userRepository.findByLocalIdAndActiveTrue("emailuser")!!
        assertEquals("upper@snu.ac.kr", user.email)
        assertEquals(true, user.isEmailVerified)
    }

    @Test
    fun `회원가입과 소셜 가입 이메일은 소문자로 저장하고 대소문자만 다른 이메일은 중복으로 본다`() {
        register("mixedcase", " Mixed@SNU.ac.kr ")
        assertEquals("mixed@snu.ac.kr", userRepository.findByLocalIdAndActiveTrue("mixedcase")!!.email)

        saveVerifiedGoogleUser("GoogleCase@Gmail.com")
        assertEquals("googlecase@gmail.com", userRepository.findAllByEmail("googlecase@gmail.com").single().email)

        val response = post("/v2/auth/register", """{"localId":"newuser","password":"password1","email":"googlecase@GMAIL.com"}""")
        assertEquals(409, response.statusCode.value())
        assertEquals("이미 구글과(와) 연동된 계정이 있습니다.", body(response)["detail"].asString())
    }

    @Test
    fun `인증 코드 확인 전에 다른 계정이 이메일을 선점하면 그 계정의 로그인 수단을 안내한다`() {
        val token = register("emailuser", "temp@snu.ac.kr")
        assertEquals(200, post("/v2/users/me/email/verification", """{"email":"race@snu.ac.kr"}""", token).statusCode.value())
        val subject = argumentCaptor<String>()
        verify(mailClient).send(eq("race@snu.ac.kr"), subject.capture(), any())
        val code = Regex("\\[(\\d{6})]").find(subject.firstValue)!!.groupValues[1]

        saveVerifiedLocalUser("race@snu.ac.kr")

        val response = post("/v2/users/me/email/verification/code", """{"code":"$code"}""", token)
        assertEquals(409, response.statusCode.value())
        assertEquals("이미 가입된 이메일입니다. 아이디 찾기를 이용해주세요.", body(response)["detail"].asString())
    }

    @Test
    fun `아이디 찾기는 대소문자가 다른 이메일로도 계정을 찾는다`() {
        register("findcase", "findcase@snu.ac.kr")

        assertEquals(200, post("/v2/auth/id/find", """{"email":"FindCase@SNU.ac.kr"}""").statusCode.value())

        val mailBody = argumentCaptor<String>()
        verify(mailClient).send(eq("findcase@snu.ac.kr"), any(), mailBody.capture())
        assertTrue(mailBody.firstValue.contains("findcase"))
    }
}

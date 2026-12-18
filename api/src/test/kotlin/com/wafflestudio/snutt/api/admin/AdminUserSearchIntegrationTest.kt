package com.wafflestudio.snutt.api.admin

import com.wafflestudio.snutt.api.AbstractApiIntegrationTest
import com.wafflestudio.snutt.api.testutil.legacyApiKey
import com.wafflestudio.snutt.core.domain.auth.AuthProvider
import com.wafflestudio.snutt.core.domain.user.model.User
import com.wafflestudio.snutt.core.domain.user.model.UserSocialAuth
import com.wafflestudio.snutt.core.domain.user.repository.UserRepository
import com.wafflestudio.snutt.core.domain.user.repository.UserSocialAuthRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import tools.jackson.databind.JsonNode

class AdminUserSearchIntegrationTest : AbstractApiIntegrationTest() {
    @Autowired
    lateinit var userRepository: UserRepository

    @Autowired
    lateinit var userSocialAuthRepository: UserSocialAuthRepository

    private lateinit var adminToken: String

    @BeforeEach
    fun seed() {
        adminToken = register("searchadmin")
        userRepository.findByLocalIdAndActiveTrue("searchadmin")!!.let { user ->
            user.isAdmin = true
            userRepository.save(user)
        }
    }

    private fun saveUser(
        localId: String,
        email: String,
        active: Boolean = true,
    ): User =
        userRepository.save(
            User(
                email = email,
                isEmailVerified = true,
                nickname = localId,
                nicknameTag = "0000",
                localId = localId,
                active = active,
            ),
        )

    private fun v1Search(
        prefix: String,
        email: String,
    ): List<JsonNode> {
        val login =
            client()
                .post()
                .uri("/v1/auth/login_local")
                .header("x-access-apikey", legacyApiKey())
                .body("""{"id":"searchadmin","password":"password1"}""")
                .retrieve()
                .toEntity(String::class.java)
        val response =
            client()
                .get()
                .uri("$prefix/users/search?email={email}", email)
                .header("x-access-apikey", legacyApiKey())
                .header("x-access-token", body(login)["token"].asString())
                .retrieve()
                .toEntity(String::class.java)
        assertEquals(200, response.statusCode.value(), response.body)
        return body(response).toList()
    }

    @Test
    fun `이메일 검색은 입력을 소문자로 정규화한 정확 일치이고 탈퇴한 유저도 나온다`() {
        val activeUser = saveUser("searchactive", "target@snu.ac.kr")
        userSocialAuthRepository.save(
            UserSocialAuth(userId = activeUser.id!!, provider = AuthProvider.GOOGLE, sub = "google-sub", email = "target@gmail.com"),
        )
        val withdrawn = saveUser("searchwithdrawn", "target@snu.ac.kr", active = false)
        saveUser("searchpartial", "xtarget@snu.ac.kr")

        val found = body(get("/v2/admin/users/search?email=Target@SNU.ac.kr", adminToken)).toList().associateBy { it["id"].asLong() }
        assertEquals(setOf(activeUser.id, withdrawn.id), found.keys)
        assertEquals(true, found.getValue(activeUser.id!!)["active"].asBoolean())
        assertEquals(false, found.getValue(withdrawn.id!!)["active"].asBoolean())
        assertEquals("target@gmail.com", found.getValue(activeUser.id!!)["socialAccounts"]["googleEmail"].asString())
        assertEquals(listOf("LOCAL", "GOOGLE"), found.getValue(activeUser.id!!)["authProviders"].toList().map { it.asString() })

        listOf("/v1/admin", "/admin").forEach { prefix ->
            val legacy = v1Search(prefix, " Target@SNU.ac.kr ").associateBy { it["active"].asBoolean() }
            assertEquals(setOf(true, false), legacy.keys)
            assertEquals(activeUser.idV1, legacy.getValue(true)["id"].asString())
            assertEquals(withdrawn.idV1, legacy.getValue(false)["id"].asString())
            assertEquals("target@gmail.com", legacy.getValue(true)["socialAccounts"]["googleEmail"].asString())
        }

        assertEquals(emptyList<JsonNode>(), body(get("/v2/admin/users/search?email=target", adminToken)).toList())
    }
}

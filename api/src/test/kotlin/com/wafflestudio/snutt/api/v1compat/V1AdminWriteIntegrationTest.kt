package com.wafflestudio.snutt.api.v1compat

import com.wafflestudio.snutt.api.AbstractApiIntegrationTest
import com.wafflestudio.snutt.api.testutil.legacyApiKey
import com.wafflestudio.snutt.core.common.push.PushMessage
import com.wafflestudio.snutt.core.common.storage.FileUploadUri
import com.wafflestudio.snutt.core.common.storage.StorageSource
import com.wafflestudio.snutt.core.domain.user.repository.UserRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpMethod
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.JdbcTemplate
import tools.jackson.databind.JsonNode
import java.sql.Timestamp
import java.time.Instant

/** 어드민 웹(snutt-internal)이 호출하는 /v1/admin 쓰기 경로 */
class V1AdminWriteIntegrationTest : AbstractApiIntegrationTest() {
    @Autowired
    lateinit var userRepository: UserRepository

    @Autowired
    lateinit var jdbcTemplate: JdbcTemplate

    private lateinit var adminToken: String

    @BeforeEach
    fun seed() {
        register("v1admin")
        userRepository.findByLocalIdAndActiveTrue("v1admin")!!.let { user ->
            user.isAdmin = true
            userRepository.save(user)
        }
        adminToken = v1Login("v1admin")
    }

    private fun v1Login(localId: String): String {
        val login =
            client()
                .post()
                .uri("/v1/auth/login_local")
                .header("x-access-apikey", legacyApiKey("web"))
                .body("""{"id":"$localId","password":"password1"}""")
                .retrieve()
                .toEntity(String::class.java)
        assertEquals(200, login.statusCode.value())
        return body(login)["token"].asString()
    }

    private fun v1(
        method: HttpMethod,
        uri: String,
        body: String? = null,
        token: String = adminToken,
    ): ResponseEntity<String> {
        val spec =
            client()
                .method(method)
                .uri(uri)
                .header("x-access-apikey", legacyApiKey("web"))
                .header("x-access-token", token)
        body?.let { spec.body(it) }
        return spec.retrieve().toEntity(String::class.java)
    }

    private fun ok(response: ResponseEntity<String>): JsonNode {
        assertEquals(200, response.statusCode.value(), response.body)
        return body(response)
    }

    private fun assertError(
        status: Int,
        errcode: Long,
        response: ResponseEntity<String>,
    ) {
        assertEquals(status, response.statusCode.value(), response.body)
        assertEquals(errcode, body(response)["errcode"].asLong())
    }

    private fun v1UserId(localId: String): String = ok(v1(HttpMethod.GET, "/v1/users/me", token = v1Login(localId)))["id"].asString()

    @Test
    fun `insert_noti는 푸시 없이 전체 알림을 넣는다`() {
        val response =
            v1(
                HttpMethod.POST,
                "/v1/admin/insert_noti",
                """{"title":"공지","body":"내용","insertFcm":false,"type":0,"dataPayload":{"url_scheme":"snutt://notifications"}}""",
            )
        assertEquals("ok", ok(response)["message"].asString())

        val row = jdbcTemplate.queryForMap("SELECT user_id, title, message, type, deeplink FROM notification")
        assertNull(row["user_id"])
        assertEquals("공지", row["title"])
        assertEquals("내용", row["message"])
        assertEquals("NORMAL", row["type"])
        assertEquals("snutt://notifications", row["deeplink"])
        verify(pushClient, never()).sendTopicMessage(any(), any(), any())
    }

    @Test
    fun `insert_noti는 insertFcm이면 전체 푸시를 보낸다`() {
        ok(v1(HttpMethod.POST, "/v1/admin/insert_noti", """{"title":"t","body":"b","insertFcm":true,"type":1,"dataPayload":{}}"""))

        val messages = argumentCaptor<PushMessage>()
        verify(pushClient, atLeastOnce()).sendTopicMessage(any(), messages.capture(), any())
        assertEquals("t", messages.firstValue.title)
        assertEquals("COURSEBOOK", jdbcTemplate.queryForObject("SELECT type FROM notification", String::class.java))
    }

    @Test
    fun `insert_noti는 v1 사용자 id로 한 사람에게 보내고 없는 사용자면 404`() {
        register("target")
        val targetId = v1UserId("target")

        ok(v1(HttpMethod.POST, "/v1/admin/insert_noti", """{"userId":"$targetId","title":"t","body":"b","insertFcm":true,"type":0}"""))
        val userId = userRepository.findByLocalIdAndActiveTrue("target")!!.id
        assertEquals(userId, jdbcTemplate.queryForObject("SELECT user_id FROM notification", Long::class.java))

        assertError(
            404,
            0x4004,
            v1(
                HttpMethod.POST,
                "/v1/admin/insert_noti",
                """{"userId":"000000000000000000000000","title":"t","body":"b","insertFcm":false}""",
            ),
        )
    }

    private fun insertConfig(
        osType: String,
        minVersion: String?,
        value: String,
        createdAt: Instant,
    ) {
        jdbcTemplate.update(
            "INSERT INTO client_config (name, os_type, min_version, max_version, value, created_at, updated_at) VALUES (?, ?, ?, NULL, ?, ?, ?)",
            "notice",
            osType,
            minVersion,
            value,
            Timestamp.from(createdAt),
            Timestamp.from(createdAt),
        )
    }

    @Test
    fun `configs 조회는 이관된 iOS·Android 두 행을 v1 설정 하나로 묶고 삭제하면 두 행을 함께 지운다`() {
        val migratedAt = Instant.parse("2025-03-01T00:00:00.123Z")
        insertConfig("IOS", "3.0.0", """{"text":"이관"}""", migratedAt)
        insertConfig("ANDROID", "3.1.0", """{"text":"이관"}""", migratedAt)
        ok(
            post(
                "/v2/admin/configs/notice",
                """{"value":{"text":"v2"},"osType":"ios"}""",
                register("v2admin").also { promote("v2admin") },
            ),
        )

        val configs = ok(v1(HttpMethod.GET, "/v1/admin/configs/notice")).toList()
        assertEquals(2, configs.size)
        val (v2Only, migrated) = configs
        assertEquals("v2", v2Only["data"]["text"].asString())
        assertTrue(v2Only.path("minVersion").isMissingNode)
        assertEquals("이관", migrated["data"]["text"].asString())
        assertEquals("3.0.0", migrated["minVersion"]["ios"].asString())
        assertEquals("3.1.0", migrated["minVersion"]["android"].asString())
        assertTrue(migrated.path("maxVersion").isMissingNode)

        assertEquals("ok", ok(v1(HttpMethod.DELETE, "/v1/admin/configs/notice/${migrated["id"].asString()}"))["message"].asString())
        assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM client_config", Int::class.java))
        assertEquals(
            listOf(v2Only["id"].asString()),
            ok(v1(HttpMethod.GET, "/v1/admin/configs/notice")).toList().map { it["id"].asString() },
        )

        assertError(404, 40403, v1(HttpMethod.DELETE, "/v1/admin/configs/notice/${migrated["id"].asString()}"))
        assertError(404, 40403, v1(HttpMethod.DELETE, "/v1/admin/configs/other/${v2Only["id"].asString()}"))
        assertError(404, 40403, v1(HttpMethod.DELETE, "/v1/admin/configs/notice/5f1e2d3c4b5a697887766554"))
    }

    private fun promote(localId: String) {
        userRepository.findByLocalIdAndActiveTrue(localId)!!.let { user ->
            user.isAdmin = true
            userRepository.save(user)
        }
    }

    @Test
    fun `이미지 업로드 URI를 소문자 source로 발급한다`() {
        val issued = listOf(FileUploadUri("https://upload", "gs://snutt-asset/popup-images/a.png", "https://cdn/a.png"))
        whenever(uploadUriIssuer.issue(StorageSource.POPUP, 1)).thenReturn(issued)

        val uris = ok(v1(HttpMethod.POST, "/v1/admin/images/popup/upload-uris"))
        assertEquals("https://upload", uris[0]["uploadUri"].asString())
        assertEquals("gs://snutt-asset/popup-images/a.png", uris[0]["fileOriginUri"].asString())
        assertEquals("https://cdn/a.png", uris[0]["fileUri"].asString())

        assertError(400, 40001, v1(HttpMethod.POST, "/v1/admin/images/unknown/upload-uris"))
        assertError(400, 40015, v1(HttpMethod.POST, "/v1/admin/images/popup/upload-uris?count=11"))
    }

    @Test
    fun `팝업을 만들고 지운다`() {
        val created =
            ok(
                v1(
                    HttpMethod.POST,
                    "/v1/admin/popups",
                    """{"key":"welcome","imageOriginUri":"https://cdn.example.com/welcome.png","hiddenDays":3}""",
                ),
            )
        assertEquals(24, created["id"].asString().length)
        assertEquals("welcome", created["key"].asString())
        assertEquals("https://cdn.example.com/welcome.png", created["imageUri"].asString())
        assertEquals("https://cdn.example.com/welcome.png", created["image_url"].asString())
        assertEquals(3, created["hiddenDays"].asInt())
        assertEquals(3, created["hidden_days"].asInt())

        val listed = ok(v1(HttpMethod.GET, "/v1/popups"))["content"]
        assertEquals(created["id"].asString(), listed[0]["id"].asString())

        assertError(
            409,
            40906,
            v1(HttpMethod.POST, "/v1/admin/popups", """{"key":"welcome","imageOriginUri":"https://cdn.example.com/other.png"}"""),
        )

        assertEquals("ok", ok(v1(HttpMethod.DELETE, "/v1/admin/popups/${created["id"].asString()}"))["message"].asString())
        assertEquals(0, ok(v1(HttpMethod.GET, "/v1/popups"))["content"].size())
        ok(v1(HttpMethod.DELETE, "/v1/admin/popups/${created["id"].asString()}"))
        ok(v1(HttpMethod.DELETE, "/v1/admin/popups/not-an-object-id"))
    }

    @Test
    fun `일기장 수업 유형을 추가하고 끈다`() {
        assertEquals("ok", ok(v1(HttpMethod.POST, "/v1/admin/diary/dailyClassTypes?name=퀴즈"))["message"].asString())
        val added = ok(v1(HttpMethod.GET, "/v1/admin/diary/dailyClassTypes")).single()
        assertEquals("퀴즈", added["name"].asString())
        assertTrue(added["active"].asBoolean())

        assertEquals("ok", ok(v1(HttpMethod.DELETE, "/v1/admin/diary/dailyClassTypes?name=퀴즈"))["message"].asString())
        val disabled = ok(v1(HttpMethod.GET, "/v1/admin/diary/dailyClassTypes")).single()
        assertEquals(added["id"].asString(), disabled["id"].asString())
        assertFalse(disabled["active"].asBoolean())

        ok(v1(HttpMethod.POST, "/v1/admin/diary/dailyClassTypes?name=퀴즈"))
        assertTrue(ok(v1(HttpMethod.GET, "/v1/admin/diary/dailyClassTypes")).single()["active"].asBoolean())
    }

    @Test
    fun `일기장 질문을 추가해 v1 모양으로 조회하고 지운다`() {
        ok(v1(HttpMethod.POST, "/v1/admin/diary/dailyClassTypes?name=퀴즈"))
        ok(v1(HttpMethod.POST, "/v1/admin/diary/dailyClassTypes?name=실습"))
        val typeIds = ok(v1(HttpMethod.GET, "/v1/admin/diary/dailyClassTypes")).associate { it["name"].asString() to it["id"].asString() }

        val request =
            """{"question":"어땠나요?","shortQuestion":"어땠나","answers":["좋음","나쁨"],"shortAnswers":["좋","나"],""" +
                """"targetDailyClassTypes":["퀴즈"],"active":true}"""
        assertEquals("ok", ok(v1(HttpMethod.POST, "/v1/admin/diary/questions", request))["message"].asString())

        val question = ok(v1(HttpMethod.GET, "/v1/admin/diary/questions")).single()
        assertEquals(24, question["id"].asString().length)
        assertEquals("어땠나요?", question["question"].asString())
        assertEquals("어땠나", question["shortQuestion"].asString())
        assertEquals(listOf("좋음", "나쁨"), question["answers"].toList().map { it.asString() })
        assertEquals(listOf("좋", "나"), question["shortAnswers"].toList().map { it.asString() })
        assertEquals(listOf(typeIds["퀴즈"]), question["targetDailyClassTypeIds"].toList().map { it.asString() })
        assertTrue(question["active"].asBoolean())

        assertError(404, 40412, v1(HttpMethod.POST, "/v1/admin/diary/questions", request.replace("[\"퀴즈\"]", "[\"없는유형\"]")))
        assertError(400, 40026, v1(HttpMethod.POST, "/v1/admin/diary/questions", request.replace("[\"좋\",\"나\"]", "[\"좋\"]")))

        assertEquals("ok", ok(v1(HttpMethod.DELETE, "/v1/admin/diary/questions/${question["id"].asString()}"))["message"].asString())
        assertEquals(0, ok(v1(HttpMethod.GET, "/v1/admin/diary/questions")).size())
        ok(v1(HttpMethod.DELETE, "/v1/admin/diary/questions/000000000000000000000000"))
    }

    @Test
    fun `쓰기 경로는 어드민만 쓸 수 있고 admin 별칭으로도 받는다`() {
        register("normal")
        val userToken = v1Login("normal")
        listOf(
            HttpMethod.POST to "/v1/admin/insert_noti",
            HttpMethod.GET to "/v1/admin/configs/notice",
            HttpMethod.DELETE to "/v1/admin/configs/notice/1",
            HttpMethod.POST to "/v1/admin/images/popup/upload-uris",
            HttpMethod.POST to "/v1/admin/popups",
            HttpMethod.DELETE to "/v1/admin/popups/000000000000000000000000",
            HttpMethod.POST to "/v1/admin/diary/questions",
            HttpMethod.DELETE to "/v1/admin/diary/questions/000000000000000000000000",
            HttpMethod.POST to "/v1/admin/diary/dailyClassTypes?name=x",
            HttpMethod.DELETE to "/v1/admin/diary/dailyClassTypes?name=x",
        ).forEach { (method, uri) ->
            assertError(403, 0x2003, v1(method, uri, "{}", token = userToken))
        }
        assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM diary_daily_class_type", Int::class.java))

        ok(v1(HttpMethod.POST, "/admin/diary/dailyClassTypes?name=퀴즈"))
        assertEquals("퀴즈", ok(v1(HttpMethod.GET, "/admin/diary/dailyClassTypes")).single()["name"].asString())
    }
}

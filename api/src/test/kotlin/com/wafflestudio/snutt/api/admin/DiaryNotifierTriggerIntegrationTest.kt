package com.wafflestudio.snutt.api.admin

import com.wafflestudio.snutt.api.AbstractApiIntegrationTest
import com.wafflestudio.snutt.api.testutil.legacyApiKey
import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.domain.coursebook.model.Coursebook
import com.wafflestudio.snutt.core.domain.coursebook.repository.CoursebookRepository
import com.wafflestudio.snutt.core.domain.user.repository.UserRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.core.env.ConfigurableEnvironment
import org.springframework.http.ResponseEntity

class DiaryNotifierTriggerIntegrationTest : AbstractApiIntegrationTest() {
    @Autowired
    lateinit var userRepository: UserRepository

    @Autowired
    lateinit var coursebookRepository: CoursebookRepository

    @Autowired
    lateinit var environment: ConfigurableEnvironment

    private lateinit var adminToken: String

    @BeforeEach
    fun seed() {
        coursebookRepository.save(Coursebook(year = 2026, semester = Semester.AUTUMN))
        adminToken = register("diaryadmin")
        userRepository.findByLocalIdAndActiveTrue("diaryadmin")!!.let { user ->
            user.isAdmin = true
            userRepository.save(user)
        }
    }

    private fun v1Trigger(prefix: String): ResponseEntity<String> {
        val login =
            client()
                .post()
                .uri("/v1/auth/login_local")
                .header("x-access-apikey", legacyApiKey())
                .body("""{"id":"diaryadmin","password":"password1"}""")
                .retrieve()
                .toEntity(String::class.java)
        return client()
            .post()
            .uri("$prefix/diary/notifier/trigger")
            .header("x-access-apikey", legacyApiKey())
            .header("x-access-token", body(login)["token"].asString())
            .retrieve()
            .toEntity(String::class.java)
    }

    private fun <T> withProdProfile(block: () -> T): T {
        val original = environment.activeProfiles
        environment.setActiveProfiles(*original, "prod")
        try {
            return block()
        } finally {
            environment.setActiveProfiles(*original)
        }
    }

    @Test
    fun `어드민이 일기장 알림을 수동으로 보낸다`() {
        assertEquals(200, post("/v2/admin/diary/notifier/trigger", token = adminToken).statusCode.value())
        listOf("/v1/admin", "/admin").forEach { prefix ->
            val response = v1Trigger(prefix)
            assertEquals(200, response.statusCode.value(), response.body)
            assertEquals("ok", body(response)["message"].asString())
        }
    }

    @Test
    fun `prod에서는 수동 트리거를 막는다`() {
        val v2 = withProdProfile { post("/v2/admin/diary/notifier/trigger", token = adminToken) }
        assertEquals(403, v2.statusCode.value(), v2.body)

        val v1 = withProdProfile { v1Trigger("/v1/admin") }
        assertEquals(403, v1.statusCode.value(), v1.body)
        val error = body(v1)
        assertEquals(40300, error["errcode"].asLong())
        assertEquals("프로덕션 환경에서는 사용할 수 없는 기능입니다", error["message"].asString())
        assertEquals("요청 실패", error["title"].asString())
    }
}

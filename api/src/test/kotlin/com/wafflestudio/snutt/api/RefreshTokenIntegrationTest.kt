package com.wafflestudio.snutt.api

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.JdbcTemplate
import java.security.MessageDigest
import java.sql.Timestamp
import java.util.HexFormat
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

class RefreshTokenIntegrationTest : AbstractApiIntegrationTest() {
    @Autowired
    lateinit var jdbc: JdbcTemplate

    private data class Tokens(
        val access: String,
        val refresh: String,
    )

    private fun tokensOf(response: ResponseEntity<String>): Tokens {
        assertEquals(200, response.statusCode.value())
        return body(response).let { Tokens(it["accessToken"].asString(), it["refreshToken"].asString()) }
    }

    private fun signUp(localId: String = "testuser1"): Tokens =
        tokensOf(post("/v2/auth/register", """{"localId":"$localId","password":"password1","email":"$localId@snu.ac.kr"}"""))

    private fun login(localId: String = "testuser1"): Tokens =
        tokensOf(post("/v2/auth/login", """{"localId":"$localId","password":"password1"}"""))

    private fun requestRefresh(refreshToken: String) = post("/v2/auth/refresh", """{"refreshToken":"$refreshToken"}""")

    private fun refresh(refreshToken: String): Tokens = tokensOf(requestRefresh(refreshToken))

    private fun logout(refreshToken: String) {
        assertEquals(200, post("/v2/auth/logout", """{"refreshToken":"$refreshToken"}""").statusCode.value())
    }

    private fun useAccessToken(tokens: Tokens) {
        assertEquals(200, get("/v2/users/me", token = tokens.access).statusCode.value())
    }

    private fun assertRejected(refreshToken: String) {
        assertEquals(401, requestRefresh(refreshToken).statusCode.value())
    }

    private fun sha256Hex(value: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))

    private fun <T> concurrently(actions: List<() -> T>): List<T> =
        Executors.newVirtualThreadPerTaskExecutor().use { executor ->
            val start = CountDownLatch(1)
            val futures =
                actions.map { action ->
                    executor.submit(
                        Callable {
                            start.await()
                            action()
                        },
                    )
                }
            start.countDown()
            futures.map { it.get() }
        }

    @Test
    fun `응답이 거듭 유실돼도 이전 토큰으로 같은 refresh 토큰을 받아 복구한다`() {
        val old = signUp()
        val lost = refresh(old.refresh)
        val lostAgain = refresh(old.refresh)
        val received = refresh(old.refresh)

        assertNotEquals(old.refresh, received.refresh)
        assertEquals(lost.refresh, received.refresh)
        assertEquals(lostAgain.refresh, received.refresh)

        useAccessToken(received)
        assertRejected(old.refresh)
        refresh(received.refresh)
    }

    @Test
    fun `유실된 응답의 access 토큰이 쓰여도 마지막에 받은 refresh 토큰은 유효하다`() {
        val old = signUp()
        val first = refresh(old.refresh)
        val second = refresh(old.refresh)

        useAccessToken(first)
        useAccessToken(second)
        refresh(second.refresh)
    }

    @Test
    fun `이전 access 토큰이나 Public API 호출로는 이전 refresh 토큰이 무효화되지 않는다`() {
        val old = signUp()
        val renewed = refresh(old.refresh)

        useAccessToken(old)
        post("/v2/auth/logout", """{"refreshToken":"unknown"}""", token = renewed.access)

        assertEquals(renewed.refresh, refresh(old.refresh).refresh)
    }

    @Test
    fun `새 access 토큰을 쓰지 않고 새 refresh 토큰으로 갱신해도 이전 토큰은 무효화된다`() {
        val old = signUp()
        val second = refresh(old.refresh)
        val third = refresh(second.refresh)

        assertRejected(old.refresh)
        assertEquals(third.refresh, refresh(second.refresh).refresh)
    }

    @Test
    fun `지난 세대의 access 토큰은 다음 갱신을 확정하지 않는다`() {
        val second = refresh(signUp().refresh)
        val third = refresh(second.refresh)

        useAccessToken(second)

        assertEquals(third.refresh, refresh(second.refresh).refresh)
    }

    @Test
    fun `여러 번 이어서 갱신해도 직전 토큰만 무효화된다`() {
        var current = signUp()
        repeat(3) {
            val next = refresh(current.refresh)
            useAccessToken(next)
            assertRejected(current.refresh)
            current = next
        }
    }

    @Test
    fun `같은 토큰으로 동시에 갱신하면 모두 같은 refresh 토큰을 받는다`() {
        val old = signUp()
        val results = concurrently(List(8) { { refresh(old.refresh) } })

        assertEquals(1, results.map { it.refresh }.distinct().size)
        concurrently(results.map { { useAccessToken(it) } })
        assertRejected(old.refresh)
        refresh(results.first().refresh)
    }

    @Test
    fun `갱신과 확정이 겹쳐도 새 refresh 토큰은 유효하다`() {
        repeat(5) { round ->
            val old = signUp("racer$round")
            val renewed = refresh(old.refresh)
            val retries =
                concurrently(
                    List(4) { { requestRefresh(old.refresh).also { useAccessToken(renewed) } } },
                )

            retries.forEach { response ->
                assertTrue(response.statusCode.value() in setOf(200, 401))
                if (response.statusCode.value() == 200) assertEquals(renewed.refresh, tokensOf(response).refresh)
            }
            assertRejected(old.refresh)
            refresh(renewed.refresh)
        }
    }

    @Test
    fun `갱신과 로그아웃이 겹쳐도 세션이 되살아나지 않는다`() {
        repeat(5) { round ->
            val old = signUp("leaver$round")
            val renewed = refresh(old.refresh)
            val statuses =
                concurrently(
                    listOf(
                        { requestRefresh(old.refresh).statusCode.value() },
                        { requestRefresh(old.refresh).statusCode.value() },
                        {
                            logout(old.refresh)
                            200
                        },
                    ),
                )

            assertTrue(statuses.all { it == 200 || it == 401 })
            assertRejected(old.refresh)
            assertRejected(renewed.refresh)
        }
    }

    @Test
    fun `다른 로그인 세션의 토큰에는 영향을 주지 않는다`() {
        val phone = signUp()
        val tablet = login()
        val pendingTablet = refresh(tablet.refresh)

        val renewedPhone = refresh(phone.refresh)
        useAccessToken(renewedPhone)
        assertEquals(pendingTablet.refresh, refresh(tablet.refresh).refresh)

        logout(renewedPhone.refresh)
        assertEquals(pendingTablet.refresh, refresh(tablet.refresh).refresh)
    }

    @Test
    fun `이전 토큰과 새 토큰 어느 쪽으로 로그아웃해도 둘 다 무효화된다`() {
        val first = signUp()
        val renewedFirst = refresh(first.refresh)
        logout(first.refresh)
        assertRejected(first.refresh)
        assertRejected(renewedFirst.refresh)

        val second = login()
        val renewedSecond = refresh(second.refresh)
        logout(renewedSecond.refresh)
        assertRejected(second.refresh)
        assertRejected(renewedSecond.refresh)
    }

    @Test
    fun `비밀번호를 바꾸면 확정되지 않은 토큰도 무효화된다`() {
        val old = signUp()
        val renewed = refresh(old.refresh)
        val changed =
            patch("/v2/users/me/password", """{"currentPassword":"password1","newPassword":"password2"}""", token = old.access)
        assertEquals(200, changed.statusCode.value())

        assertRejected(old.refresh)
        assertRejected(renewed.refresh)
    }

    @Test
    fun `다시 갱신해도 이전 토큰의 만료는 늘지 않고 만료되면 새 토큰만 쓸 수 있다`() {
        val old = signUp()
        val expiresAt = { jdbc.queryForObject("SELECT expires_at FROM refresh_token", Timestamp::class.java) }
        val before = expiresAt()
        val renewed = refresh(old.refresh)
        refresh(old.refresh)
        assertEquals(before, expiresAt())

        jdbc.update("UPDATE refresh_token SET expires_at = '2020-01-01'")
        assertRejected(old.refresh)
        refresh(renewed.refresh)
    }

    @Test
    fun `만료된 새 refresh 토큰은 거부된다`() {
        val renewed = refresh(signUp().refresh)
        jdbc.update("UPDATE refresh_token SET pending_expires_at = '2020-01-01'")
        assertRejected(renewed.refresh)
    }

    @Test
    fun `구버전 서버가 현재 토큰을 바꿔 pending 토큰과 짝이 맞지 않으면 새로 발급한다`() {
        val stale = refresh(signUp().refresh)
        jdbc.update("UPDATE refresh_token SET token_hash = ?", sha256Hex("rotated-by-old-server"))

        val renewed = refresh("rotated-by-old-server")

        assertRejected(stale.refresh)
        useAccessToken(renewed)
        refresh(renewed.refresh)
    }
}

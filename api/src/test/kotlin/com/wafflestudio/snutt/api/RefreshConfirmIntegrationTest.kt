package com.wafflestudio.snutt.api

import com.wafflestudio.snutt.core.domain.auth.service.AccessTokenPayload
import com.wafflestudio.snutt.core.domain.auth.service.AccessTokenService
import com.wafflestudio.snutt.core.domain.auth.service.RefreshReceipt
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import tools.jackson.databind.JsonNode
import java.security.MessageDigest
import java.util.HexFormat

class RefreshConfirmIntegrationTest : AbstractApiIntegrationTest() {
    @Autowired
    lateinit var jdbc: JdbcTemplate

    @Autowired
    lateinit var accessTokenService: AccessTokenService

    private fun signUp(): JsonNode =
        body(post("/v2/auth/register", """{"localId":"testuser1","password":"password1","email":"testuser1@snu.ac.kr"}"""))

    private fun refresh(refreshToken: String) = post("/v2/auth/refresh", """{"refreshToken":"$refreshToken"}""")

    private fun insertPendingToken(token: String) {
        val hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.toByteArray()))
        jdbc.update(
            "UPDATE refresh_token SET pending_token_hash = ?, pending_salt = 'salt', pending_expires_at = '2100-01-01'",
            hash,
        )
    }

    @Test
    fun `갱신으로 받은 access 토큰이 쓰이면 pending 토큰을 확정한다`() {
        val registered = signUp()
        insertPendingToken("pending-token")
        val receipt = RefreshReceipt(jdbc.queryForObject("SELECT id FROM refresh_token", Long::class.java)!!, generation = 1)
        val accessToken = accessTokenService.issue(AccessTokenPayload(registered["userId"].asString().toLong(), 0, receipt))

        assertEquals(200, get("/v2/users/me", token = accessToken).statusCode.value())

        assertEquals(401, refresh(registered["refreshToken"].asString()).statusCode.value())
        assertEquals(200, refresh("pending-token").statusCode.value())
    }
}

package com.wafflestudio.snutt.core.domain.auth.service

import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import io.jsonwebtoken.Claims
import io.jsonwebtoken.ExpiredJwtException
import io.jsonwebtoken.Jwts
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import java.time.Duration
import java.time.Instant
import java.util.Date

/** 갱신으로 발급한 access token이 어느 로그인 세션의 몇 번째 refresh token과 함께 나갔는지 가리킨다. */
data class RefreshReceipt(
    val refreshTokenId: Long,
    val generation: Int,
)

data class AccessTokenPayload(
    val userId: Long,
    val tokenVersion: Int,
    val refreshReceipt: RefreshReceipt? = null,
)

@Service
class AccessTokenService(
    private val es256Keys: Es256Keys,
    @param:Value("\${snutt.auth.jwt.access-token-ttl}") private val accessTokenTtl: Duration,
) {
    companion object {
        private const val ISSUER = "snutt"
        private const val TYPE_CLAIM = "typ"
        private const val TOKEN_TYPE = "access"
        private const val TOKEN_VERSION_CLAIM = "ver"
        private const val REFRESH_TOKEN_ID_CLAIM = "sid"
        private const val REFRESH_GENERATION_CLAIM = "gen"
    }

    fun issue(payload: AccessTokenPayload): String {
        val now = Instant.now()
        val receipt = payload.refreshReceipt
        return Jwts
            .builder()
            .issuer(ISSUER)
            .subject(payload.userId.toString())
            .claim(TYPE_CLAIM, TOKEN_TYPE)
            .claim(TOKEN_VERSION_CLAIM, payload.tokenVersion)
            .claim(REFRESH_TOKEN_ID_CLAIM, receipt?.refreshTokenId)
            .claim(REFRESH_GENERATION_CLAIM, receipt?.generation)
            .issuedAt(Date.from(now))
            .expiration(Date.from(now + accessTokenTtl))
            .signWith(es256Keys.privateKey, Jwts.SIG.ES256)
            .compact()
    }

    fun verify(token: String): AccessTokenPayload {
        val claims: Claims =
            try {
                Jwts
                    .parser()
                    .verifyWith(es256Keys.publicKey)
                    .requireIssuer(ISSUER)
                    .require(TYPE_CLAIM, TOKEN_TYPE)
                    .build()
                    .parseSignedClaims(token)
                    .payload
            } catch (e: ExpiredJwtException) {
                throw SnuttException(ErrorType.EXPIRED_ACCESS_TOKEN)
            } catch (e: Exception) {
                throw SnuttException(ErrorType.INVALID_ACCESS_TOKEN)
            }
        return AccessTokenPayload(
            userId = claims.subject?.toLongOrNull() ?: throw SnuttException(ErrorType.INVALID_ACCESS_TOKEN),
            tokenVersion =
                claims.get(TOKEN_VERSION_CLAIM, Int::class.javaObjectType)
                    ?: throw SnuttException(ErrorType.INVALID_ACCESS_TOKEN),
            refreshReceipt = refreshReceiptOf(claims),
        )
    }

    private fun refreshReceiptOf(claims: Claims): RefreshReceipt? {
        val refreshTokenId = (claims[REFRESH_TOKEN_ID_CLAIM] as? Number)?.toLong() ?: return null
        val generation = (claims[REFRESH_GENERATION_CLAIM] as? Number)?.toInt() ?: return null
        return RefreshReceipt(refreshTokenId = refreshTokenId, generation = generation)
    }
}

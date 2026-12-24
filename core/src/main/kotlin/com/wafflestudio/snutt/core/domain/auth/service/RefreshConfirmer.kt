package com.wafflestudio.snutt.core.domain.auth.service

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration

@Component
class RefreshConfirmer(
    private val authService: AuthService,
    transactionManager: PlatformTransactionManager,
    @Value("\${snutt.auth.jwt.access-token-ttl}") accessTokenTtl: Duration,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val newTransaction =
        TransactionTemplate(transactionManager).apply {
            propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
        }

    // access token이 만료되면 다시 조회할 일이 없으므로 그 수명만큼만 들고 있는다.
    private val confirmed: Cache<RefreshReceipt, Boolean> =
        Caffeine
            .newBuilder()
            .maximumSize(MAX_CONFIRMED_SIZE)
            .expireAfterWrite(accessTokenTtl)
            .build()

    /** 실패해도 이전 refresh token이 잠시 더 유효할 뿐이므로 요청은 막지 않고, 캐시에 남기지 않아 다음 요청에서 다시 시도한다. */
    fun confirm(receipt: RefreshReceipt) {
        if (confirmed.getIfPresent(receipt) != null) return
        try {
            newTransaction.executeWithoutResult { authService.confirmRefresh(receipt) }
        } catch (e: Exception) {
            log.error("refresh token 확정 실패: refreshTokenId={}", receipt.refreshTokenId, e)
            return
        }
        // 새 트랜잭션이 커밋된 뒤에만 여기에 온다.
        confirmed.put(receipt, true)
    }

    private companion object {
        const val MAX_CONFIRMED_SIZE = 100_000L
    }
}

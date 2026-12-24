package com.wafflestudio.snutt.core.domain.auth.service

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate

@Component
class RefreshConfirmer(
    private val authService: AuthService,
    transactionManager: PlatformTransactionManager,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val newTransaction =
        TransactionTemplate(transactionManager).apply {
            propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
        }

    /** 실패해도 이전 refresh token이 잠시 더 유효할 뿐이므로 요청은 막지 않고, 다음 요청에서 다시 시도한다. */
    fun confirm(receipt: RefreshReceipt) {
        try {
            newTransaction.executeWithoutResult { authService.confirmRefresh(receipt) }
        } catch (e: Exception) {
            log.error("refresh token 확정 실패: refreshTokenId={}", receipt.refreshTokenId, e)
        }
    }
}

package com.wafflestudio.snutt.core.domain.auth

import com.wafflestudio.snutt.core.domain.auth.service.AuthService
import com.wafflestudio.snutt.core.domain.auth.service.RefreshConfirmer
import com.wafflestudio.snutt.core.domain.auth.service.RefreshReceipt
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.dao.QueryTimeoutException
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionSystemException
import org.springframework.transaction.support.SimpleTransactionStatus
import java.time.Duration

class RefreshConfirmerTest {
    private val authService = mock<AuthService>()
    private val transactionManager =
        mock<PlatformTransactionManager>().also { whenever(it.getTransaction(any())).thenReturn(SimpleTransactionStatus()) }
    private val confirmer = RefreshConfirmer(authService, transactionManager, Duration.ofHours(2))
    private val receipt = RefreshReceipt(refreshTokenId = 1, generation = 1)

    @Test
    fun `커밋된 확정은 다시 조회하지 않고 다른 세대는 따로 확정한다`() {
        repeat(3) { confirmer.confirm(receipt) }
        confirmer.confirm(receipt.copy(generation = 2))

        verify(authService, times(1)).confirmRefresh(receipt)
        verify(authService, times(1)).confirmRefresh(receipt.copy(generation = 2))
    }

    @Test
    fun `커밋에 실패하면 요청은 막지 않고 다음 요청에서 다시 확정한다`() {
        doThrow(TransactionSystemException("commit failed")).doNothing().whenever(transactionManager).commit(any())

        repeat(3) { confirmer.confirm(receipt) }

        verify(authService, times(2)).confirmRefresh(receipt)
    }

    @Test
    fun `확정 중 DB 오류가 나면 요청은 막지 않고 다음 요청에서 다시 확정한다`() {
        doThrow(QueryTimeoutException("timeout")).doNothing().whenever(authService).confirmRefresh(receipt)

        repeat(3) { confirmer.confirm(receipt) }

        verify(authService, times(2)).confirmRefresh(receipt)
    }
}

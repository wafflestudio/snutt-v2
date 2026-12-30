package com.wafflestudio.snutt.core.domain.auth.repository

import com.wafflestudio.snutt.core.domain.auth.model.RefreshToken
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query

interface RefreshTokenRepository : JpaRepository<RefreshToken, Long> {
    @Query("SELECT t.id FROM RefreshToken t WHERE t.tokenHash = :tokenHash OR t.pendingTokenHash = :tokenHash")
    fun findIdByCurrentOrPendingTokenHash(tokenHash: String): Long?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun findForUpdateById(id: Long): RefreshToken?

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM RefreshToken t WHERE t.user.id = :userId")
    fun deleteAllByUserId(userId: Long): Int
}

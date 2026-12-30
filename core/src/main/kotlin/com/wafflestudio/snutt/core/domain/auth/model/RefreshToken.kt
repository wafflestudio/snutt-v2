package com.wafflestudio.snutt.core.domain.auth.model

import com.wafflestudio.snutt.core.common.model.BaseEntity
import com.wafflestudio.snutt.core.domain.user.model.User
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.ManyToOne
import java.time.Instant

@Entity
class RefreshToken(
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    val user: User,
    @Column(nullable = false, columnDefinition = "char(64)")
    var tokenHash: String,
    var expiresAt: Instant,
    var generation: Int = 0,
    @Column(columnDefinition = "char(64)")
    var pendingTokenHash: String? = null,
    @Column(columnDefinition = "char(64)")
    var pendingSalt: String? = null,
    var pendingExpiresAt: Instant? = null,
) : BaseEntity() {
    /** 클라이언트가 받은 것이 확인된 pending 토큰을 현재 토큰으로 올린다. 이전 토큰은 이때 무효가 된다. */
    fun confirmPending() {
        tokenHash = pendingTokenHash ?: return
        expiresAt = pendingExpiresAt!!
        generation += 1
        pendingTokenHash = null
        pendingSalt = null
        pendingExpiresAt = null
    }
}

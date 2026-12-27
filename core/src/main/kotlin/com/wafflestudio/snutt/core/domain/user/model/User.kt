package com.wafflestudio.snutt.core.domain.user.model

import com.wafflestudio.snutt.core.common.compat.V1Entity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import org.hibernate.annotations.DynamicUpdate
import java.time.Instant

data class Nickname(
    val name: String,
    val tag: String,
)

@Entity
@DynamicUpdate
@Table(name = "`user`")
class User(
    var email: String? = null,
    var isEmailVerified: Boolean = false,
    var nickname: String,
    @Column(nullable = false, length = 4)
    var nicknameTag: String,
    var localId: String? = null,
    var localPw: String? = null,
    var active: Boolean = true,
    var isAdmin: Boolean = false,
    var tokenVersion: Int = 0,
    var lastLoginAt: Instant = Instant.now(),
    var notificationCheckedAt: Instant = Instant.now(),
) : V1Entity()

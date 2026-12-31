package com.wafflestudio.snutt.core.domain.device.repository

import com.wafflestudio.snutt.core.common.client.Language
import com.wafflestudio.snutt.core.domain.device.model.UserDevice
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query

data class PushTarget(
    val userId: Long,
    val fcmRegistrationId: String,
    val language: Language,
    val osType: String? = null,
    val appVersion: String? = null,
)

interface UserDeviceRepository : JpaRepository<UserDevice, Long> {
    fun findAllByUserIdInAndIsDeletedFalse(userIds: Collection<Long>): List<UserDevice>

    @Query(
        "SELECT new com.wafflestudio.snutt.core.domain.device.repository.PushTarget(" +
            "d.user.id, d.fcmRegistrationId, d.language, d.osType, d.appVersion) " +
            "FROM UserDevice d WHERE d.user.id IN :userIds AND d.isDeleted = false",
    )
    fun findPushTargets(userIds: Collection<Long>): List<PushTarget>

    fun findByUserIdAndDeviceIdAndIsDeletedFalse(
        userId: Long,
        deviceId: String,
    ): UserDevice?

    @Modifying(flushAutomatically = true)
    @Query(
        "UPDATE UserDevice d SET d.isDeleted = true, d.updatedAt = instant " +
            "WHERE d.user.id = :userId AND d.fcmRegistrationId = :registrationId AND d.isDeleted = false",
    )
    fun unregister(
        userId: Long,
        registrationId: String,
    ): Int

    fun findByFcmRegistrationIdAndIsDeletedFalse(fcmRegistrationId: String): UserDevice?

    @Modifying
    @Query(
        "UPDATE UserDevice d SET d.isDeleted = true " +
            "WHERE d.fcmRegistrationId IN :registrationIds AND d.isDeleted = false",
    )
    fun markDeletedByFcmRegistrationIds(registrationIds: Collection<String>)
}

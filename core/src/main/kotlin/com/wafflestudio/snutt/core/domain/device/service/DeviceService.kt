package com.wafflestudio.snutt.core.domain.device.service

import com.wafflestudio.snutt.core.common.client.ClientInfo
import com.wafflestudio.snutt.core.common.client.Language
import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.core.common.push.PushClient
import com.wafflestudio.snutt.core.common.transaction.afterCommitAsync
import com.wafflestudio.snutt.core.domain.device.model.UserDevice
import com.wafflestudio.snutt.core.domain.device.repository.UserDeviceRepository
import com.wafflestudio.snutt.core.domain.user.repository.UserRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Service
class DeviceService(
    private val userDeviceRepository: UserDeviceRepository,
    private val userRepository: UserRepository,
    private val pushClient: PushClient,
) {
    @Transactional
    fun addRegistrationId(
        userId: Long,
        registrationId: String,
        clientInfo: ClientInfo,
    ) {
        if (registrationId.isBlank() || registrationId.length > 512 || clientInfo.deviceId.orEmpty().length > 128) {
            throw SnuttException(ErrorType.INVALID_PARAMETER)
        }
        val user = userRepository.findForUpdateByIdAndActiveTrue(userId) ?: throw SnuttException(ErrorType.USER_NOT_FOUND)
        val deviceByRegistrationId = userDeviceRepository.findByFcmRegistrationIdAndIsDeletedFalse(registrationId)
        val deviceByDeviceId =
            clientInfo.deviceId?.let { userDeviceRepository.findByUserIdAndDeviceIdAndIsDeletedFalse(userId, it) }
        val replacedRegistrationId = deviceByDeviceId?.fcmRegistrationId?.takeIf { it != registrationId }
        val device =
            if (deviceByRegistrationId?.user?.id == userId) {
                if (deviceByDeviceId != null && deviceByDeviceId.id != deviceByRegistrationId.id) {
                    deviceByDeviceId.isDeleted = true
                    userDeviceRepository.flush()
                }
                deviceByRegistrationId
            } else {
                if (deviceByRegistrationId != null) {
                    deviceByRegistrationId.isDeleted = true
                    userDeviceRepository.flush()
                }
                deviceByDeviceId ?: UserDevice(user = user, fcmRegistrationId = registrationId)
            }
        device.fcmRegistrationId = registrationId
        device.osType = clientInfo.osType.value
        device.osVersion = clientInfo.osVersion?.truncate(32)
        device.deviceId = clientInfo.deviceId
        device.deviceModel = clientInfo.deviceModel?.truncate(64)
        device.appType = clientInfo.appType?.truncate(16)
        device.appVersion = clientInfo.appVersion?.truncate(32)
        device.language = clientInfo.language
        userDeviceRepository.save(device)
        replacedRegistrationId?.let { syncTopicAfterCommit(it, null) }
        syncTopicAfterCommit(registrationId, device.language)
    }

    private fun String.truncate(maxLength: Int): String =
        if (codePointCount(0, length) <= maxLength) this else substring(0, offsetByCodePoints(0, maxLength))

    @Transactional
    fun removeRegistrationId(
        userId: Long,
        registrationId: String,
    ) {
        if (userDeviceRepository.unregister(userId, registrationId) > 0) syncTopicAfterCommit(registrationId, null)
    }

    @Transactional
    fun removeAllByUserId(userId: Long) {
        userDeviceRepository.findAllByUserIdInAndIsDeletedFalse(listOf(userId)).forEach { device ->
            device.isDeleted = true
            syncTopicAfterCommit(device.fcmRegistrationId, null)
        }
    }

    private fun syncTopicAfterCommit(
        registrationId: String,
        language: Language?,
    ) {
        afterCommitAsync {
            var target = language
            do {
                val requested = target
                pushClient.syncGlobalTopic(registrationId, requested)
                // FCM 호출 중 토큰이 다른 언어로 등록되거나 해제될 수 있다.
                target = userDeviceRepository.findByFcmRegistrationIdAndIsDeletedFalse(registrationId)?.language
            } while (target != requested)
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun markDeletedByRegistrationIds(registrationIds: Collection<String>) {
        if (registrationIds.isEmpty()) return
        userDeviceRepository.markDeletedByFcmRegistrationIds(registrationIds)
    }
}

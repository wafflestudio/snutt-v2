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
        device.osVersion = clientInfo.osVersion
        device.deviceId = clientInfo.deviceId
        device.deviceModel = clientInfo.deviceModel
        device.appType = clientInfo.appType
        device.appVersion = clientInfo.appVersion
        device.language = clientInfo.language
        userDeviceRepository.save(device)
        replacedRegistrationId?.let { syncTopicAfterCommit(it, null) }
        syncTopicAfterCommit(registrationId, device.language)
    }

    @Transactional
    fun removeRegistrationId(
        userId: Long,
        registrationId: String,
    ) {
        userRepository.findForUpdateById(userId)
        val device =
            userDeviceRepository.findByUserIdAndFcmRegistrationIdAndIsDeletedFalse(userId, registrationId)
                ?: return
        device.isDeleted = true
        syncTopicAfterCommit(registrationId, null)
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

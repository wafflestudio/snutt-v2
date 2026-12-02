package com.wafflestudio.snutt.core.domain.notification.service

import com.wafflestudio.snutt.core.common.client.Language
import com.wafflestudio.snutt.core.common.push.DevicePush
import com.wafflestudio.snutt.core.common.push.DevicePushRewriter
import com.wafflestudio.snutt.core.common.push.LocalizedPushMessage
import com.wafflestudio.snutt.core.common.push.PushClient
import com.wafflestudio.snutt.core.common.push.TargetedPushMessage
import com.wafflestudio.snutt.core.common.push.globalTopicOf
import com.wafflestudio.snutt.core.common.transaction.afterCommit
import com.wafflestudio.snutt.core.domain.device.repository.UserDeviceRepository
import com.wafflestudio.snutt.core.domain.device.service.DeviceService
import com.wafflestudio.snutt.core.domain.notification.model.NotificationType
import com.wafflestudio.snutt.core.domain.notification.model.toNotification
import com.wafflestudio.snutt.core.domain.notification.repository.NotificationRepository
import com.wafflestudio.snutt.core.domain.pushpreference.model.PushPreferenceType
import com.wafflestudio.snutt.core.domain.pushpreference.repository.PushPreferenceRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

data class TargetedNotificationPush(
    val userIds: Collection<Long>,
    val message: LocalizedPushMessage,
)

@Service
class PushService(
    private val pushClient: PushClient,
    private val userDeviceRepository: UserDeviceRepository,
    private val deviceService: DeviceService,
    private val pushPreferenceRepository: PushPreferenceRepository,
    private val notificationRepository: NotificationRepository,
    private val devicePushRewriter: DevicePushRewriter? = null,
) {
    fun sendTargetedPushes(
        messagesByUserId: Map<Long, LocalizedPushMessage>,
        preferenceType: PushPreferenceType,
    ) {
        deliver(resolveMessages(messagesByUserId, preferenceType))
    }

    fun sendGlobalPushAndNotification(
        message: LocalizedPushMessage,
        type: NotificationType,
    ) {
        notificationRepository.save(message.toNotification(userId = null, type = type))
        Language.entries.forEach { language -> pushClient.sendTopicMessage(globalTopicOf(language), message.of(language)) }
    }

    @Transactional
    fun sendPushAndNotification(
        userIds: Collection<Long>,
        message: LocalizedPushMessage,
        type: NotificationType,
        preferenceType: PushPreferenceType,
    ) {
        if (userIds.isEmpty()) return
        sendBatchPushAndNotification(listOf(TargetedNotificationPush(userIds, message)), type, preferenceType)
    }

    @Transactional
    fun sendBatchPushAndNotification(
        pushes: List<TargetedNotificationPush>,
        type: NotificationType,
        preferenceType: PushPreferenceType,
    ) {
        val deduplicated =
            pushes.mapNotNull { push ->
                val uniqueUserIds = push.userIds.distinct()
                if (uniqueUserIds.isEmpty()) null else TargetedNotificationPush(uniqueUserIds, push.message)
            }
        if (deduplicated.isEmpty()) return
        val notifications =
            deduplicated.flatMap { push ->
                push.userIds.map { userId -> push.message.toNotification(userId = userId, type = type) }
            }
        notificationRepository.insertAll(notifications)
        val allUserIds = deduplicated.flatMapTo(hashSetOf()) { it.userIds }
        val disabledUserIds = pushPreferenceRepository.findDisabledUserIds(allUserIds, preferenceType).toSet()
        val activeUserIds = allUserIds - disabledUserIds
        if (activeUserIds.isEmpty()) return
        val devicesByUserId = userDeviceRepository.findPushTargets(activeUserIds).groupBy { it.userId }
        val messages =
            deduplicated
                .flatMap { push ->
                    push.userIds
                        .filter { it in activeUserIds }
                        .flatMap { userId -> devicesByUserId[userId].orEmpty() }
                        .map { target -> DevicePush(target, push.message.of(target.language)) }
                }.let(::toTargetedMessages)
        afterCommit { deliver(messages) }
    }

    private fun resolveMessages(
        messagesByUserId: Map<Long, LocalizedPushMessage>,
        preferenceType: PushPreferenceType,
    ): List<TargetedPushMessage> {
        if (messagesByUserId.isEmpty()) return emptyList()
        val disabledUserIds = pushPreferenceRepository.findDisabledUserIds(messagesByUserId.keys, preferenceType).toSet()
        val targets = messagesByUserId.filterKeys { it !in disabledUserIds }
        if (targets.isEmpty()) return emptyList()
        return userDeviceRepository
            .findPushTargets(targets.keys)
            .mapNotNull { target -> targets[target.userId]?.let { DevicePush(target, it.of(target.language)) } }
            .let(::toTargetedMessages)
    }

    private fun toTargetedMessages(pushes: List<DevicePush>): List<TargetedPushMessage> {
        if (pushes.isEmpty()) return emptyList()
        return (devicePushRewriter?.rewrite(pushes) ?: pushes).map { TargetedPushMessage(it.target.fcmRegistrationId, it.message) }
    }

    private fun deliver(messages: List<TargetedPushMessage>) {
        if (messages.isEmpty()) return
        val result = pushClient.sendMessages(messages)
        deviceService.markDeletedByRegistrationIds(result.invalidRegistrationIds)
    }
}

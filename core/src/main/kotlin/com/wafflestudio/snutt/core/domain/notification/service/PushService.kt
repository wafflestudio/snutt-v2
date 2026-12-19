package com.wafflestudio.snutt.core.domain.notification.service

import com.wafflestudio.snutt.core.common.client.Language
import com.wafflestudio.snutt.core.common.push.DevicePush
import com.wafflestudio.snutt.core.common.push.DevicePushRewriter
import com.wafflestudio.snutt.core.common.push.GLOBAL_TOPIC
import com.wafflestudio.snutt.core.common.push.LocalizedPushMessage
import com.wafflestudio.snutt.core.common.push.PushClient
import com.wafflestudio.snutt.core.common.push.TargetedPushMessage
import com.wafflestudio.snutt.core.common.push.globalTopicOf
import com.wafflestudio.snutt.core.common.transaction.afterCommit
import com.wafflestudio.snutt.core.domain.device.repository.UserDeviceRepository
import com.wafflestudio.snutt.core.domain.device.service.DeviceService
import com.wafflestudio.snutt.core.domain.notification.model.NotificationType
import com.wafflestudio.snutt.core.domain.notification.model.PushHistory
import com.wafflestudio.snutt.core.domain.notification.model.toNotification
import com.wafflestudio.snutt.core.domain.notification.repository.NotificationRepository
import com.wafflestudio.snutt.core.domain.pushpreference.model.PushPreferenceType
import com.wafflestudio.snutt.core.domain.pushpreference.repository.PushPreferenceRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class TargetedNotificationPush(
    val userIds: Collection<Long>,
    val message: LocalizedPushMessage,
)

/**
 * @property targetUserCount 푸시 설정 필터 전 대상 유저 수
 * @property sentUserCount 푸시 설정 필터와 기기 유무 필터를 통과해 실제로 발송한 유저 수
 * @property sentTokenCount 실제로 발송한 FCM 토큰 수
 */
data class TargetPushResult(
    val pushId: String,
    val pushType: String,
    val targetUserCount: Int,
    val sentUserCount: Int,
    val sentTokenCount: Int,
)

/**
 * 모든 발송 호출마다 push id를 하나 생성해 FCM data의 `push_id`로 싣고, 발송 결과를 [PushHistoryRecorder]로 기록한다.
 */
@Service
class PushService(
    private val pushClient: PushClient,
    private val userDeviceRepository: UserDeviceRepository,
    private val deviceService: DeviceService,
    private val pushPreferenceRepository: PushPreferenceRepository,
    private val notificationRepository: NotificationRepository,
    private val pushHistoryRecorder: PushHistoryRecorder,
    private val devicePushRewriter: DevicePushRewriter? = null,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun sendTargetedPushes(
        messagesByUserId: Map<Long, LocalizedPushMessage>,
        preferenceType: PushPreferenceType,
    ): TargetPushResult =
        deliver(
            resolveMessages(messagesByUserId, preferenceType),
            preferenceType,
            targetUserCount = messagesByUserId.size,
            title =
                messagesByUserId.values
                    .firstOrNull()
                    ?.title
                    ?.ko
                    .orEmpty(),
        )

    // 언어별 토픽(global, global_en)으로 나눠 보내지만 발송 1회이므로 push id 하나를 공유하고 기록도 global 토픽 1건으로 남긴다
    fun sendGlobalPushAndNotification(
        message: LocalizedPushMessage,
        type: NotificationType,
    ) {
        notificationRepository.save(message.toNotification(userId = null, type = type))
        val sentAt = Instant.now()
        val pushId = generatePushId(GLOBAL_PUSH_TYPE, sentAt)
        Language.entries.forEach { language -> pushClient.sendTopicMessage(globalTopicOf(language), message.of(language), pushId) }
        log.info("푸시 전송: push_id={}, push_type={}, topic={}", pushId, GLOBAL_PUSH_TYPE, GLOBAL_TOPIC)
        record(
            PushHistory(
                pushId = pushId,
                pushType = GLOBAL_PUSH_TYPE,
                sentAt = sentAt,
                targetUserCount = null,
                sentUserCount = null,
                sentTokenCount = null,
                isGlobal = true,
                topic = GLOBAL_TOPIC,
                title = message.title.ko,
            ),
        )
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
        val title =
            deduplicated
                .first()
                .message.title.ko
        val notifications =
            deduplicated.flatMap { push ->
                push.userIds.map { userId -> push.message.toNotification(userId = userId, type = type) }
            }
        notificationRepository.insertAll(notifications)
        val allUserIds = deduplicated.flatMapTo(hashSetOf()) { it.userIds }
        val disabledUserIds = pushPreferenceRepository.findDisabledUserIds(allUserIds, preferenceType).toSet()
        val activeUserIds = allUserIds - disabledUserIds
        val devicesByUserId =
            if (activeUserIds.isEmpty()) emptyMap() else userDeviceRepository.findPushTargets(activeUserIds).groupBy { it.userId }
        val messages =
            deduplicated
                .flatMap { push ->
                    push.userIds
                        .filter { it in activeUserIds }
                        .flatMap { userId -> devicesByUserId[userId].orEmpty() }
                        .map { target -> DevicePush(target, push.message.of(target.language)) }
                }.let(::rewrite)
        afterCommit { deliver(messages, preferenceType, allUserIds.size, title) }
    }

    private fun resolveMessages(
        messagesByUserId: Map<Long, LocalizedPushMessage>,
        preferenceType: PushPreferenceType,
    ): List<DevicePush> {
        if (messagesByUserId.isEmpty()) return emptyList()
        val disabledUserIds = pushPreferenceRepository.findDisabledUserIds(messagesByUserId.keys, preferenceType).toSet()
        val targets = messagesByUserId.filterKeys { it !in disabledUserIds }
        if (targets.isEmpty()) return emptyList()
        return userDeviceRepository
            .findPushTargets(targets.keys)
            .mapNotNull { target -> targets[target.userId]?.let { DevicePush(target, it.of(target.language)) } }
            .let(::rewrite)
    }

    private fun rewrite(pushes: List<DevicePush>): List<DevicePush> {
        if (pushes.isEmpty()) return emptyList()
        return devicePushRewriter?.rewrite(pushes) ?: pushes
    }

    /**
     * 호출 1회 = push id 1개.
     *
     * @param pushes 푸시 설정 필터를 이미 통과한 기기별 메시지
     * @param title 유저별로 제목이 다를 수 있어 기록에는 대표값으로 첫 메시지의 한국어 제목을 남긴다
     */
    private fun deliver(
        pushes: List<DevicePush>,
        preferenceType: PushPreferenceType,
        targetUserCount: Int,
        title: String,
    ): TargetPushResult {
        val sentAt = Instant.now()
        val pushType = preferenceType.name.lowercase()
        val pushId = generatePushId(pushType, sentAt)
        val messages = pushes.map { TargetedPushMessage(it.target.fcmRegistrationId, it.message, pushId) }
        if (messages.isNotEmpty()) {
            val sendResult = pushClient.sendMessages(messages)
            deviceService.markDeletedByRegistrationIds(sendResult.invalidRegistrationIds)
        }

        val result =
            TargetPushResult(
                pushId = pushId,
                pushType = pushType,
                targetUserCount = targetUserCount,
                sentUserCount = pushes.distinctBy { it.target.userId }.size,
                sentTokenCount = messages.size,
            )
        log.info(
            "푸시 전송: push_id={}, push_type={}, target_user_count={}, sent_user_count={}, sent_token_count={}",
            result.pushId,
            result.pushType,
            result.targetUserCount,
            result.sentUserCount,
            result.sentTokenCount,
        )
        record(
            PushHistory(
                pushId = pushId,
                pushType = pushType,
                sentAt = sentAt,
                targetUserCount = result.targetUserCount,
                sentUserCount = result.sentUserCount,
                sentTokenCount = result.sentTokenCount,
                isGlobal = false,
                topic = null,
                title = title,
            ),
        )
        return result
    }

    // 기록 실패가 발송 흐름을 깨지 않도록 막는다
    private fun record(pushHistory: PushHistory) {
        runCatching { pushHistoryRecorder.record(pushHistory) }
            .onFailure { log.warn("푸시 발송 기록 실패 (push_id={})", pushHistory.pushId, it) }
    }

    /**
     * `{push_type}-{yyyyMMdd-HHmmss(Asia/Seoul)}-{6자리 랜덤}` 예: `diary-20261014-190000-k3x9ab`
     */
    private fun generatePushId(
        pushType: String,
        sentAt: Instant,
    ): String {
        val suffix = (1..PUSH_ID_SUFFIX_LENGTH).map { PUSH_ID_SUFFIX_CHARS.random() }.joinToString("")
        return "$pushType-${PUSH_ID_TIME_FORMATTER.format(sentAt)}-$suffix"
    }

    private companion object {
        val PUSH_ID_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.of("Asia/Seoul"))
        val PUSH_ID_SUFFIX_CHARS = ('a'..'z') + ('0'..'9')
        const val PUSH_ID_SUFFIX_LENGTH = 6
        const val GLOBAL_PUSH_TYPE = "global"
    }
}

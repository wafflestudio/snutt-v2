package com.wafflestudio.snutt.core.domain.notification.service

import com.wafflestudio.snutt.core.common.client.Language
import com.wafflestudio.snutt.core.common.client.LocalizedMessage
import com.wafflestudio.snutt.core.common.push.LocalizedPushMessage
import com.wafflestudio.snutt.core.common.push.PushClient
import com.wafflestudio.snutt.core.common.push.PushSendResult
import com.wafflestudio.snutt.core.common.push.TargetedPushMessage
import com.wafflestudio.snutt.core.domain.device.repository.PushTarget
import com.wafflestudio.snutt.core.domain.device.repository.UserDeviceRepository
import com.wafflestudio.snutt.core.domain.device.service.DeviceService
import com.wafflestudio.snutt.core.domain.notification.model.NotificationType
import com.wafflestudio.snutt.core.domain.notification.model.PushHistory
import com.wafflestudio.snutt.core.domain.notification.repository.NotificationRepository
import com.wafflestudio.snutt.core.domain.pushpreference.model.PushPreferenceType
import com.wafflestudio.snutt.core.domain.pushpreference.repository.PushPreferenceRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class PushServiceTest {
    private val pushClient = mock<PushClient> { on { sendMessages(any()) } doReturn PushSendResult() }
    private val userDeviceRepository = mock<UserDeviceRepository>()
    private val deviceService = mock<DeviceService>()
    private val pushPreferenceRepository = mock<PushPreferenceRepository>()
    private val notificationRepository = mock<NotificationRepository>()
    private val pushHistoryRecorder = mock<PushHistoryRecorder>()
    private val pushService =
        PushService(pushClient, userDeviceRepository, deviceService, pushPreferenceRepository, notificationRepository, pushHistoryRecorder)

    private val message =
        LocalizedPushMessage(
            title = LocalizedMessage(ko = "제목", en = "Title"),
            body = LocalizedMessage(ko = "본문", en = "Body"),
        )

    private fun givenUsersWithDisabledAndNoDevice() {
        // 1: 기기 2대, 2: 기기 없음, 3: 푸시 설정 꺼짐
        whenever(pushPreferenceRepository.findDisabledUserIds(any(), eq(PushPreferenceType.DIARY))).thenReturn(listOf(3L))
        whenever(userDeviceRepository.findPushTargets(setOf(1L, 2L)))
            .thenReturn(listOf(PushTarget(1L, "token-a", Language.KO), PushTarget(1L, "token-b", Language.EN)))
    }

    @Test
    fun `대상 발송은 필터 전후 유저 수와 토큰 수를 반환하고 같은 push id로 보내고 기록한다`() {
        givenUsersWithDisabledAndNoDevice()

        val result = pushService.sendTargetedPushes(mapOf(1L to message, 2L to message, 3L to message), PushPreferenceType.DIARY)

        assertThat(result.pushId).matches("diary-\\d{8}-\\d{6}-[a-z0-9]{6}")
        assertThat(result.pushType).isEqualTo("diary")
        assertThat(result.targetUserCount).isEqualTo(3)
        assertThat(result.sentUserCount).isEqualTo(1)
        assertThat(result.sentTokenCount).isEqualTo(2)

        val sent = argumentCaptor<List<TargetedPushMessage>>()
        verify(pushClient).sendMessages(sent.capture())
        assertThat(sent.firstValue.map { it.pushId }).containsOnly(result.pushId)
        assertThat(sent.firstValue.map { it.message.title }).containsExactlyInAnyOrder("제목", "Title")

        val history = argumentCaptor<PushHistory>()
        verify(pushHistoryRecorder).record(history.capture())
        assertThat(history.firstValue)
            .usingRecursiveComparison()
            .ignoringFields("sentAt")
            .isEqualTo(
                PushHistory(
                    pushId = result.pushId,
                    pushType = "diary",
                    sentAt = history.firstValue.sentAt,
                    targetUserCount = 3,
                    sentUserCount = 1,
                    sentTokenCount = 2,
                    isGlobal = false,
                    topic = null,
                    title = "제목",
                ),
            )
    }

    @Test
    fun `기록이 실패해도 발송은 끝까지 진행된다`() {
        givenUsersWithDisabledAndNoDevice()
        doThrow(RuntimeException("bigquery down")).whenever(pushHistoryRecorder).record(any())

        val result = pushService.sendTargetedPushes(mapOf(1L to message, 2L to message, 3L to message), PushPreferenceType.DIARY)

        verify(pushClient).sendMessages(any())
        assertThat(result.sentTokenCount).isEqualTo(2)
    }

    @Test
    fun `전체 발송은 언어별 토픽이 push id 하나를 공유하고 global 토픽 1건으로 기록한다`() {
        pushService.sendGlobalPushAndNotification(message, NotificationType.NORMAL)

        val pushIds = argumentCaptor<String>()
        verify(pushClient).sendTopicMessage(eq("global"), any(), pushIds.capture())
        verify(pushClient).sendTopicMessage(eq("global_en"), any(), pushIds.capture())
        val history = argumentCaptor<PushHistory>()
        verify(pushHistoryRecorder).record(history.capture())
        assertThat(history.firstValue.pushId).matches("global-\\d{8}-\\d{6}-[a-z0-9]{6}")
        assertThat(pushIds.allValues).containsOnly(history.firstValue.pushId)
        assertThat(history.firstValue.pushType).isEqualTo("global")
        assertThat(history.firstValue.isGlobal).isTrue()
        assertThat(history.firstValue.topic).isEqualTo("global")
        assertThat(history.firstValue.targetUserCount).isNull()
        assertThat(history.firstValue.sentUserCount).isNull()
        assertThat(history.firstValue.sentTokenCount).isNull()
        assertThat(history.firstValue.title).isEqualTo("제목")
    }
}

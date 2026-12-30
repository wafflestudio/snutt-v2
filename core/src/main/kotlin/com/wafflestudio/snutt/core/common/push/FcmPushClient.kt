package com.wafflestudio.snutt.core.common.push

import com.google.auth.oauth2.GoogleCredentials
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.AndroidConfig
import com.google.firebase.messaging.ApnsConfig
import com.google.firebase.messaging.Aps
import com.google.firebase.messaging.ApsAlert
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.Message
import com.google.firebase.messaging.MessagingErrorCode
import com.google.firebase.messaging.Notification
import com.wafflestudio.snutt.core.common.client.Language
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Service

@Service
@Profile("dev | prod")
class FcmPushClient(
    @Value("\${snutt.fcm.service-account}") serviceAccountJson: String,
    @param:Value("\${snutt.fcm.ios-bundle-id}") private val iosBundleId: String,
) : PushClient {
    private val log = LoggerFactory.getLogger(javaClass)

    init {
        val options =
            FirebaseOptions
                .builder()
                .setCredentials(GoogleCredentials.fromStream(serviceAccountJson.byteInputStream()))
                .build()
        FirebaseApp.initializeApp(options)
    }

    override fun sendMessages(messages: List<TargetedPushMessage>): PushSendResult {
        val messaging = FirebaseMessaging.getInstance()
        val invalidRegistrationIds = mutableListOf<String>()
        messages
            .chunked(FCM_MESSAGE_COUNT_LIMIT)
            .forEach { chunk ->
                runCatching {
                    val response = messaging.sendEach(chunk.map { it.toFcmMessage() })
                    response.responses.forEachIndexed { index, sendResponse ->
                        if (sendResponse.isSuccessful) return@forEachIndexed
                        when (sendResponse.exception?.messagingErrorCode) {
                            MessagingErrorCode.UNREGISTERED -> {
                                invalidRegistrationIds += chunk[index].fcmRegistrationId
                            }

                            else -> {
                                Unit
                            }
                        }
                    }
                }.onFailure { log.error("푸시 전송 실패", it) }
            }
        return PushSendResult(invalidRegistrationIds)
    }

    override fun sendTopicMessage(
        topic: String,
        message: PushMessage,
        pushId: String,
    ) {
        runCatching {
            FirebaseMessaging.getInstance().send(
                Message
                    .builder()
                    .setTopic(topic)
                    .withPayload(message, pushId)
                    .build(),
            )
        }.onFailure { log.error("토픽 푸시 전송 실패", it) }
    }

    override fun subscribeGlobalTopic(
        registrationId: String,
        language: Language,
        previousLanguage: Language?,
    ) {
        val topic = globalTopicOf(language)
        val subscribed =
            runCatching {
                FirebaseMessaging.getInstance().subscribeToTopic(listOf(registrationId), topic)
            }.onFailure { log.error("글로벌 토픽 구독 실패: {}", topic, it) }.isSuccess
        if (!subscribed) return
        val previousTopic = previousLanguage?.let(::globalTopicOf) ?: return
        if (previousTopic != topic) unsubscribeTopic(registrationId, previousTopic)
    }

    override fun unsubscribeGlobalTopic(registrationId: String) {
        globalTopics().forEach { unsubscribeTopic(registrationId, it) }
    }

    private fun unsubscribeTopic(
        registrationId: String,
        topic: String,
    ) {
        runCatching {
            FirebaseMessaging.getInstance().unsubscribeFromTopic(listOf(registrationId), topic)
        }.onFailure { log.error("글로벌 토픽 구독 해제 실패: {}", topic, it) }
    }

    @Suppress("DEPRECATION")
    internal fun TargetedPushMessage.toFcmMessage(): Message =
        Message
            .builder()
            .setToken(fcmRegistrationId)
            .withPayload(message, pushId)
            .build()

    private fun Message.Builder.withPayload(
        message: PushMessage,
        pushId: String,
    ): Message.Builder {
        setAndroidConfig(
            AndroidConfig
                .builder()
                .setPriority(if (message.isUrgentOnAndroid) AndroidConfig.Priority.HIGH else AndroidConfig.Priority.NORMAL)
                .build(),
        )
        setApnsConfig(
            ApnsConfig
                .builder()
                .putHeader("apns-push-type", "alert")
                .putHeader("apns-priority", "5")
                .putHeader("apns-topic", iosBundleId)
                .setAps(
                    Aps
                        .builder()
                        .setAlert(
                            ApsAlert
                                .builder()
                                .setTitle(message.title)
                                .setBody(message.body)
                                .build(),
                        ).setContentAvailable(true)
                        .build(),
                ).build(),
        )
        if (message.shouldSendAsDataMessage) {
            putData(TITLE_KEY, message.title)
            putData(BODY_KEY, message.body)
        } else {
            setNotification(
                Notification
                    .builder()
                    .setTitle(message.title)
                    .setBody(message.body)
                    .build(),
            )
        }
        message.urlScheme?.let { putData(URL_SCHEME_KEY, it) }
        putAllData(message.data)
        // 관리자 data에 push_id가 있어도 발송 기록과 같은 id가 나가도록 마지막에 넣는다
        putData(PUSH_ID_KEY, pushId)
        return this
    }

    companion object {
        private const val FCM_MESSAGE_COUNT_LIMIT = 500
        private const val TITLE_KEY = "title"
        private const val BODY_KEY = "body"
        private const val URL_SCHEME_KEY = "url_scheme"

        // 푸시 클릭률 추적용. 클라이언트(Android/iOS)가 이 key 이름에 의존하므로 바꾸면 안 된다.
        private const val PUSH_ID_KEY = "push_id"
    }
}

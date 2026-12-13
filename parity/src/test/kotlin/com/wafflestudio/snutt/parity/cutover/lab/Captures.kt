package com.wafflestudio.snutt.parity.cutover.lab

import com.wafflestudio.snutt.core.common.client.Language
import com.wafflestudio.snutt.core.common.mail.MailClient
import com.wafflestudio.snutt.core.common.mail.MailSendOutcome
import com.wafflestudio.snutt.core.common.push.PushClient
import com.wafflestudio.snutt.core.common.push.PushMessage
import com.wafflestudio.snutt.core.common.push.PushSendResult
import com.wafflestudio.snutt.core.common.push.TargetedPushMessage
import com.wafflestudio.snutt.core.common.storage.FileUploadUri
import com.wafflestudio.snutt.core.common.storage.StorageSource
import com.wafflestudio.snutt.core.common.storage.UploadUriIssuer
import tools.jackson.databind.JsonNode
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/** 서버가 밖으로 보낸 메일 한 통. v1은 shim, v2는 [CapturingMailClient]가 잡는다. */
data class CapturedMail(
    val seq: Long,
    val at: Instant,
    val server: String,
    val to: String,
    val subject: String,
    val html: String,
    /** 본문에서 뽑은 숫자 코드(인증 코드, 비밀번호 재설정 코드). 없으면 null. */
    val code: String?,
)

/**
 * 서버가 보낸 푸시 한 건. FCM에 넘기는 값 그대로다. 토큰 대상이면 [registrationId], 토픽이면 [topic]이 있다.
 * [urlScheme]은 FCM data의 `url_scheme`으로 나가는 값이다.
 */
data class CapturedPush(
    val seq: Long,
    val at: Instant,
    val server: String,
    val registrationId: String?,
    val topic: String?,
    val title: String?,
    val body: String?,
    val urlScheme: String?,
    val data: Map<String, String>,
    val isUrgentOnAndroid: Boolean?,
    val shouldSendAsDataMessage: Boolean?,
    /** 원래 호출 인자(v1은 shim이 보낸 JSON, v2는 메시지 객체를 JSON으로 바꾼 것). */
    val raw: JsonNode?,
)

object Captures {
    private val seq = AtomicLong()
    val mails = CopyOnWriteArrayList<CapturedMail>()
    val pushes = CopyOnWriteArrayList<CapturedPush>()

    /** shim이 보낸 다른 stub 호출(Object Storage 등). 확인용으로만 남긴다. */
    val others = CopyOnWriteArrayList<JsonNode>()

    fun clear() {
        mails.clear()
        pushes.clear()
        others.clear()
    }

    private val codePattern = Regex("""(?<![0-9a-zA-Z#])([0-9]{6})(?![0-9a-zA-Z])""")

    fun extractCode(html: String): String? = codePattern.find(html.replace(Regex("<[^>]+>"), " "))?.groupValues?.get(1)

    private val tokenPattern = Regex("""(?<![A-Za-z0-9_\-])([A-Za-z0-9_\-]{8})(?![A-Za-z0-9_\-])""")

    /**
     * 메일 본문의 코드 후보. 이메일 인증은 숫자 6자리, 비밀번호 재설정은 v1·v2 모두 6바이트 base64url 8자다.
     * 템플릿에 따라 위치가 달라 후보를 모두 돌려주고, 쓰는 쪽이 확인 API로 고른다.
     */
    fun codeCandidates(html: String): List<String> {
        val text = html.replace(Regex("<[^>]+>"), " ")
        return (
            listOfNotNull(extractCode(html)) +
                tokenPattern.findAll(text).map { it.groupValues[1] }.filter { token ->
                    token.any(Char::isDigit) || token.any(Char::isUpperCase)
                }
        ).distinct()
    }

    fun mail(
        server: String,
        to: String,
        subject: String,
        html: String,
    ) {
        mails += CapturedMail(seq.incrementAndGet(), Instant.now(), server, to, subject, html, extractCode(html))
    }

    fun push(
        server: String,
        registrationId: String?,
        topic: String?,
        title: String?,
        body: String?,
        urlScheme: String?,
        data: Map<String, String>,
        isUrgentOnAndroid: Boolean?,
        shouldSendAsDataMessage: Boolean?,
        raw: JsonNode?,
    ) {
        pushes +=
            CapturedPush(
                seq.incrementAndGet(),
                Instant.now(),
                server,
                registrationId,
                topic,
                title,
                body,
                urlScheme,
                data,
                isUrgentOnAndroid,
                shouldSendAsDataMessage,
                raw,
            )
    }

    /**
     * v1 shim이 보낸 stub 호출 하나(`{"class","method","args"}`). v1 메일은 `MailClient.sendMail(to, subject, body)`,
     * 푸시는 `FcmPushClient.sendMessage(s)/sendTopicMessage/sendGlobalMessage`의 `TargetedPushMessageWith*`다.
     */
    fun fromV1(call: JsonNode) {
        val type = call.path("class").asString()
        val method = call.path("method").asString()
        val args = call.path("args")
        when {
            type.endsWith(".MailClient") && method == "sendMail" ->
                mail("v1", args[0].asString(), args[1].asString(), args[2].asString())
            type.endsWith("PushClient") && method in setOf("sendMessage", "sendTopicMessage") -> v1Push(args[0], call)
            type.endsWith("PushClient") && method == "sendMessages" -> args[0].forEach { v1Push(it, call) }
            type.endsWith("PushClient") && method == "sendGlobalMessage" -> v1Message("global", null, args[0], call)
            else -> others.add(call)
        }
    }

    private fun v1Push(
        targeted: JsonNode,
        raw: JsonNode,
    ) {
        val topic = targeted.path("topic").takeIf { it.isString }?.asString()
        val token = targeted.path("targetToken").takeIf { it.isString }?.asString()
        v1Message(topic, token, targeted.path("message"), raw)
    }

    private fun v1Message(
        topic: String?,
        token: String?,
        message: JsonNode,
        raw: JsonNode,
    ) {
        val urlScheme = message.path("urlScheme").let { if (it.isObject) it.path("value") else it }
        val data = message.path("data").let { if (it.has("payload")) it.path("payload") else it }
        push(
            server = "v1",
            registrationId = token,
            topic = topic,
            title = message.path("title").takeIf { it.isString }?.asString(),
            body = message.path("body").takeIf { it.isString }?.asString(),
            urlScheme = urlScheme.takeIf { it.isString }?.asString(),
            data = data.properties().associate { (key, value) -> key to value.asString() },
            isUrgentOnAndroid = message.path("isUrgentOnAndroid").takeIf { it.isBoolean }?.asBoolean(),
            shouldSendAsDataMessage = message.path("shouldSendAsDataMessage").takeIf { it.isBoolean }?.asBoolean(),
            raw = raw,
        )
    }
}

/** v2 lab의 메일 클라이언트. 보내지 않고 [Captures]에 남긴다. */
class CapturingMailClient : MailClient {
    override fun send(
        to: String,
        subject: String,
        html: String,
    ): MailSendOutcome {
        Captures.mail("v2", to, subject, html)
        return MailSendOutcome.SENT
    }
}

/** v2 lab의 푸시 클라이언트. FCM 대신 [Captures]에 남긴다. */
class CapturingPushClient : PushClient {
    override fun sendMessages(messages: List<TargetedPushMessage>): PushSendResult {
        messages.forEach { record(it.fcmRegistrationId, null, it.message) }
        return PushSendResult()
    }

    override fun sendTopicMessage(
        topic: String,
        message: PushMessage,
    ) = record(null, topic, message)

    override fun subscribeGlobalTopic(
        registrationId: String,
        language: Language,
        previousLanguage: Language?,
    ) = Unit

    override fun unsubscribeGlobalTopic(registrationId: String) = Unit

    private fun record(
        registrationId: String?,
        topic: String?,
        message: PushMessage,
    ) = Captures.push(
        server = "v2",
        registrationId = registrationId,
        topic = topic,
        title = message.title,
        body = message.body,
        urlScheme = message.urlScheme,
        data = message.data,
        isUrgentOnAndroid = message.isUrgentOnAndroid,
        shouldSendAsDataMessage = message.shouldSendAsDataMessage,
        raw = labJson.valueToTree(message),
    )
}

class LabUploadUriIssuer : UploadUriIssuer {
    override fun issue(
        source: StorageSource,
        count: Int,
    ): List<FileUploadUri> = error("cutover lab은 업로드 URI를 발급하지 않는다")
}

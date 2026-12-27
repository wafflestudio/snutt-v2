package com.wafflestudio.snutt.api.notification

import com.wafflestudio.snutt.api.AbstractApiIntegrationTest
import com.wafflestudio.snutt.api.testutil.saveLectureWithTimes
import com.wafflestudio.snutt.core.common.client.Language
import com.wafflestudio.snutt.core.common.client.LocalizedMessage
import com.wafflestudio.snutt.core.common.compat.V1DeeplinkPushRewriter
import com.wafflestudio.snutt.core.common.enums.DayOfWeek
import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.common.push.DevicePush
import com.wafflestudio.snutt.core.common.push.LocalizedPushMessage
import com.wafflestudio.snutt.core.common.push.PushMessage
import com.wafflestudio.snutt.core.common.push.TargetedPushMessage
import com.wafflestudio.snutt.core.domain.device.model.UserDevice
import com.wafflestudio.snutt.core.domain.device.repository.PushTarget
import com.wafflestudio.snutt.core.domain.device.repository.UserDeviceRepository
import com.wafflestudio.snutt.core.domain.lecture.model.ClassPlaceAndTime
import com.wafflestudio.snutt.core.domain.lecture.model.Lecture
import com.wafflestudio.snutt.core.domain.lecture.repository.LectureClassTimeRepository
import com.wafflestudio.snutt.core.domain.lecture.repository.LectureRepository
import com.wafflestudio.snutt.core.domain.notification.model.Notification
import com.wafflestudio.snutt.core.domain.notification.model.NotificationType
import com.wafflestudio.snutt.core.domain.notification.model.PushHistory
import com.wafflestudio.snutt.core.domain.notification.repository.NotificationRepository
import com.wafflestudio.snutt.core.domain.notification.service.PushService
import com.wafflestudio.snutt.core.domain.pushpreference.model.PushPreferenceType
import com.wafflestudio.snutt.core.domain.timetable.model.Timetable
import com.wafflestudio.snutt.core.domain.timetable.repository.TimetableRepository
import com.wafflestudio.snutt.core.domain.user.repository.UserRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.time.temporal.ChronoUnit

class NotificationIntegrationTest : AbstractApiIntegrationTest() {
    @Autowired
    lateinit var notificationRepository: NotificationRepository

    @Autowired
    lateinit var userRepository: UserRepository

    @Autowired
    lateinit var pushService: PushService

    @Autowired
    lateinit var userDeviceRepository: UserDeviceRepository

    @Autowired
    lateinit var timetableRepository: TimetableRepository

    @Autowired
    lateinit var lectureRepository: LectureRepository

    @Autowired
    lateinit var lectureClassTimeRepository: LectureClassTimeRepository

    @Autowired
    lateinit var namedJdbc: NamedParameterJdbcTemplate

    @Autowired
    lateinit var transactionManager: PlatformTransactionManager

    private fun saveLecture(): Lecture =
        saveLectureWithTimes(
            lectureRepository,
            lectureClassTimeRepository,
            Lecture(
                year = 2026,
                semester = Semester.AUTUMN,
                courseNumber = "F27.301",
                lectureNumber = "001",
                courseTitle = "고급한국어",
                credit = 3,
            ),
            listOf(ClassPlaceAndTime(DayOfWeek.MONDAY, "3-106", 570, 645)),
        )

    @Test
    fun `이미 더 늦게 읽음 처리된 시각은 되돌아가지 않는다`() {
        val token = register("notiuser")
        val userId = userRepository.findByLocalIdAndActiveTrue("notiuser")!!.id!!
        val future = Instant.now().plusSeconds(60).truncatedTo(ChronoUnit.MICROS)
        TransactionTemplate(transactionManager).executeWithoutResult {
            userRepository.markNotificationChecked(userId, future)
        }

        assertEquals(200, get("/v2/notifications?explicit=true", token).statusCode.value())
        assertEquals(future, userRepository.findById(userId).get().notificationCheckedAt)
    }

    @Test
    fun `알림함은 요청 언어로 문구를 고르고 영문이 없으면 한글로 돌아간다`() {
        val token = register("notiuser")
        val userId = userRepository.findByLocalIdAndActiveTrue("notiuser")!!.id!!
        notificationRepository.save(
            Notification(
                userId = userId,
                title = "빈자리 알림",
                titleEn = "Vacancy alert",
                message = "\"고급한국어 (001)\" 강의에 빈자리가 생겼습니다.",
                messageEn = "A seat has opened up in \"Advanced Korean (001)\".",
                type = NotificationType.LECTURE_VACANCY,
            ),
        )
        notificationRepository.save(Notification(userId = userId, title = "공지", message = "내용"))

        val ko = body(get("/v2/notifications", token, Language.KO))["content"]
        val en = body(get("/v2/notifications", token, Language.EN))["content"]

        assertEquals("빈자리 알림", ko[1]["title"].asString())
        assertEquals("\"고급한국어 (001)\" 강의에 빈자리가 생겼습니다.", ko[1]["message"].asString())
        assertEquals("Vacancy alert", en[1]["title"].asString())
        assertEquals("A seat has opened up in \"Advanced Korean (001)\".", en[1]["message"].asString())

        assertEquals("공지", ko[0]["title"].asString())
        assertEquals("공지", en[0]["title"].asString())
        assertEquals("내용", en[0]["message"].asString())
    }

    @Test
    fun `전체 공지는 언어별 토픽으로 각각 발행되고 알림함에 ko en이 함께 쌓인다`() {
        pushService.sendGlobalPushAndNotification(
            LocalizedPushMessage(
                title = LocalizedMessage(ko = "신규 수강편람", en = "New course book"),
                body = LocalizedMessage(ko = "2026년도 2학기 수강편람이 추가되었습니다.", en = "The 2026 Fall course book has been added."),
            ),
            NotificationType.COURSEBOOK,
        )

        val pushIds = argumentCaptor<String>()
        verify(pushClient).sendTopicMessage(
            eq("global"),
            eq(PushMessage(title = "신규 수강편람", body = "2026년도 2학기 수강편람이 추가되었습니다.")),
            pushIds.capture(),
        )
        verify(pushClient).sendTopicMessage(
            eq("global_en"),
            eq(PushMessage(title = "New course book", body = "The 2026 Fall course book has been added.")),
            pushIds.capture(),
        )
        val history = argumentCaptor<PushHistory>()
        verify(pushHistoryRecorder).record(history.capture())
        assertEquals(listOf(history.firstValue.pushId, history.firstValue.pushId), pushIds.allValues)
        assertTrue(history.firstValue.isGlobal)
        assertEquals("global", history.firstValue.topic)
        assertEquals("신규 수강편람", history.firstValue.title)

        val saved = notificationRepository.findAll().single()
        assertEquals("신규 수강편람", saved.title)
        assertEquals("New course book", saved.titleEn)
        assertEquals("2026년도 2학기 수강편람이 추가되었습니다.", saved.message)
        assertEquals("The 2026 Fall course book has been added.", saved.messageEn)
    }

    @Test
    fun `숫자 딥링크 최소 버전이 없으면 모든 기기에 ObjectId 딥링크를 보내고 저장값은 숫자로 둔다`() {
        val token = register("pushuser")
        val user = userRepository.findByLocalIdAndActiveTrue("pushuser")!!
        userDeviceRepository.save(UserDevice(user = user, osType = "ios", appVersion = "99.0.0", fcmRegistrationId = "fcm-ios"))
        userDeviceRepository.save(UserDevice(user = user, osType = "android", fcmRegistrationId = "fcm-android"))
        val timetable =
            timetableRepository.save(
                Timetable(userId = user.id!!, year = 2026, semester = Semester.AUTUMN, title = "딥링크 시간표", themeId = 2L, isPrimary = false),
            )
        val lecture = saveLecture()
        val numericLink = "snutt-dev://timetable-lecture?timetableId=${timetable.id}&lectureId=${lecture.id}"

        pushService.sendPushAndNotification(
            listOf(user.id!!),
            LocalizedPushMessage(
                title = LocalizedMessage(ko = "강의 변경", en = "Lecture updated"),
                body = LocalizedMessage(ko = "변경", en = "Updated"),
                urlScheme = numericLink,
            ),
            NotificationType.LECTURE_UPDATE,
            PushPreferenceType.LECTURE_UPDATE,
        )

        val captor = argumentCaptor<List<TargetedPushMessage>>()
        verify(pushClient).sendMessages(captor.capture())
        val objectIdLink = "snutt-dev://timetable-lecture?timetableId=${timetable.idV1}&lectureId=${lecture.idV1}"
        assertEquals(
            mapOf("fcm-ios" to objectIdLink, "fcm-android" to objectIdLink),
            captor.firstValue.associate { it.fcmRegistrationId to it.message.urlScheme },
        )
        val history = argumentCaptor<PushHistory>()
        verify(pushHistoryRecorder).record(history.capture())
        assertEquals(setOf(history.firstValue.pushId), captor.firstValue.map { it.pushId }.toSet())
        assertEquals("lecture_update", history.firstValue.pushType)
        assertEquals(1, history.firstValue.targetUserCount)
        assertEquals(1, history.firstValue.sentUserCount)
        assertEquals(2, history.firstValue.sentTokenCount)
        assertEquals(numericLink, notificationRepository.findAll().single().deeplink)
        assertEquals(numericLink, body(get("/v2/notifications", token))["content"][0]["deeplink"].asString())
    }

    @Test
    fun `숫자 딥링크 최소 버전 이상인 기기만 숫자 딥링크를 받고 나머지는 ObjectId로 바뀐다`() {
        val rewriter = V1DeeplinkPushRewriter(namedJdbc, "ios:4.0.0, android:4.1.0")
        val lecture = saveLecture()
        val diary = "snutt-dev://diary?lectureId=${lecture.id}&courseTitle=x"
        val bookmark = "snutt-dev://bookmarks?year=2026&semester=AUTUMN&lectureId=${lecture.id}"
        val missing = "snutt-dev://diary?lectureId=${lecture.id!! + 1000}&courseTitle=x"

        fun push(
            token: String,
            osType: String?,
            appVersion: String?,
            urlScheme: String?,
        ) = DevicePush(PushTarget(1L, token, Language.KO, osType, appVersion), PushMessage(title = "t", body = "b", urlScheme = urlScheme))

        val rewritten =
            rewriter
                .rewrite(
                    listOf(
                        push("ios-new", "ios", "4.0.0", diary),
                        push("ios-old", "ios", "3.12.4", diary),
                        push("android-at-ios-min", "android", "4.0.0", bookmark),
                        push("android-new", "android", "4.1.0", bookmark),
                        push("no-version", "ios", null, bookmark),
                        push("missing", "ios", "3.0.0", missing),
                        push("vacancy", "ios", "3.0.0", "snutt-dev://vacancy"),
                        push("none", "ios", "3.0.0", null),
                    ),
                ).associate { it.target.fcmRegistrationId to it.message.urlScheme }

        assertEquals(diary, rewritten["ios-new"])
        assertEquals("snutt-dev://diary?lectureId=${lecture.idV1}&courseTitle=x", rewritten["ios-old"])
        assertEquals("snutt-dev://bookmarks?year=2026&semester=AUTUMN&lectureId=${lecture.idV1}", rewritten["android-at-ios-min"])
        assertEquals(bookmark, rewritten["android-new"])
        assertEquals("snutt-dev://bookmarks?year=2026&semester=AUTUMN&lectureId=${lecture.idV1}", rewritten["no-version"])
        assertNull(rewritten["missing"])
        assertTrue("missing" in rewritten)
        assertEquals("snutt-dev://vacancy", rewritten["vacancy"])
        assertNull(rewritten["none"])
        assertFalse(V1DeeplinkPushRewriter(namedJdbc, "").supportsNumericDeeplink(PushTarget(1L, "t", Language.KO, "ios", "99.0.0")))
    }
}

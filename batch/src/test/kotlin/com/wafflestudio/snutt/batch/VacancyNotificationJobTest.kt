package com.wafflestudio.snutt.batch

import com.wafflestudio.snutt.batch.vacancy.RegistrationStatus
import com.wafflestudio.snutt.batch.vacancy.RegistrationStatusResult
import com.wafflestudio.snutt.batch.vacancy.SugangSnuRegistrationStatusCrawler
import com.wafflestudio.snutt.batch.vacancy.VacancyNotificationJob
import com.wafflestudio.snutt.core.common.client.Language
import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.common.push.TargetedPushMessage
import com.wafflestudio.snutt.core.domain.coursebook.model.Coursebook
import com.wafflestudio.snutt.core.domain.coursebook.repository.CoursebookRepository
import com.wafflestudio.snutt.core.domain.device.model.UserDevice
import com.wafflestudio.snutt.core.domain.device.repository.UserDeviceRepository
import com.wafflestudio.snutt.core.domain.lecture.model.Lecture
import com.wafflestudio.snutt.core.domain.lecture.model.LectureRegistrationStatus
import com.wafflestudio.snutt.core.domain.lecture.repository.LectureRegistrationStatusRepository
import com.wafflestudio.snutt.core.domain.lecture.repository.LectureRepository
import com.wafflestudio.snutt.core.domain.notification.repository.NotificationRepository
import com.wafflestudio.snutt.core.domain.pushpreference.model.PushPreference
import com.wafflestudio.snutt.core.domain.pushpreference.model.PushPreferenceType
import com.wafflestudio.snutt.core.domain.pushpreference.repository.PushPreferenceRepository
import com.wafflestudio.snutt.core.domain.registrationperiod.model.RegistrationDate
import com.wafflestudio.snutt.core.domain.registrationperiod.model.RegistrationPhase
import com.wafflestudio.snutt.core.domain.registrationperiod.model.RegistrationTimeSlot
import com.wafflestudio.snutt.core.domain.registrationperiod.service.SemesterRegistrationPeriodService
import com.wafflestudio.snutt.core.domain.user.model.User
import com.wafflestudio.snutt.core.domain.user.repository.UserRepository
import com.wafflestudio.snutt.core.domain.vacancy.model.VacancyNotification
import com.wafflestudio.snutt.core.domain.vacancy.repository.VacancyNotificationRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

@Import(VacancyNotificationJobTest.ClockConfig::class)
class VacancyNotificationJobTest : AbstractBatchIntegrationTest() {
    @TestConfiguration(proxyBeanMethods = false)
    class ClockConfig {
        @Bean
        @Primary
        fun fixedClock(): Clock = Clock.fixed(Instant.parse("2026-09-12T02:30:00Z"), ZoneId.of("Asia/Seoul"))
    }

    @Autowired
    lateinit var clock: Clock

    @MockitoBean
    lateinit var crawler: SugangSnuRegistrationStatusCrawler

    @Autowired
    lateinit var vacancyNotificationJob: VacancyNotificationJob

    @Autowired
    lateinit var lectureRepository: LectureRepository

    @Autowired
    lateinit var lectureRegistrationStatusRepository: LectureRegistrationStatusRepository

    @Autowired
    lateinit var userRepository: UserRepository

    @Autowired
    lateinit var vacancyNotificationRepository: VacancyNotificationRepository

    @Autowired
    lateinit var notificationRepository: NotificationRepository

    @Autowired
    lateinit var userDeviceRepository: UserDeviceRepository

    @Autowired
    lateinit var coursebookRepository: CoursebookRepository

    @Autowired
    lateinit var semesterRegistrationPeriodService:
        SemesterRegistrationPeriodService

    @BeforeEach
    fun seed() {
        coursebookRepository.save(Coursebook(year = 2026, semester = Semester.AUTUMN))
        val now = ZonedDateTime.now(clock)
        semesterRegistrationPeriodService.upsert(
            2026,
            Semester.AUTUMN,
            listOf(
                RegistrationDate(
                    date = now.toLocalDate(),
                    vacantSeatRegistrationTimes =
                        listOf(
                            RegistrationTimeSlot(10 * 60, 11 * 60),
                            RegistrationTimeSlot(13 * 60, 14 * 60),
                            RegistrationTimeSlot(17 * 60, 18 * 60),
                        ),
                    phase = RegistrationPhase.COURSE_CHANGE,
                ),
            ),
        )
    }

    @Test
    fun `만석 해제된 강의 구독자에게 푸시와 알림함이 간다`() {
        val user =
            userRepository.save(
                User(
                    email = "vacancy@snu.ac.kr",
                    isEmailVerified = true,
                    nickname = "vacancyuser",
                    nicknameTag = "0000",
                    localId = "vacancyuser",
                ),
            )
        userDeviceRepository.save(UserDevice(user = user, osType = "ios", fcmRegistrationId = "fcm-token-1"))
        userDeviceRepository.save(
            UserDevice(user = user, osType = "ios", fcmRegistrationId = "fcm-token-1-en", language = Language.EN),
        )
        val lecture =
            lectureRepository.save(
                Lecture(
                    year = 2026,
                    semester = Semester.AUTUMN,
                    courseNumber = "2114.408A",
                    lectureNumber = "001",
                    courseTitle = "HCI이론 및 실습",
                    courseTitleEn = "Theories and Practices of HCI",
                    instructor = "임하진",
                    department = "언론정보학과(연합전공 정보문화학)",
                    academicYear = "4학년",
                    classification = "전필",
                    credit = 3,
                    quota = 25,
                ),
            )
        lectureRegistrationStatusRepository.save(
            LectureRegistrationStatus(lectureId = lecture.id!!, registrationCount = 25, wasFull = true),
        )
        vacancyNotificationRepository.save(VacancyNotification(userId = user.id!!, lectureId = lecture.id!!))
        whenever(crawler.getPageCount(any(), any())).thenReturn(1)
        whenever(crawler.getRegistrationStatus(any(), any(), any()))
            .thenReturn(
                statusResult(RegistrationStatus("2114.408A", "001", registrationCount = 24, wasFull = true)),
                statusResult(RegistrationStatus("2114.408A", "001", registrationCount = 0, wasFull = false)),
            )

        vacancyNotificationJob.run(null)

        val sent = sentMessages().associateBy { it.fcmRegistrationId }
        assertEquals(setOf("fcm-token-1", "fcm-token-1-en"), sent.keys)
        assertEquals("빈자리 알림", sent.getValue("fcm-token-1").message.title)
        assertEquals(
            "\"HCI이론 및 실습 (001)\" 강의에 빈자리가 생겼습니다.\n13:00에 수강신청 사이트를 확인해보세요!",
            sent.getValue("fcm-token-1").message.body,
        )
        assertEquals("Vacancy alert", sent.getValue("fcm-token-1-en").message.title)
        assertEquals(
            "A seat has opened up in \"Theories and Practices of HCI (001)\".\n" +
                "Check the course registration site at 13:00!",
            sent.getValue("fcm-token-1-en").message.body,
        )
        assertEquals(24, lectureRegistrationStatusRepository.findById(lecture.id!!).get().registrationCount)
        val notification = notificationRepository.findAll().single()
        assertEquals("빈자리 알림", notification.title)
        assertEquals("Vacancy alert", notification.titleEn)
    }

    @Test
    fun `처음 보이는 강의는 상태만 저장하고 푸시하지 않는다`() {
        val user =
            userRepository.save(
                User(
                    email = "firstseen@snu.ac.kr",
                    isEmailVerified = true,
                    nickname = "firstseen",
                    nicknameTag = "0000",
                    localId = "firstseen",
                ),
            )
        userDeviceRepository.save(UserDevice(user = user, osType = "ios", fcmRegistrationId = "fcm-token-3"))
        val lecture =
            lectureRepository.save(
                Lecture(
                    year = 2026,
                    semester = Semester.AUTUMN,
                    courseNumber = "400.301",
                    lectureNumber = "001",
                    courseTitle = "운영체제",
                    instructor = "김준우",
                    department = "컴퓨터공학부",
                    academicYear = "3학년",
                    classification = "전선",
                    credit = 3,
                    quota = 24,
                ),
            )
        vacancyNotificationRepository.save(VacancyNotification(userId = user.id!!, lectureId = lecture.id!!))
        whenever(crawler.getPageCount(any(), any())).thenReturn(1)
        whenever(crawler.getRegistrationStatus(any(), any(), any()))
            .thenReturn(
                statusResult(RegistrationStatus("400.301", "001", registrationCount = 23, wasFull = true)),
                statusResult(RegistrationStatus("400.301", "001", registrationCount = 0, wasFull = false)),
            )

        vacancyNotificationJob.run(null)

        verify(pushClient, never()).sendMessages(any())
        assertEquals(0, notificationRepository.findAll().size)
        assertEquals(23, lectureRegistrationStatusRepository.findById(lecture.id!!).get().registrationCount)
    }

    @Test
    fun `알림을 끈 사용자는 제외된다`() {
        val user =
            userRepository.save(
                User(
                    email = "vacancyoff@snu.ac.kr",
                    isEmailVerified = true,
                    nickname = "vacancyoff",
                    nicknameTag = "0000",
                    localId = "vacancyoff",
                ),
            )
        userDeviceRepository.save(UserDevice(user = user, osType = "ios", fcmRegistrationId = "fcm-token-2"))
        pushPreferenceRepository.save(
            PushPreference(user = user, type = PushPreferenceType.VACANCY_NOTIFICATION, isEnabled = false),
        )
        val lecture =
            lectureRepository.save(
                Lecture(
                    year = 2026,
                    semester = Semester.AUTUMN,
                    courseNumber = "F31.113",
                    lectureNumber = "001",
                    courseTitle = "경영학을 위한 수학",
                    instructor = "안명숙",
                    department = "수리과학부",
                    academicYear = "1학년",
                    category = "수학과학컴퓨팅",
                    classification = "교양",
                    credit = 3,
                    quota = 50,
                ),
            )
        lectureRegistrationStatusRepository.save(
            LectureRegistrationStatus(lectureId = lecture.id!!, registrationCount = 50, wasFull = true),
        )
        vacancyNotificationRepository.save(VacancyNotification(userId = user.id!!, lectureId = lecture.id!!))
        whenever(crawler.getPageCount(any(), any())).thenReturn(1)
        whenever(crawler.getRegistrationStatus(any(), any(), any()))
            .thenReturn(
                statusResult(RegistrationStatus("F31.113", "001", registrationCount = 49, wasFull = true)),
                statusResult(RegistrationStatus("F31.113", "001", registrationCount = 0, wasFull = false)),
            )

        vacancyNotificationJob.run(null)

        verify(pushClient, never()).sendMessages(any())
        assertEquals(1, notificationRepository.findAll().size)
    }

    @Autowired
    lateinit var pushPreferenceRepository: PushPreferenceRepository

    @Test
    fun `읽지 못한 페이지가 있는 0명 청크는 수강신청 미시작으로 종료하지 않는다`() {
        val lecture =
            lectureRepository.save(
                Lecture(
                    year = 2026,
                    semester = Semester.AUTUMN,
                    courseNumber = "200.105",
                    lectureNumber = "001",
                    courseTitle = "통계학개론",
                    instructor = "이상",
                    department = "통계학과",
                    academicYear = "2학년",
                    classification = "전필",
                    credit = 3,
                    quota = 50,
                ),
            )
        lectureRegistrationStatusRepository.save(
            LectureRegistrationStatus(lectureId = lecture.id!!, registrationCount = 0, wasFull = false),
        )
        whenever(crawler.getPageCount(any(), any())).thenReturn(1)
        whenever(crawler.getRegistrationStatus(any(), any(), any()))
            .thenReturn(
                RegistrationStatusResult(listOf(RegistrationStatus("200.105", "001", 0, false)), hasFailure = true),
                statusResult(RegistrationStatus("200.105", "001", 0, false)),
            )

        vacancyNotificationJob.run(null)

        verify(crawler, times(2)).getRegistrationStatus(any(), any(), any())
    }

    private fun sentMessages(): List<TargetedPushMessage> {
        val captor = argumentCaptor<List<TargetedPushMessage>>()
        verify(pushClient).sendMessages(captor.capture())
        return captor.firstValue
    }

    private fun statusResult(status: RegistrationStatus) = RegistrationStatusResult(listOf(status), hasFailure = false)
}

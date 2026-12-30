package com.wafflestudio.snutt.api.coverage

import com.wafflestudio.snutt.api.AbstractApiIntegrationTest
import com.wafflestudio.snutt.api.testutil.saveLectureWithTimes
import com.wafflestudio.snutt.core.common.client.Language
import com.wafflestudio.snutt.core.common.enums.DayOfWeek
import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.domain.coursebook.model.Coursebook
import com.wafflestudio.snutt.core.domain.coursebook.repository.CoursebookRepository
import com.wafflestudio.snutt.core.domain.device.repository.UserDeviceRepository
import com.wafflestudio.snutt.core.domain.evaluation.model.Course
import com.wafflestudio.snutt.core.domain.evaluation.model.EvaluationTag
import com.wafflestudio.snutt.core.domain.evaluation.repository.CourseRepository
import com.wafflestudio.snutt.core.domain.friend.model.Friend
import com.wafflestudio.snutt.core.domain.friend.repository.FriendRepository
import com.wafflestudio.snutt.core.domain.lecture.model.ClassPlaceAndTime
import com.wafflestudio.snutt.core.domain.lecture.model.Lecture
import com.wafflestudio.snutt.core.domain.lecture.repository.LectureClassTimeRepository
import com.wafflestudio.snutt.core.domain.lecture.repository.LectureRepository
import com.wafflestudio.snutt.core.domain.theme.model.ColorSet
import com.wafflestudio.snutt.core.domain.theme.model.PublishedTheme
import com.wafflestudio.snutt.core.domain.theme.model.TimetableTheme
import com.wafflestudio.snutt.core.domain.theme.repository.PublishedThemeRepository
import com.wafflestudio.snutt.core.domain.theme.repository.TimetableThemeRepository
import com.wafflestudio.snutt.core.domain.user.model.User
import com.wafflestudio.snutt.core.domain.user.repository.UserRepository
import com.wafflestudio.snutt.v1compat.auth.LegacyTokenService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.ResponseEntity
import org.springframework.transaction.support.TransactionTemplate
import java.time.Year
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

class CoverageGapIntegrationTest : AbstractApiIntegrationTest() {
    @Autowired
    lateinit var coursebookRepository: CoursebookRepository

    @Autowired
    lateinit var lectureRepository: LectureRepository

    @Autowired
    lateinit var lectureClassTimeRepository: LectureClassTimeRepository

    @Autowired
    lateinit var courseRepository: CourseRepository

    @Autowired
    lateinit var themeRepository: TimetableThemeRepository

    @Autowired
    lateinit var publishedThemeRepository: PublishedThemeRepository

    @Autowired
    lateinit var userRepository: UserRepository

    @Autowired
    lateinit var userDeviceRepository: UserDeviceRepository

    @Autowired
    lateinit var friendRepository: FriendRepository

    @Autowired
    lateinit var legacyTokenService: LegacyTokenService

    @Autowired
    lateinit var transactionTemplate: TransactionTemplate

    private lateinit var userAToken: String
    private lateinit var userBToken: String
    private lateinit var userA: User
    private lateinit var userB: User
    private var lectureId: Long = 0L

    @BeforeEach
    fun seed() {
        coursebookRepository.save(Coursebook(year = 2026, semester = Semester.AUTUMN))
        coursebookRepository.save(Coursebook(year = 2026, semester = Semester.SPRING))
        coursebookRepository.save(Coursebook(year = 2025, semester = Semester.AUTUMN))

        val course = courseRepository.save(Course(courseNumber = "M2174.001600", instructor = "박지수", title = "생활과학신입생세미나"))
        lectureId =
            saveLectureWithTimes(
                lectureRepository,
                lectureClassTimeRepository,
                Lecture(
                    year = 2026,
                    semester = Semester.SPRING,
                    courseNumber = "M2174.001600",
                    lectureNumber = "001",
                    courseTitle = "생활과학신입생세미나",
                    instructor = "박지수",
                    department = "생활과학대학",
                    academicYear = "1학년",
                    classification = "전필",
                    credit = 1,
                    quota = 150,
                    courseId = course.id,
                    courseTitleEn = "Freshman Seminar in Human Ecology",
                    instructorEn = "Park Jisu",
                    departmentEn = "College of Human Ecology",
                    classificationEn = "Major Requirement",
                ),
                listOf(ClassPlaceAndTime(DayOfWeek.TUESDAY, "222-701", 1020, 1070)),
            ).id!!

        userAToken = register("coverusera")
        userBToken = register("coveruserb")
        userA = userRepository.findByLocalIdAndActiveTrue("coverusera")!!
        userB = userRepository.findByLocalIdAndActiveTrue("coveruserb")!!
    }

    private fun registerDevice(
        registrationId: String,
        deviceId: String,
        token: String,
        language: Language? = null,
    ): ResponseEntity<String> =
        client(language)
            .post()
            .uri("/v2/users/me/devices/$registrationId")
            .headers { it.setBearerAuth(token) }
            .header("x-device-id", deviceId)
            .retrieve()
            .toEntity(String::class.java)

    private fun activeDeviceCount(deviceId: String): Int =
        userDeviceRepository.findAllByUserIdInAndIsDeletedFalse(listOf(userA.id!!)).count { it.deviceId == deviceId }

    @Test
    fun `기기 등록과 해제가 FCM 토픽 구독까지 반영한다`() {
        val registered = registerDevice("fcm-token-abc", "device-1", userAToken)
        assertEquals(200, registered.statusCode.value())
        verify(pushClient).subscribeGlobalTopic("fcm-token-abc", Language.KO, null)

        registerDevice("fcm-token-ko2", "device-2", userAToken)
        verify(pushClient).subscribeGlobalTopic("fcm-token-ko2", Language.KO, null)
        registerDevice("fcm-token-ko2", "device-2", userAToken, Language.EN)
        assertEquals(Language.EN, userDeviceRepository.findByFcmRegistrationIdAndIsDeletedFalse("fcm-token-ko2")!!.language)
        verify(pushClient).subscribeGlobalTopic("fcm-token-ko2", Language.EN, Language.KO)

        registerDevice("fcm-token-def", "device-1", userAToken)
        assertEquals(1, activeDeviceCount("device-1"))

        val removed = delete("/v2/users/me/devices/fcm-token-def", userAToken)
        assertEquals(200, removed.statusCode.value())
        assertEquals(0, activeDeviceCount("device-1"))
        verify(pushClient).unsubscribeGlobalTopic("fcm-token-def")
    }

    @Test
    fun `같은 사용자가 같은 기기를 서로 다른 토큰으로 동시에 등록하면 활성 기기 하나만 남는다`() {
        val pool = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        try {
            val results =
                listOf("concurrent-token-a", "concurrent-token-b").map { registrationId ->
                    pool.submit<ResponseEntity<String>> {
                        start.await()
                        registerDevice(registrationId, "same-device", userAToken)
                    }
                }
            start.countDown()
            results.forEach { assertEquals(200, it.get().statusCode.value()) }
        } finally {
            pool.shutdownNow()
        }
        assertEquals(1, activeDeviceCount("same-device"))
    }

    @Test
    fun `다른 사용자에게 등록된 FCM 토큰을 등록하면 이전 사용자의 기기 연결을 끊고 새 사용자에게 연결한다`() {
        assertEquals(200, registerDevice("shared-token", "shared-device", userAToken).statusCode.value())

        assertEquals(200, registerDevice("shared-token", "shared-device", userBToken).statusCode.value())

        assertEquals(0, userDeviceRepository.findAllByUserIdInAndIsDeletedFalse(listOf(userA.id!!)).size)
        assertEquals(1, userDeviceRepository.findAllByUserIdInAndIsDeletedFalse(listOf(userB.id!!)).size)
        assertEquals(
            userB.id,
            userDeviceRepository.findByFcmRegistrationIdAndIsDeletedFalse("shared-token")!!.user.id,
        )
    }

    @Test
    fun `구 경로로도 기기를 등록한다`() {
        val legacyToken = legacyTokenService.issue(userA)
        val response =
            client()
                .post()
                .uri("/v1/user/device/legacy-fcm-token")
                .header("x-access-token", legacyToken)
                .header("x-device-id", "legacy-device")
                .retrieve()
                .toEntity(String::class.java)
        assertEquals(200, response.statusCode.value())
        verify(pushClient).subscribeGlobalTopic("legacy-fcm-token", Language.KO, null)
    }

    @Test
    fun `학기 상태는 현재와 다음 학기를 알려준다`() {
        val response = get("/v2/semesters/status")
        assertEquals(200, response.statusCode.value())
        val next = body(response)["next"]
        assertTrue(next.hasNonNull("year"))
        assertTrue(next.hasNonNull("semester"))
    }

    @Test
    fun `친구가 공유한 테마를 조회한다`() {
        friendRepository.save(Friend(fromUserId = userA.id!!, toUserId = userB.id!!, isAccepted = true))
        val theme =
            themeRepository.save(
                TimetableTheme(
                    userId = userB.id!!,
                    name = "친구테마",
                    colors = listOf(ColorSet(backgroundColor = "#111111", foregroundColor = "#222222")),
                ),
            )
        publishedThemeRepository.save(
            PublishedTheme(
                authorId = userB.id!!,
                sourceThemeId = theme.id!!,
                name = "친구가공유한테마",
                colors = checkNotNull(theme.colors),
                downloadCount = 7,
            ),
        )

        val response = get("/v2/theme-publications/friends", userAToken)
        assertEquals(200, response.statusCode.value())
        val themes = body(response)["content"]
        assertEquals(1, themes.size())
        assertEquals("친구가공유한테마", themes[0]["name"].asString())
    }

    @Test
    fun `공유 테마 목록은 limit만큼 이어서 조회한다`() {
        friendRepository.save(Friend(fromUserId = userA.id!!, toUserId = userB.id!!, isAccepted = true))
        val colors = listOf(ColorSet(backgroundColor = "#111111", foregroundColor = "#222222"))
        repeat(12) { i ->
            val theme = themeRepository.save(TimetableTheme(userId = userB.id!!, name = "테마$i", colors = colors))
            publishedThemeRepository.save(
                PublishedTheme(
                    authorId = userB.id!!,
                    sourceThemeId = theme.id!!,
                    name = "공유$i",
                    colors = colors,
                    downloadCount = 100L - i,
                ),
            )
        }

        listOf("/v2/theme-publications", "/v2/theme-publications/friends").forEach { path ->
            val first = body(get("$path?limit=5", userAToken))
            assertEquals((0..4).map { "공유$it" }, first["content"].toList().map { it["name"].asString() }, path)
            assertEquals(5, first["size"].asInt(), path)
            val second = body(get("$path?limit=5&cursor=${first["cursor"].asString()}", userAToken))
            assertEquals((5..9).map { "공유$it" }, second["content"].toList().map { it["name"].asString() }, path)
        }
    }

    @Test
    fun `목록 API는 limit을 받고 1에서 200을 벗어나면 거절한다`() {
        userRepository.save(userA.apply { isEmailVerified = true })
        val courseId = courseRepository.findAll().first().id!!
        listOf(
            "/v2/theme-publications" to 20,
            "/v2/theme-publications/friends" to 20,
            "/v2/courses" to 20,
            "/v2/courses/$courseId/evaluations" to 20,
            "/v2/evaluations/me" to 20,
            "/v2/evaluations/tags/${EvaluationTag.entries.first()}" to 20,
        ).forEach { (path, defaultLimit) ->
            assertEquals(defaultLimit, body(get(path, userAToken))["size"].asInt(), path)
            assertEquals(7, body(get("$path?limit=7", userAToken))["size"].asInt(), path)
            assertEquals(400, get("$path?limit=0", userAToken).statusCode.value(), path)
            assertEquals(400, get("$path?limit=201", userAToken).statusCode.value(), path)
        }
        assertEquals(400, get("/v2/users/me/lectures/latest?limit=0", userAToken).statusCode.value())
        assertEquals(400, get("/v2/users/me/lectures/latest?limit=201", userAToken).statusCode.value())
    }

    @Test
    fun `커스텀 테마를 기본 테마로 지정하고 해제한다`() {
        val created =
            post(
                "/v2/themes",
                """{"name":"기본테마후보","colors":[{"backgroundColor":"#000000","foregroundColor":"#ffffff"}]}""",
                userBToken,
            )
        assertEquals(200, created.statusCode.value())
        val themeId = body(created).first { it["name"].asString() == "기본테마후보" }["id"].asLong()

        val setDefault = post("/v2/themes/$themeId/default", token = userBToken)
        assertEquals(200, setDefault.statusCode.value())
        assertEquals(themeId, body(setDefault).single { it["isDefault"].asBoolean() }["id"].asLong())

        val marked = body(get("/v2/themes", userBToken)).filter { it["isDefault"].asBoolean() }
        assertEquals(1, marked.size)
        assertEquals(themeId, marked[0]["id"].asLong())

        val unset = delete("/v2/themes/$themeId/default", userBToken)
        assertEquals(200, unset.statusCode.value())
        assertEquals("SNUTT", body(unset).single { it["isDefault"].asBoolean() }["name"].asString())
    }

    @Test
    fun `기본 테마로 지정된 커스텀 테마를 삭제하면 내장 테마로 돌아간다`() {
        val created =
            post(
                "/v2/themes",
                """{"name":"삭제할기본테마","colors":[{"backgroundColor":"#000000","foregroundColor":"#ffffff"}]}""",
                userBToken,
            )
        assertEquals(200, created.statusCode.value())
        val themeId = body(created).first { it["name"].asString() == "삭제할기본테마" }["id"].asLong()
        post("/v2/themes/$themeId/default", token = userBToken)

        val deleted = delete("/v2/themes/$themeId", userBToken)
        assertEquals(200, deleted.statusCode.value())

        val marked = body(get("/v2/themes", userBToken)).filter { it["isDefault"].asBoolean() }
        assertEquals(1, marked.size)
        assertEquals("SNUTT", marked[0]["name"].asString())
    }

    @Test
    fun `최근 수강 강의는 limit개까지만 돌려준다`() {
        val table = post("/v2/timetables", """{"year":2026,"semester":1,"title":"수강내역"}""", userAToken)
        val tableId = body(table).first { it["title"].asString() == "수강내역" }["id"].asLong()
        val course = courseRepository.save(Course(courseNumber = "L0001.000100", instructor = "김교수", title = "두번째강의"))
        val secondLectureId =
            saveLectureWithTimes(
                lectureRepository,
                lectureClassTimeRepository,
                Lecture(
                    year = 2026,
                    semester = Semester.SPRING,
                    courseNumber = "L0001.000100",
                    lectureNumber = "001",
                    courseTitle = "두번째강의",
                    instructor = "김교수",
                    department = "생활과학대학",
                    academicYear = "1학년",
                    classification = "전필",
                    credit = 1,
                    quota = 10,
                    courseId = course.id,
                ),
                listOf(ClassPlaceAndTime(DayOfWeek.FRIDAY, "222-701", 600, 650)),
            ).id!!
        listOf(lectureId, secondLectureId).forEach {
            assertEquals(200, post("/v2/timetables/$tableId/lectures", """{"lectureId":$it}""", userAToken).statusCode.value())
        }
        transactionTemplate.executeWithoutResult { courseRepository.refreshLatestLectures(courseRepository.findAll().map { it.id!! }) }

        assertEquals(2, body(get("/v2/users/me/lectures/latest", userAToken)).size())
        assertEquals(1, body(get("/v2/users/me/lectures/latest?limit=1", userAToken)).size())
    }

    @Test
    fun `미래 수강편람이 있어도 개강한 최근 수강 강의를 돌려준다`() {
        val futureYear = Year.now().value + 2
        coursebookRepository.save(Coursebook(year = futureYear, semester = Semester.AUTUMN))
        coursebookRepository.save(Coursebook(year = futureYear, semester = Semester.SPRING))

        transactionTemplate.executeWithoutResult { courseRepository.refreshLatestLectures(courseRepository.findAll().map { it.id!! }) }
        val table = post("/v2/timetables", """{"year":2026,"semester":1,"title":"수강내역"}""", userAToken)
        assertEquals(200, table.statusCode.value())
        val tableId = body(table).first { it["title"].asString() == "수강내역" }["id"].asLong()
        val added = post("/v2/timetables/$tableId/lectures", """{"lectureId":$lectureId}""", userAToken)
        assertEquals(200, added.statusCode.value())

        val response = get("/v2/users/me/lectures/latest", userAToken)
        assertEquals(200, response.statusCode.value())
        val lectures = body(response)
        assertEquals(1, lectures.size())
        assertEquals("생활과학신입생세미나", lectures[0]["title"].asString())
        assertEquals(2026, lectures[0]["takenYear"].asInt())

        val english = body(get("/v2/users/me/lectures/latest", userAToken, Language.EN))[0]
        assertEquals("Freshman Seminar in Human Ecology", english["title"].asString())
        assertEquals("Park Jisu", english["instructor"].asString())
        assertEquals("College of Human Ecology", english["department"].asString())
        assertEquals("Major Requirement", english["classification"].asString())
    }
}

package com.wafflestudio.snutt.api.v1compat

import com.wafflestudio.snutt.api.AbstractApiIntegrationTest
import com.wafflestudio.snutt.api.testutil.saveLectureWithTimes
import com.wafflestudio.snutt.core.common.client.Language
import com.wafflestudio.snutt.core.common.client.OsType
import com.wafflestudio.snutt.core.common.enums.DayOfWeek
import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.domain.clientconfig.service.ClientConfigService
import com.wafflestudio.snutt.core.domain.clientconfig.service.ClientConfigWriteRequest
import com.wafflestudio.snutt.core.domain.coursebook.model.Coursebook
import com.wafflestudio.snutt.core.domain.coursebook.repository.CoursebookRepository
import com.wafflestudio.snutt.core.domain.diary.model.DiaryDailyClassType
import com.wafflestudio.snutt.core.domain.diary.model.DiaryQuestion
import com.wafflestudio.snutt.core.domain.diary.model.DiaryQuestionTarget
import com.wafflestudio.snutt.core.domain.diary.model.DiarySubmission
import com.wafflestudio.snutt.core.domain.diary.repository.DiaryDailyClassTypeRepository
import com.wafflestudio.snutt.core.domain.diary.repository.DiaryQuestionRepository
import com.wafflestudio.snutt.core.domain.diary.repository.DiaryQuestionTargetRepository
import com.wafflestudio.snutt.core.domain.diary.repository.DiarySubmissionRepository
import com.wafflestudio.snutt.core.domain.evaluation.model.Course
import com.wafflestudio.snutt.core.domain.evaluation.repository.CourseRepository
import com.wafflestudio.snutt.core.domain.lecture.model.ClassPlaceAndTime
import com.wafflestudio.snutt.core.domain.lecture.model.Lecture
import com.wafflestudio.snutt.core.domain.lecture.repository.LectureClassTimeRepository
import com.wafflestudio.snutt.core.domain.lecture.repository.LectureRepository
import com.wafflestudio.snutt.core.domain.notification.model.Notification
import com.wafflestudio.snutt.core.domain.notification.repository.NotificationRepository
import com.wafflestudio.snutt.core.domain.timetable.model.Timetable
import com.wafflestudio.snutt.core.domain.timetable.model.TimetableLecture
import com.wafflestudio.snutt.core.domain.timetable.repository.TimetableLectureRepository
import com.wafflestudio.snutt.core.domain.timetable.repository.TimetableRepository
import com.wafflestudio.snutt.core.domain.user.repository.UserRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.http.HttpMethod
import org.springframework.http.ResponseEntity
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.client.RestClient
import tools.jackson.databind.JsonNode
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

class V1CompatContractTest : AbstractApiIntegrationTest() {
    @Autowired
    lateinit var coursebookRepository: CoursebookRepository

    @Autowired
    lateinit var lectureRepository: LectureRepository

    @Autowired
    lateinit var lectureClassTimeRepository: LectureClassTimeRepository

    @Autowired
    lateinit var courseRepository: CourseRepository

    @Autowired
    lateinit var notificationRepository: NotificationRepository

    @Autowired
    lateinit var diaryDailyClassTypeRepository: DiaryDailyClassTypeRepository

    @Autowired
    lateinit var diaryQuestionRepository: DiaryQuestionRepository

    @Autowired
    lateinit var diaryQuestionTargetRepository: DiaryQuestionTargetRepository

    @Autowired
    lateinit var diarySubmissionRepository: DiarySubmissionRepository

    @Autowired
    lateinit var userRepository: UserRepository

    @Autowired
    lateinit var timetableRepository: TimetableRepository

    @Autowired
    lateinit var timetableLectureRepository: TimetableLectureRepository

    @Autowired
    lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    lateinit var redisTemplate: StringRedisTemplate

    @Autowired
    lateinit var clientConfigService: ClientConfigService

    private lateinit var legacyToken: String
    private lateinit var userId: String
    private lateinit var lectureId: String

    @BeforeEach
    fun seed() {
        coursebookRepository.save(Coursebook(year = 2026, semester = Semester.AUTUMN))
        val course = courseRepository.save(Course(courseNumber = "F27.301", instructor = "황현동", title = "고급한국어"))
        lectureId =
            saveLectureWithTimes(
                lectureRepository,
                lectureClassTimeRepository,
                Lecture(
                    year = 2026,
                    semester = Semester.AUTUMN,
                    courseNumber = "F27.301",
                    lectureNumber = "001",
                    courseTitle = "고급한국어",
                    instructor = "황현동",
                    department = "국어국문학과",
                    academicYear = "1학년",
                    category = "외국어",
                    classification = "교양",
                    credit = 3,
                    quota = 20,
                    courseId = course.id,
                    courseTitleEn = "Advanced Korean",
                    instructorEn = "Hwang Hyeondong",
                ),
                listOf(
                    ClassPlaceAndTime(DayOfWeek.MONDAY, "3-106", 570, 645),
                    ClassPlaceAndTime(DayOfWeek.WEDNESDAY, "3-106", 570, 645),
                ),
            ).idV1

        val registered = v1Post("/v1/auth/register_local", """{"id":"v1user","password":"password1","email":"v1@snu.ac.kr"}""")
        assertEquals(200, registered.statusCode.value(), "body=${registered.body}")
        legacyToken = body(registered)["token"].asString()
        userId = body(registered)["user_id"].asString()
        assertEquals("ok", body(registered)["message"].asString())
    }

    private fun v1Client(language: Language? = null): RestClient {
        val builder =
            RestClient
                .builder()
                .baseUrl("http://localhost:$port")
                .defaultStatusHandler({ true }) { _, _ -> }
                .defaultHeader("x-os-type", "ios")
                .defaultHeader("Content-Type", "application/json")
        language?.let { builder.defaultHeader("x-language", it.name.lowercase()) }
        return builder.build()
    }

    private fun v1Send(
        method: HttpMethod,
        uri: String,
        body: String?,
        legacyToken: String?,
        language: Language? = null,
    ): ResponseEntity<String> {
        val spec = v1Client(language).method(method).uri(uri)
        legacyToken?.let { spec.headers { h -> h.set("x-access-token", it) } }
        body?.let { spec.body(it) }
        return spec.retrieve().toEntity(String::class.java)
    }

    private fun v1Post(
        uri: String,
        body: String,
        legacyToken: String? = null,
    ): ResponseEntity<String> = v1Send(HttpMethod.POST, uri, body, legacyToken)

    private fun v1Get(
        uri: String,
        legacyToken: String? = null,
        language: Language? = null,
    ): ResponseEntity<String> = v1Send(HttpMethod.GET, uri, null, legacyToken, language)

    private fun registerV1(localId: String): String {
        val registered = v1Post("/v1/auth/register_local", """{"id":"$localId","password":"password1","email":"$localId@snu.ac.kr"}""")
        assertEquals(200, registered.statusCode.value(), "body=${registered.body}")
        return body(registered)["token"].asString()
    }

    private fun saveLegacyFriendLink(
        key: String,
        senderIdV1: String,
    ) {
        redisTemplate.opsForValue().set("friend-link:$key", senderIdV1, Duration.ofDays(14))
    }

    @Test
    fun `기존 서버가 발급한 친구 초대 링크로 친구가 된다`() {
        val receiverToken = registerV1("v1receiver")
        saveLegacyFriendLink("legacyKey01", userId)

        val accepted = v1Post("/v1/friends/accept-link/legacyKey01", "{}", receiverToken)
        assertEquals(200, accepted.statusCode.value(), "body=${accepted.body}")
        assertEquals(userId, body(accepted)["userId"].asString())
        assertEquals(userId, body(v1Get("/v1/friends?state=active", receiverToken))["content"][0]["userId"].asString())
        assertEquals(userId, redisTemplate.opsForValue().get("friend-link:legacyKey01"))

        val duplicate = v1Post("/v1/friends/accept-link/legacyKey01", "{}", receiverToken)
        assertEquals(409, duplicate.statusCode.value())
        assertEquals(40902L, body(duplicate)["errcode"].asLong())
    }

    @Test
    fun `기존 형식 친구 초대 링크의 실패 응답`() {
        val receiverToken = registerV1("v1receiver")

        val missing = v1Post("/v1/friends/accept-link/missingKey1", "{}", receiverToken)
        assertEquals(404, missing.statusCode.value())
        assertEquals(40409L, body(missing)["errcode"].asLong())

        saveLegacyFriendLink("unknownUser", "0123456789abcdef01234567")
        val unknown = v1Post("/v1/friends/accept-link/unknownUser", "{}", receiverToken)
        assertEquals(404, unknown.statusCode.value())
        assertEquals(0x4004L, body(unknown)["errcode"].asLong())

        saveLegacyFriendLink("selfLink001", userId)
        val self = v1Post("/v1/friends/accept-link/selfLink001", "{}", legacyToken)
        assertEquals(409, self.statusCode.value())
        assertEquals(40903L, body(self)["errcode"].asLong())
    }

    @Test
    fun `v2가 발급한 친구 초대 링크도 v1 API로 수락한다`() {
        val receiverToken = registerV1("v1receiver")
        val requestToken = body(v1Get("/v1/friends/generate-link", legacyToken))["requestToken"].asString()

        val accepted = v1Post("/v1/friends/accept-link/$requestToken", "{}", receiverToken)
        assertEquals(200, accepted.statusCode.value(), "body=${accepted.body}")
        assertEquals(userId, body(accepted)["userId"].asString())
    }

    @Test
    fun `v1 로그인은 credentialHash 토큰을 발급한다`() {
        assertTrue(legacyToken.isNotBlank())
        assertTrue(userId.matches(Regex("[0-9a-f]{24}")))
        assertTrue(lectureId.matches(Regex("[0-9a-f]{24}")))
        val me = v1Get("/v1/users/me", legacyToken)
        assertEquals(200, me.statusCode.value())
        assertEquals(userId, body(me)["id"].asString())
        assertEquals("v1@snu.ac.kr", body(me)["email"].asString())

        val v2Login = post("/v2/auth/login", """{"localId":"v1user","password":"password1"}""")
        val v2Token = body(v2Login)["accessToken"].asString()
        val rejected = v1Get("/v1/users/me", v2Token)
        assertEquals(403, rejected.statusCode.value())
    }

    @Test
    fun `v1 경로`() {
        val add = v1Post("/v1/tables", """{"year":2026,"semester":3,"title":"테스트 시간표"}""", legacyToken)
        assertEquals(200, add.statusCode.value())

        val brief = body(add).first { it["title"].asString() == "테스트 시간표" }
        assertEquals("2026", brief["year"].asString())

        assertEquals(200, v1Post("/tables", """{"year":2026,"semester":3,"title":"루트"}""", legacyToken).statusCode.value())
    }

    @Test
    fun `v1처럼 v1 접두사 없는 경로도 받는다`() {
        // iOS 3.11.0이 접두사 없이 부르는 경로
        assertEquals(v1Get("/v1/course_books").body, v1Get("/course_books").body)
        assertEquals(200, v1Get("/course_books/official?year=2026&semester=3&course_number=F27.301&lecture_number=001").statusCode.value())
        assertEquals(200, v1Get("/notification?limit=20&offset=0&explicit=1", legacyToken).statusCode.value())
        assertEquals(200, v1Get("/notification/count", legacyToken).statusCode.value())
        assertTrue(body(v1Get("/tags/2026/3", legacyToken))["updated_at"].isNumber)
        assertEquals(1, body(v1Post("/search_query", """{"year":2026,"semester":3,"title":"고급한국어"}""")).size())

        val unauthorized = v1Get("/notification/count")
        assertEquals(401, unauthorized.statusCode.value())
        assertTrue(body(unauthorized).has("errcode"))
    }

    @Test
    fun `수강편람 강의의 빈 문자열 필드는 v1처럼 빈 문자열로 응답한다`() {
        val blankLectureId =
            saveLectureWithTimes(
                lectureRepository,
                lectureClassTimeRepository,
                Lecture(
                    year = 2026,
                    semester = Semester.AUTUMN,
                    courseNumber = "L0440.000600",
                    lectureNumber = "001",
                    courseTitle = "대학 글쓰기 1",
                ),
                listOf(ClassPlaceAndTime(DayOfWeek.TUESDAY, "1-101", 780, 890)),
            ).idV1

        val searched = body(v1Post("/v1/search_query", """{"year":2026,"semester":3,"title":"대학 글쓰기"}"""))[0]
        BLANK_CATALOG_FIELDS.forEach { assertEquals("", searched[it].asString(), it) }

        val timetableId = body(v1Post("/v1/tables", """{"year":2026,"semester":3,"title":"빈 강사"}""", legacyToken))[0]["_id"].asString()
        val added = v1Post("/v1/tables/$timetableId/lecture/$blankLectureId", "{}", legacyToken)
        assertEquals(200, added.statusCode.value(), "body=${added.body}")
        v1Post("/v1/tables/$timetableId/lecture", """{"course_title":"키 없는 강의","class_time_json":[]}""", legacyToken)
        v1Post("/v1/tables/$timetableId/lecture", """{"course_title":"빈 강사 강의","instructor":"","class_time_json":[]}""", legacyToken)

        val lectures =
            body(
                v1Get("/v1/tables/$timetableId", legacyToken),
            )["lecture_list"].values().associateBy { it["course_title"].asString() }
        BLANK_CATALOG_FIELDS.forEach { assertEquals("", lectures.getValue("대학 글쓰기 1")[it].asString(), it) }
        // 직접 만든 강의는 v1처럼 받은 값을 그대로 돌려준다
        assertTrue(!lectures.getValue("키 없는 강의").has("instructor"))
        assertEquals("", lectures.getValue("빈 강사 강의")["instructor"].asString())
    }

    @Test
    fun `비밀번호 재설정 메일은 마스킹된 이메일과 인증 안 한 이메일을 거절한다`() {
        val masked = v1Post("/v1/auth/password/reset/email/send", """{"user_email":"v1u***@snu.ac.kr"}""")
        assertEquals(400, masked.statusCode.value())
        assertEquals(40021L, body(masked)["errcode"].asLong())

        listOf("v1@snu.ac.kr", "resetuser", "v1u*er@snu.ac.kr").forEach { email ->
            val notMasked = v1Post("/v1/auth/password/reset/email/send", """{"user_email":"$email"}""")
            assertEquals(404, notMasked.statusCode.value(), email)
            assertEquals(0x4004L, body(notMasked)["errcode"].asLong(), email)
        }

        registerV1("resetuser")
        val unverified = v1Post("/v1/auth/password/reset/email/send", """{"user_email":"resetuser@snu.ac.kr"}""")
        assertEquals(404, unverified.statusCode.value())
        assertEquals(0x4004L, body(unverified)["errcode"].asLong())
        verify(mailClient, never()).send(any(), any(), any())

        val user = userRepository.findByLocalIdAndActiveTrue("resetuser")!!
        user.isEmailVerified = true
        userRepository.save(user)
        val sent = v1Post("/v1/auth/password/reset/email/send", """{"user_email":"resetuser@snu.ac.kr"}""")
        assertEquals(200, sent.statusCode.value(), "body=${sent.body}")
        verify(mailClient).send(eq("resetuser@snu.ac.kr"), any(), any())
    }

    @Test
    fun `비밀번호 재설정 메일은 아이디가 오면 그 계정 이메일과 맞을 때만 보낸다`() {
        listOf("matchuser", "otheruser").forEach { id ->
            registerV1(id)
            val user = userRepository.findByLocalIdAndActiveTrue(id)!!
            user.isEmailVerified = true
            userRepository.save(user)
        }

        val mismatch = v1Post("/v1/auth/password/reset/email/send", """{"user_id":"matchuser","user_email":"otheruser@snu.ac.kr"}""")
        assertEquals(404, mismatch.statusCode.value())
        assertEquals(0x4004L, body(mismatch)["errcode"].asLong())
        verify(mailClient, never()).send(any(), any(), any())

        val localPart = v1Post("/v1/auth/password/reset/email/send", """{"user_id":"matchuser","user_email":"matchuser"}""")
        assertEquals(200, localPart.statusCode.value(), "body=${localPart.body}")
        verify(mailClient).send(eq("matchuser@snu.ac.kr"), any(), any())
    }

    @Test
    fun `v1 파라미터가 잘못되면 레거시 오류 형식으로 400을 응답한다`() {
        val invalidSemester = v1Get("/v1/bookmarks?year=2026&semester=9", legacyToken)
        assertEquals(400, invalidSemester.statusCode.value())
        assertEquals(40001L, body(invalidSemester)["errcode"].asLong())
        assertTrue(body(invalidSemester).has("message"))
    }

    @Test
    fun `v1 error dto도 x-language를 따른다`() {
        val en = v1Get("/v1/tables/99999999", legacyToken, Language.EN)
        assertEquals(404, en.statusCode.value())
        assertEquals(40400L, body(en)["errcode"].asLong())
        assertEquals("Timetable not found", body(en)["title"].asString())
        assertEquals("That timetable doesn't exist", body(en)["displayMessage"].asString())

        val ko = v1Get("/v1/tables/99999999", legacyToken)
        assertEquals(40400L, body(ko)["errcode"].asLong())
        assertEquals("시간표 없음", body(ko)["title"].asString())
        assertEquals("존재하지 않는 시간표입니다", body(ko)["displayMessage"].asString())
    }

    @Test
    fun `ev 경로는 ev 에러 형식으로 응답한다`() {
        val notVerified =
            v1Post(
                "/v1/ev-service/v1/semester-lectures/$lectureId/evaluations",
                """{"content":"설명이 친절하고 과제 난이도도 적당한 좋은 강의입니다","grade_satisfaction":4.0,"teaching_skill":4.0,"gains":4.0,"life_balance":4.0,"rating":4.0}""",
                legacyToken,
            )
        assertEquals(403, notVerified.statusCode.value())
        assertTrue(body(notVerified).has("errcode"))
    }

    @Test
    fun `ev 경로도 x-language를 따른다`() {
        val user = userRepository.findByLocalIdAndActiveTrue("v1user")!!
        user.isEmailVerified = true
        userRepository.save(user)
        val courseId = courseRepository.findAll().single().id!!
        transactionTemplate.executeWithoutResult { courseRepository.refreshLatestLectures(listOf(courseId)) }

        val summary = body(v1Get("/v1/ev-service/v1/lectures/$courseId/evaluation-summary", legacyToken, Language.EN))
        assertEquals("Advanced Korean", summary["title"].asString())
        assertEquals("Hwang Hyeondong", summary["instructor"].asString())
        assertEquals("고급한국어", body(v1Get("/v1/ev-service/v1/lectures/$courseId/evaluation-summary", legacyToken))["title"].asString())

        val tags = body(v1Get("/v1/ev-service/v1/tags/main", legacyToken, Language.EN))["tags"]
        assertEquals("Easy A", tags.single { it["id"].asLong() == 4L }["name"].asString())

        val searched = body(v1Get("/v1/ev-service/v1/lectures?query=Advanced", legacyToken, Language.EN))["content"]
        assertEquals("Advanced Korean", searched.single()["title"].asString())
    }

    @Test
    fun `iOS 요청 필드명으로 북마크를 추가하고 삭제한다`() {
        val added = v1Send(HttpMethod.POST, "/v1/bookmarks/lecture", """{"lecture_id":"$lectureId"}""", legacyToken)
        assertEquals(200, added.statusCode.value(), "body=${added.body}")
        assertEquals(lectureId, body(v1Get("/v1/bookmarks?year=2026&semester=3", legacyToken))["lectures"][0]["_id"].asString())

        val removed = v1Send(HttpMethod.DELETE, "/v1/bookmarks/lecture", """{"lecture_id":"$lectureId"}""", legacyToken)
        assertEquals(200, removed.statusCode.value(), "body=${removed.body}")
        assertTrue(body(v1Get("/v1/bookmarks?year=2026&semester=3", legacyToken))["lectures"].isEmpty)
    }

    @Test
    fun `iOS 요청 필드명으로 비밀번호를 변경한다`() {
        val register = v1Post("/v1/auth/register_local", """{"id":"v1pwuser","password":"password1","email":"v1pw@snu.ac.kr"}""")
        val changed =
            v1Send(
                HttpMethod.PUT,
                "/v1/user/password",
                """{"old_password":"password1","new_password":"password2"}""",
                body(register)["token"].asString(),
            )
        assertEquals(200, changed.statusCode.value(), "body=${changed.body}")
        assertEquals(200, v1Post("/v1/auth/login_local", """{"id":"v1pwuser","password":"password2"}""").statusCode.value())
    }

    @Test
    fun `iOS 요청 필드명으로 직접 만든 강의의 시간을 추가하고 수정한다`() {
        val timetableId =
            body(v1Post("/v1/tables", """{"year":2026,"semester":3,"title":"커스텀"}""", legacyToken))[0]["_id"].asString()
        val added =
            v1Post(
                "/v1/tables/$timetableId/lecture",
                """{"course_title":"자율학습","class_time_json":[{"day":0,"place":"301-101","startMinute":600,"endMinute":660}]}""",
                legacyToken,
            )
        assertEquals(200, added.statusCode.value(), "body=${added.body}")
        val lecture = body(added)["lecture_list"][0]
        assertEquals(600, lecture["class_time_json"][0]["startMinute"].asInt())

        val modified =
            v1Send(
                HttpMethod.PUT,
                "/v1/tables/$timetableId/lecture/${lecture["_id"].asString()}",
                """{"class_time_json":[{"day":1,"place":"301-101","startMinute":720,"endMinute":780}]}""",
                legacyToken,
            )
        assertEquals(200, modified.statusCode.value(), "body=${modified.body}")
        assertEquals(720, body(modified)["lecture_list"][0]["class_time_json"][0]["startMinute"].asInt())
    }

    @Test
    fun `알림 목록은 _id를 문자열로 응답한다`() {
        notificationRepository.save(
            Notification(userId = userRepository.findByLocalIdAndActiveTrue("v1user")!!.id!!, title = "공지", message = "내용"),
        )

        val notification = body(v1Get("/v1/notification", legacyToken))[0]

        assertTrue(notification["_id"].isString)
        assertTrue(notification["_id"].asString().matches(Regex("[0-9a-f]{24}")))
        assertEquals(userId, notification["user_id"].asString())
    }

    @Test
    fun `v1 알림 목록은 딥링크의 v2 id를 ObjectId로 바꾸고 저장값은 유지한다`() {
        val owner = userRepository.findByLocalIdAndActiveTrue("v1user")!!.id!!
        val timetable =
            timetableRepository.save(
                Timetable(userId = owner, year = 2026, semester = Semester.AUTUMN, title = "딥링크 시간표", themeId = 2L, isPrimary = false),
            )
        val lecture = lectureRepository.findAll().single()
        val objectIdLink = "snutt-dev://timetable-lecture?timetableId=${timetable.idV1}&lectureId=${lecture.idV1}"
        val deeplinks =
            listOf(
                "snutt-dev://timetable-lecture?timetableId=${timetable.id}&lectureId=${lecture.id}",
                "snutt-dev://bookmarks?year=2026&semester=AUTUMN&lectureId=${lecture.id}",
                "snutt-dev://diary?lectureId=${lecture.id}&courseTitle=%EA%B3%A0%EA%B8%89%ED%95%9C%EA%B5%AD%EC%96%B4",
                "snutt-dev://diary?lectureId=${lecture.id!! + 1000}&courseTitle=x",
                objectIdLink,
                "snutt-dev://friends?openDrawer=true",
                "https://wafflestudio.com/?lectureId=${lecture.id}",
            )
        deeplinks.forEach { notificationRepository.save(Notification(userId = owner, title = "알림", message = "내용", deeplink = it)) }

        val notifications = body(v1Get("/v1/notification?limit=${deeplinks.size}", legacyToken))
        val received = (0 until notifications.size()).map { notifications[it].get("deeplink")?.asString() }.reversed()

        assertEquals(objectIdLink, received[0])
        assertEquals("snutt-dev://bookmarks?year=2026&semester=AUTUMN&lectureId=${lecture.idV1}", received[1])
        assertEquals(
            "snutt-dev://diary?lectureId=${lecture.idV1}&courseTitle=%EA%B3%A0%EA%B8%89%ED%95%9C%EA%B5%AD%EC%96%B4",
            received[2],
        )
        assertNull(received[3])
        assertEquals(deeplinks.drop(4), received.drop(4))
        assertEquals(deeplinks.toSet(), notificationRepository.findAll().map { it.deeplink }.toSet())
    }

    @Test
    fun `v1 알림 목록도 요청 언어를 따른다`() {
        notificationRepository.save(
            Notification(
                userId = userRepository.findByLocalIdAndActiveTrue("v1user")!!.id!!,
                title = "빈자리 알림",
                titleEn = "Vacancy alert",
                message = "빈자리가 생겼습니다",
                messageEn = "A seat has opened up",
            ),
        )

        val ko = body(v1Get("/v1/notification", legacyToken, Language.KO))[0]
        val en = body(v1Get("/v1/notification", legacyToken, Language.EN))[0]

        assertEquals("빈자리 알림", ko["title"].asString())
        assertEquals("빈자리가 생겼습니다", ko["message"].asString())
        assertEquals("Vacancy alert", en["title"].asString())
        assertEquals("A seat has opened up", en["message"].asString())
    }

    @Test
    fun `강의 일기장 질문의 id는 문자열로 응답한다`() {
        val classType = diaryDailyClassTypeRepository.save(DiaryDailyClassType(name = "수업듣기"))
        val question =
            diaryQuestionRepository.save(
                DiaryQuestion(question = "어땠나요?", shortQuestion = "어땠나", answerList = listOf("좋음"), shortAnswerList = listOf("좋")),
            )
        diaryQuestionTargetRepository.save(DiaryQuestionTarget(questionId = question.id!!, dailyClassTypeId = classType.id!!))
        v1Post("/v1/tables", """{"year":2026,"semester":3,"title":"대표"}""", legacyToken)

        val questionnaire =
            v1Post("/v1/diary/questionnaire", """{"lectureId":"$lectureId","dailyClassTypes":["수업듣기"]}""", legacyToken)

        assertEquals(200, questionnaire.statusCode.value(), "body=${questionnaire.body}")
        assertEquals(question.idV1, body(questionnaire)["questions"][0]["id"].asString())
        assertTrue(body(questionnaire)["questions"][0]["id"].isString)
    }

    @Test
    fun `v1 강의 일기장 작성은 yyyy-MM-dd classDate 를 받아 저장하고 내 기록에 내려주며 잘못된 날짜는 40029 로 거절한다`() {
        fun submit(classDate: String) =
            v1Post(
                "/v1/diary",
                """{"lectureId":"$lectureId","dailyClassTypes":[],"questionAnswers":[],"comment":"","classDate":"$classDate"}""",
                legacyToken,
            )

        // 2026-11-18 은 수요일 09:30 수업이 있는 날
        val submitted = submit("2026-11-18")
        assertEquals(200, submitted.statusCode.value(), "body=${submitted.body}")
        assertEquals("2026-11-18", body(v1Get("/v1/diary/my", legacyToken))[0]["submissions"][0]["classDate"].asString())

        val invalid = submit("2026-11-17")
        assertEquals(400, invalid.statusCode.value())
        assertEquals(40029, body(invalid)["errcode"].asInt())
        val duplicate = submit("2026-11-18")
        assertEquals(400, duplicate.statusCode.value())
        assertEquals(40028, body(duplicate)["errcode"].asInt())
        assertEquals("이미 이 수업의 강의 일기장을 작성했습니다", body(duplicate)["displayMessage"].asString())
    }

    @Test
    fun `v1 강의 일기장 작성 대상 후보 목록은 클라이언트 스펙대로 응답한다`() {
        val user = userRepository.findByLocalIdAndActiveTrue("v1user")!!
        val timetable =
            timetableRepository.findByUserIdAndYearAndSemesterAndIsPrimaryTrue(user.id!!, 2026, Semester.AUTUMN)
                ?: timetableRepository.save(
                    Timetable(userId = user.id!!, year = 2026, semester = Semester.AUTUMN, title = "대표", isPrimary = true),
                )
        val noClassTime =
            lectureRepository.save(
                Lecture(
                    year = 2026,
                    semester = Semester.AUTUMN,
                    courseNumber = "4190.210",
                    lectureNumber = "001",
                    courseTitle = "자료구조",
                    courseTitleEn = "Data Structures",
                ),
            )
        timetableLectureRepository.save(TimetableLecture(timetableId = timetable.id!!, lectureId = noClassTime.id))

        fun targets(language: Language?) =
            v1Get("/v1/diary/targets?year=2026&semester=3", legacyToken, language).also {
                assertEquals(200, it.statusCode.value(), "body=${it.body}")
            }

        val target = body(targets(null)).single()
        assertEquals(noClassTime.idV1, target["lectureId"].asString())
        assertEquals("자료구조", target["courseTitle"].asString())
        assertEquals(false, target["heldToday"].asBoolean())
        assertEquals(true, target["writable"].asBoolean())
        assertNull(target["lastClassDate"])
        assertEquals("Data Structures", body(targets(Language.EN)).single()["courseTitle"].asString())
        assertEquals(200, v1Get("/diary/targets?year=2026&semester=3", legacyToken).statusCode.value())
    }

    @Test
    fun `v1 어드민 강의 일기장 수업 날짜 백필은 채운 건수를 응답한다`() {
        val user = userRepository.findByLocalIdAndActiveTrue("v1user")!!
        user.isAdmin = true
        userRepository.save(user)
        diarySubmissionRepository.save(
            DiarySubmission(
                userId = user.id!!,
                year = 2026,
                semester = Semester.AUTUMN,
                lectureId = lectureRepository.findAll().single().id!!,
                courseTitle = "고급한국어",
                comment = "",
            ),
        )

        val backfill = v1Post("/v1/admin/diary/submissions/backfill-class-date", "", legacyToken)

        assertEquals(200, backfill.statusCode.value(), "body=${backfill.body}")
        assertEquals(1, body(backfill)["count"].asInt())
        assertEquals(0, body(v1Post("/v1/admin/diary/submissions/backfill-class-date", "", legacyToken))["count"].asInt())
        assertTrue(diarySubmissionRepository.findAll().single().classDate != null)
    }

    @Test
    fun `강의가 없는 학기의 태그 목록은 404로 응답한다`() {
        assertTrue(body(v1Get("/v1/tags/2026/3", legacyToken))["updated_at"].isNumber)
        assertEquals(404, v1Get("/v1/tags/2020/2", legacyToken).statusCode.value())
    }

    @Test
    fun `Android 3_12_4 이하에는 강의 일기장 기록 날짜를 오프셋 없이 응답한다`() {
        val submission =
            diarySubmissionRepository.save(
                DiarySubmission(
                    userId = userRepository.findByLocalIdAndActiveTrue("v1user")!!.id!!,
                    year = 2026,
                    semester = Semester.AUTUMN,
                    lectureId = lectureRepository.findAll().single().id!!,
                    courseTitle = "고급한국어",
                    comment = "",
                ),
            )
        val createdAt = checkNotNull(submission.createdAt)

        fun diaryDate(
            osType: String,
            appVersion: String,
        ): String =
            v1Client()
                .get()
                .uri("/v1/diary/my")
                .headers {
                    it.set("x-access-token", legacyToken)
                    it.set("x-os-type", osType)
                    it.set("x-app-version", appVersion)
                }.retrieve()
                .toEntity(String::class.java)
                .let { body(it)[0]["submissions"][0]["date"].asString() }

        val legacy = diaryDate("android", "3.12.4")
        assertEquals(createdAt, LocalDateTime.parse(legacy).toInstant(ZoneOffset.UTC))
        assertEquals(createdAt, Instant.parse(diaryDate("android", "3.13.0")))
        assertEquals(createdAt, Instant.parse(diaryDate("ios", "3.12.4")))
    }

    @Test
    fun `v1 내 테마 목록은 다시 게시한 테마를 PUBLISHED 하나로 보여주고 게시 취소하면 PRIVATE이 된다`() {
        val created =
            v1Post("/v1/themes", """{"name":"v1테마","colors":[{"bg":"#ffffff","fg":"#000000"}]}""", legacyToken)
        assertEquals(200, created.statusCode.value(), "body=${created.body}")
        val themeId = body(created)["id"].asString()

        fun myTheme() = body(v1Get("/v1/themes", legacyToken)).single { it["id"]?.asString() == themeId }

        assertEquals(
            200,
            v1Post("/v1/themes/$themeId/publish", """{"publishName":"첫게시","isAnonymous":false}""", legacyToken).statusCode.value(),
        )
        assertEquals(
            200,
            v1Post("/v1/themes/$themeId/publish", """{"publishName":"두번째","isAnonymous":true}""", legacyToken).statusCode.value(),
        )
        val published = myTheme()
        assertEquals("PUBLISHED", published["status"].asString())
        // 구 서버처럼 내 테마 목록에는 게시 정보를 싣지 않는다. 게시명은 마켓 목록에서만 보인다.
        assertTrue(published["publishInfo"] == null || published["publishInfo"].isNull, "publishInfo=${published["publishInfo"]}")
        val best = body(v1Get("/v1/themes/best?page=1", legacyToken))["content"]
        assertEquals(listOf("두번째"), best.toList().map { it["publishInfo"]["publishName"].asString() })

        val unpublished = v1Send(HttpMethod.DELETE, "/v1/themes/$themeId/publish", null, legacyToken)
        assertEquals(200, unpublished.statusCode.value(), "body=${unpublished.body}")
        assertEquals("PRIVATE", myTheme()["status"].asString())
    }

    @Test
    fun `사용자 테마 시간표에서 colorIndex 를 받으면 v1처럼 색은 두고 번호만 저장하고 팔레트 밖 번호는 거부한다`() {
        val timetableId =
            body(v1Post("/v1/tables", """{"year":2026,"semester":3,"title":"테마"}""", legacyToken))[0]["_id"].asString()
        val oldPalette = listOf("#222222" to "#EEEEEE", "#444444" to "#DDDDDD")
        val theme =
            v1Post(
                "/v1/themes",
                """{"name":"두 색","colors":[{"bg":"#222222","fg":"#EEEEEE"},{"bg":"#444444","fg":"#DDDDDD"}]}""",
                legacyToken,
            )
        assertEquals(200, theme.statusCode.value(), "body=${theme.body}")
        val themeId = body(theme)["id"].asString()
        val themed = v1Send(HttpMethod.PUT, "/v1/tables/$timetableId/theme", """{"themeId":"$themeId"}""", legacyToken)
        assertEquals(200, themed.statusCode.value(), "body=${themed.body}")
        val added = v1Post("/v1/tables/$timetableId/lecture/$lectureId", "{}", legacyToken)
        assertEquals(200, added.statusCode.value(), "body=${added.body}")
        val entryId = body(added)["lecture_list"][0]["_id"].asString()
        val before = colorOf(body(added)["lecture_list"][0])
        val slot = oldPalette.indexOf(before)
        assertTrue(slot >= 0, "color=$before")

        val overPalette = v1Send(HttpMethod.PUT, "/v1/tables/$timetableId/lecture/$entryId", """{"colorIndex":9}""", legacyToken)
        assertEquals(400, overPalette.statusCode.value(), "body=${overPalette.body}")
        assertEquals(40002, body(overPalette)["errcode"].asInt())

        val modified = v1Send(HttpMethod.PUT, "/v1/tables/$timetableId/lecture/$entryId", """{"colorIndex":2}""", legacyToken)
        assertEquals(200, modified.statusCode.value(), "body=${modified.body}")
        for (lecture in listOf(body(modified)["lecture_list"][0], body(v1Get("/v1/tables/$timetableId", legacyToken))["lecture_list"][0])) {
            assertEquals(2, lecture["colorIndex"].asInt())
            assertEquals(before, colorOf(lecture))
        }

        val newPalette = listOf("#333333" to "#CCCCCC", "#555555" to "#BBBBBB")
        val recolored =
            v1Send(
                HttpMethod.PATCH,
                "/v1/themes/$themeId",
                """{"colors":[{"bg":"#333333","fg":"#CCCCCC"},{"bg":"#555555","fg":"#BBBBBB"}]}""",
                legacyToken,
            )
        assertEquals(200, recolored.statusCode.value(), "body=${recolored.body}")
        val followed = body(v1Get("/v1/tables/$timetableId", legacyToken))["lecture_list"][0]
        assertEquals(2, followed["colorIndex"].asInt())
        assertEquals(newPalette[slot], colorOf(followed))

        val direct =
            v1Send(
                HttpMethod.PUT,
                "/v1/tables/$timetableId/lecture/$entryId",
                """{"colorIndex":0,"color":{"bg":"#123456","fg":"#FFFFFF"}}""",
                legacyToken,
            )
        assertEquals(200, direct.statusCode.value(), "body=${direct.body}")
        val cleared = body(v1Get("/v1/tables/$timetableId", legacyToken))["lecture_list"][0]
        assertEquals(0, cleared["colorIndex"].asInt())
        assertEquals("#123456" to "#FFFFFF", colorOf(cleared))
    }

    @Test
    fun `사용자 테마 시간표에서 colorIndex 로 직접 강의를 추가하고 테마 색이 줄어도 인덱스를 맞춘다`() {
        val timetableId =
            body(v1Post("/v1/tables", """{"year":2026,"semester":3,"title":"직접"}""", legacyToken))[0]["_id"].asString()
        val theme =
            v1Post(
                "/v1/themes",
                """{"name":"두 색","colors":[{"bg":"#222222","fg":"#EEEEEE"},{"bg":"#444444","fg":"#DDDDDD"}]}""",
                legacyToken,
            )
        val themeId = body(theme)["id"].asString()
        v1Send(HttpMethod.PUT, "/v1/tables/$timetableId/theme", """{"themeId":"$themeId"}""", legacyToken)

        val added = v1Post("/v1/tables/$timetableId/lecture", """{"course_title":"직접 강의","colorIndex":2}""", legacyToken)
        assertEquals(200, added.statusCode.value(), "body=${added.body}")
        val custom = body(added)["lecture_list"].single { it["course_title"].asString() == "직접 강의" }
        assertEquals(2, custom["colorIndex"].asInt())
        assertEquals("#444444" to "#DDDDDD", colorOf(custom))

        val recolored =
            v1Send(
                HttpMethod.PATCH,
                "/v1/themes/$themeId",
                """{"colors":[{"bg":"#333333","fg":"#CCCCCC"},{"bg":"#555555","fg":"#BBBBBB"}]}""",
                legacyToken,
            )
        assertEquals(200, recolored.statusCode.value(), "body=${recolored.body}")
        val followed =
            body(
                v1Get("/v1/tables/$timetableId", legacyToken),
            )["lecture_list"].single { it["course_title"].asString() == "직접 강의" }
        assertEquals(2, followed["colorIndex"].asInt())
        assertEquals("#555555" to "#BBBBBB", colorOf(followed))

        val shrunk =
            v1Send(
                HttpMethod.PATCH,
                "/v1/themes/$themeId",
                """{"colors":[{"bg":"#111111","fg":"#EEEEEE"}]}""",
                legacyToken,
            )
        assertEquals(200, shrunk.statusCode.value(), "body=${shrunk.body}")
        val normalized =
            body(v1Get("/v1/tables/$timetableId", legacyToken))["lecture_list"].single {
                it["course_title"].asString() ==
                    "직접 강의"
            }
        assertEquals(1, normalized["colorIndex"].asInt())
        assertEquals("#111111" to "#EEEEEE", colorOf(normalized))
    }

    @Test
    fun `사용자 테마에 같은 색이 둘일 때도 직접 강의의 팔레트 슬롯을 유지하고 축소 시 색상 번호를 맞춘다`() {
        val timetableId =
            body(v1Post("/v1/tables", """{"year":2026,"semester":3,"title":"중복 색"}""", legacyToken))[0]["_id"].asString()
        val theme =
            v1Post(
                "/v1/themes",
                """{"name":"같은 두 색","colors":[{"bg":"#111111","fg":"#EEEEEE"},{"bg":"#111111","fg":"#EEEEEE"}]}""",
                legacyToken,
            )
        val themeId = body(theme)["id"].asString()
        v1Send(HttpMethod.PUT, "/v1/tables/$timetableId/theme", """{"themeId":"$themeId"}""", legacyToken)

        val added = v1Post("/v1/tables/$timetableId/lecture", """{"course_title":"직접 강의","colorIndex":1}""", legacyToken)
        assertEquals(200, added.statusCode.value(), "body=${added.body}")
        val custom = body(added)["lecture_list"].single { it["course_title"].asString() == "직접 강의" }
        assertEquals(1, custom["colorIndex"].asInt())
        assertEquals("#111111" to "#EEEEEE", colorOf(custom))

        v1Send(
            HttpMethod.PATCH,
            "/v1/themes/$themeId",
            """{"colors":[{"bg":"#222222","fg":"#EEEEEE"},{"bg":"#333333","fg":"#EEEEEE"}]}""",
            legacyToken,
        )
        val recolored =
            body(v1Get("/v1/tables/$timetableId", legacyToken))["lecture_list"].single {
                it["course_title"].asString() ==
                    "직접 강의"
            }
        assertEquals(1, recolored["colorIndex"].asInt())
        assertEquals("#222222" to "#EEEEEE", colorOf(recolored))

        val entryId = recolored["_id"].asString()
        val edited = v1Send(HttpMethod.PUT, "/v1/tables/$timetableId/lecture/$entryId", """{"colorIndex":2}""", legacyToken)
        assertEquals(200, edited.statusCode.value(), "body=${edited.body}")
        v1Send(
            HttpMethod.PATCH,
            "/v1/themes/$themeId",
            """{"colors":[{"bg":"#444444","fg":"#EEEEEE"}]}""",
            legacyToken,
        )
        val shrunk = body(v1Get("/v1/tables/$timetableId", legacyToken))["lecture_list"].single { it["course_title"].asString() == "직접 강의" }
        assertEquals(1, shrunk["colorIndex"].asInt())
        assertEquals("#444444" to "#EEEEEE", colorOf(shrunk))
    }

    private fun colorOf(lecture: JsonNode): Pair<String, String> = lecture["color"]["bg"].asString() to lecture["color"]["fg"].asString()

    @Test
    fun `같은 이름 설정이 여럿이면 v1 은 먼저 만든 설정을, v2 는 나중 설정을 쓴다`() {
        clientConfigService.postConfig(
            "notice",
            ClientConfigWriteRequest(value = jsonMapper.readTree("""{"visible":false}"""), osType = OsType.IOS),
        )
        clientConfigService.postConfig(
            "notice",
            ClientConfigWriteRequest(value = jsonMapper.readTree("""{"visible":true}"""), osType = OsType.IOS),
        )

        val v1 =
            v1Client()
                .get()
                .uri("/v1/configs")
                .header("x-os-type", "ios")
                .header("x-app-version", "3.5.0")
                .retrieve()
                .toEntity(String::class.java)
        assertEquals(200, v1.statusCode.value(), "body=${v1.body}")
        assertEquals(false, body(v1)["notice"]["visible"].asBoolean())

        val v2 =
            client()
                .get()
                .uri("/v2/configs")
                .header("x-os-type", "ios")
                .header("x-app-version", "3.5.0")
                .retrieve()
                .toEntity(String::class.java)
        assertEquals(200, v2.statusCode.value(), "body=${v2.body}")
        assertEquals(true, body(v2)["notice"]["visible"].asBoolean())
    }

    companion object {
        private val BLANK_CATALOG_FIELDS = listOf("academic_year", "category", "classification", "department", "instructor", "remark")
    }
}

package com.wafflestudio.snutt.api.v1compat

import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.domain.lecture.model.Lecture
import com.wafflestudio.snutt.core.domain.notification.model.Notification
import com.wafflestudio.snutt.core.domain.notification.model.NotificationType
import com.wafflestudio.snutt.core.domain.notification.repository.NotificationRepository
import com.wafflestudio.snutt.core.domain.user.repository.UserRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.sql.Timestamp

/**
 * 구앱·강의평 웹이 캐시해 둔 id로 전환 뒤에 호출할 때.
 * - EV id(강의평 웹 URL의 lecture id, 강의평 id)는 이관이 그대로 보존한다(CourseStep: EV lecture id = course id, EvaluationStep).
 * - SNUTT id(Mongo ObjectId hex)는 이관이 각 행의 idv1에 그대로 보존하고, v1compat은 요청·응답에 ObjectId를 쓴다(#83).
 *   캐시된 ObjectId는 전환 뒤에도 같은 리소스를 가리키고, 없는 ObjectId나 v2 숫자 id는 v1 에러 형식의 not found로 실패한다.
 * - 알림 딥링크의 ObjectId는 이관이 v2 숫자 id로 바꿔 쓴다(NotificationStep). 구앱은 `POST /v1/deeplinks/resolve`로 ObjectId를 받는다.
 */
class IdContinuityScenarioTest : AbstractV1CompatTest() {
    @Autowired
    lateinit var userRepository: UserRepository

    @Autowired
    lateinit var notificationRepository: NotificationRepository

    private val legacyEvLectureId = 7_301L
    private val legacyEvaluationId = 55_501L

    private fun seedMigratedEv(authorId: Long): Lecture {
        val now = Timestamp.from(clock.instant())
        jdbcTemplate.update(
            "INSERT INTO course (id, course_number, instructor, title, eval_count, avg_rating, avg_grade_satisfaction, " +
                "avg_teaching_skill, avg_gains, avg_life_balance, created_at, updated_at) " +
                "VALUES (?, '4190.310', '이교수', '운영체제', 1, 4.0, 3.0, 5.0, 4.0, 2.0, ?, ?)",
            legacyEvLectureId,
            now,
            now,
        )
        val autumn = fixtures.coursebook(2026, Semester.AUTUMN)
        val lecture =
            fixtures.lecture(autumn, courseTitle = "운영체제", courseNumber = "4190.310") {
                instructor = "이교수"
                courseId = legacyEvLectureId
            }
        jdbcTemplate.update("UPDATE course SET latest_lecture_id = ? WHERE id = ?", lecture.id, legacyEvLectureId)
        jdbcTemplate.update(
            "INSERT INTO evaluation (id, course_id, user_id, year, semester, content, grade_satisfaction, teaching_skill, gains, " +
                "life_balance, rating, is_hidden, is_reported, from_snuev, created_at, updated_at) " +
                "VALUES (?, ?, ?, 2025, 3, '이관된 강의평입니다. 과제가 많아요', 3.0, 5.0, 4.0, 2.0, 4.0, FALSE, FALSE, TRUE, ?, ?)",
            legacyEvaluationId,
            legacyEvLectureId,
            authorId,
            now,
            now,
        )
        return lecture
    }

    @Test
    fun `강의평 웹이 캐시한 EV lecture id와 강의평 id는 이관 뒤에도 같은 대상을 가리킨다`() {
        val author = migratedUser("evauthor")
        val reader = migratedUser("evreader")
        val lecture = seedMigratedEv(author.id)

        val summary = body(v1Get("/ev-service/v1/lectures/$legacyEvLectureId/evaluation-summary", reader.token))
        assertEquals(legacyEvLectureId, summary["id"].asLong())
        assertEquals("운영체제", summary["title"].asString())
        assertEquals(4.0, summary["evaluation"]["avg_rating"].asDouble())

        val evaluations = body(v1Get("/ev-service/v1/lectures/$legacyEvLectureId/evaluations", reader.token))["content"]
        assertEquals(listOf(legacyEvaluationId), evaluations.items().map { it["id"].asLong() })

        val evaluation = body(v1Get("/ev-service/v1/evaluations/$legacyEvaluationId", author.token))
        assertEquals("이관된 강의평입니다. 과제가 많아요", evaluation["content"].asString())
        assertEquals(true, evaluation["from_snuev"].asBoolean())
        assertEquals(true, evaluation["is_modifiable"].asBoolean())
        assertEquals(false, body(v1Get("/ev-service/v1/evaluations/$legacyEvaluationId", reader.token))["is_modifiable"].asBoolean())

        // 앱 강의 상세의 강의평 요약도 같은 EV lecture id를 준다(Android는 이 값으로 강의평 웹을 연다)
        val appSummary = body(v1Get("/v1/ev/lectures/${lecture.idV1}/summary", reader.token))
        assertEquals(legacyEvLectureId.toString(), appSummary["evLectureId"].asString())
    }

    @Test
    fun `구앱이 캐시한 ObjectId는 이관 뒤에도 같은 시간표와 강의를 가리킨다`() {
        val migrated = migratedUser("hexcaller")
        val user = userRepository.findById(migrated.id).get()
        val autumn = fixtures.coursebook(2026, Semester.AUTUMN)
        val timetable = fixtures.timetable(user, autumn, title = "이관된 시간표")
        val lecture = fixtures.lecture(autumn, courseTitle = "운영체제")
        val timetableLecture = fixtures.addLecture(timetable, lecture)

        val legacy = v1Get("/v1/tables/${timetable.idV1}", migrated.token)
        assertEquals(200, legacy.statusCode.value(), "body=${legacy.body}")
        assertEquals(timetable.idV1, body(legacy)["_id"].asString())
        assertEquals(migrated.idV1, body(legacy)["user_id"].asString())
        val item = body(legacy)["lecture_list"].items().single()
        assertEquals(timetableLecture.idV1, item["_id"].asString())
        assertEquals(lecture.idV1, item["lecture_id"].asString())

        // 캐시된 id로 고치면 v2에서 같은 시간표가 바뀐다
        assertEquals(200, v1Put("/v1/tables/${timetable.idV1}", """{"title":"구앱이 고친 제목"}""", migrated.token).statusCode.value())
        assertEquals(
            "구앱이 고친 제목",
            jdbcTemplate.queryForObject("SELECT title FROM timetable WHERE id = ?", String::class.java, timetable.id),
        )
        val bookmarked = v1Post("/v1/bookmarks/lecture", """{"lecture_id":"${lecture.idV1}"}""", migrated.token)
        assertEquals(200, bookmarked.statusCode.value(), "body=${bookmarked.body}")
        assertEquals(true, body(v1Get("/v1/bookmarks/lectures/${lecture.idV1}/state", migrated.token))["exists"].asBoolean())
    }

    @Test
    fun `없는 ObjectId나 v2 숫자 id로 호출하면 v1 에러 형식으로 결정적으로 실패한다`() {
        val migrated = migratedUser("hexmissing")
        val user = userRepository.findById(migrated.id).get()
        val autumn = fixtures.coursebook(2026, Semester.AUTUMN)
        val timetable = fixtures.timetable(user, autumn)
        val tableId = timetable.idV1
        val unknown = "65f1c2a9e4b0d3a1f2c3b4d5" // 어느 행의 idv1도 아닌 ObjectId

        // 마지막으로 본 시간표 id: 404 40400(시간표 없음)이면 앱이 목록을 다시 받는다
        assertV1Error(v1Get("/v1/tables/$unknown", migrated.token), 404, 40400)
        assertV1Error(v1Get("/v1/tables/${timetable.id}", migrated.token), 404, 40400)
        assertV1Error(v1Put("/v1/tables/$unknown", """{"title":"x"}""", migrated.token), 404, 40400)
        assertV1Error(v1Post("/v1/tables/$tableId/lecture/$unknown", "{}", migrated.token), 404, 0x4003)
        assertV1Error(v1Delete("/v1/tables/$tableId/lecture/$unknown", migrated.token), 404, 0x4005)
        assertV1Error(v1Get("/v1/ev/lectures/$unknown/summary", migrated.token), 404, 40407)
        assertV1Error(v1Post("/v1/vacancy-notifications/lectures/$unknown", "{}", migrated.token), 404, 0x4003)
        assertV1Error(v1Post("/v1/bookmarks/lecture", """{"lecture_id":"$unknown"}""", migrated.token), 404, 0x4003)
        // 실패한 요청이 데이터를 바꾸지 않았다
        val tables = body(v1Get("/v1/tables", migrated.token)).items()
        assertEquals(listOf(tableId), tables.map { it["_id"].asString() })
        assertEquals(timetable.title, tables.single()["title"].asString())
    }

    @Test
    fun `이관된 알림의 딥링크는 새 id를 담아 그대로 내려간다`() {
        val migrated = migratedUser("deeplinkuser")
        val rewritten = "snutt://timetable-lecture?timetableId=12&lectureId=34"
        notificationRepository.save(
            Notification(
                userId = migrated.id,
                title = "수강편람 업데이트",
                message = "강의가 변경되었습니다",
                type = NotificationType.LECTURE_UPDATE,
                deeplink = rewritten,
            ),
        )

        val notification = body(v1Get("/v1/notification", migrated.token)).items().single()

        assertEquals(rewritten, notification["deeplink"].asString())
        assertEquals(NotificationType.LECTURE_UPDATE.value, notification["type"].asInt())
        assertEquals(migrated.idV1, notification["user_id"].asString())
        assertFalse(Regex("[0-9a-fA-F]{24}").containsMatchIn(notification["deeplink"].asString()))
    }
}

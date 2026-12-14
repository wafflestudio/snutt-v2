package com.wafflestudio.snutt.api.v1compat

import com.wafflestudio.snutt.api.AbstractApiIntegrationTest
import com.wafflestudio.snutt.api.testutil.legacyApiKey
import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.domain.coursebook.model.Coursebook
import com.wafflestudio.snutt.core.domain.coursebook.repository.CoursebookRepository
import com.wafflestudio.snutt.core.domain.lecture.model.Lecture
import com.wafflestudio.snutt.core.domain.lecture.repository.LectureRepository
import com.wafflestudio.snutt.core.domain.theme.model.ColorSet
import com.wafflestudio.snutt.core.domain.theme.model.TimetableTheme
import com.wafflestudio.snutt.core.domain.theme.repository.TimetableThemeRepository
import com.wafflestudio.snutt.core.domain.user.model.User
import com.wafflestudio.snutt.core.domain.user.repository.UserRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpMethod
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.web.client.RestClient
import java.sql.Timestamp
import java.time.Instant

// 구앱은 목록의 id와 순서를 캐시하므로 v1compat 목록은 구 서버와 같은 순서로 응답해야 한다.
class V1CompatOrderTest : AbstractApiIntegrationTest() {
    @Autowired
    lateinit var coursebookRepository: CoursebookRepository

    @Autowired
    lateinit var lectureRepository: LectureRepository

    @Autowired
    lateinit var timetableThemeRepository: TimetableThemeRepository

    @Autowired
    lateinit var userRepository: UserRepository

    @Autowired
    lateinit var jdbcTemplate: JdbcTemplate

    private fun v1Send(
        method: HttpMethod,
        uri: String,
        body: String?,
        legacyToken: String,
    ): ResponseEntity<String> {
        val spec =
            RestClient
                .builder()
                .baseUrl("http://localhost:$port")
                .defaultStatusHandler({ true }) { _, _ -> }
                .defaultHeader("x-access-apikey", legacyApiKey("android", "0"))
                .defaultHeader("Content-Type", "application/json")
                .defaultHeader("x-access-token", legacyToken)
                .build()
                .method(method)
                .uri(uri)
        body?.let { spec.body(it) }
        return spec.retrieve().toEntity(String::class.java)
    }

    private fun v1Get(
        uri: String,
        legacyToken: String,
    ): ResponseEntity<String> = v1Send(HttpMethod.GET, uri, null, legacyToken).also { assertEquals(200, it.statusCode.value(), it.body) }

    private fun register(localId: String): Pair<String, User> {
        val registered =
            RestClient
                .builder()
                .baseUrl("http://localhost:$port")
                .defaultStatusHandler({ true }) { _, _ -> }
                .defaultHeader("x-access-apikey", legacyApiKey("android", "0"))
                .defaultHeader("Content-Type", "application/json")
                .build()
                .post()
                .uri("/v1/auth/register_local")
                .body("""{"id":"$localId","password":"password1","email":"$localId@snu.ac.kr"}""")
                .retrieve()
                .toEntity(String::class.java)
        assertEquals(200, registered.statusCode.value(), registered.body)
        return body(registered)["token"].asString() to userRepository.findByLocalIdAndActiveTrue(localId)!!
    }

    private fun saveLecture(courseNumber: String): Lecture =
        lectureRepository.save(
            Lecture(
                year = 2026,
                semester = Semester.AUTUMN,
                courseNumber = courseNumber,
                lectureNumber = "001",
                courseTitle = "강의 $courseNumber",
                instructor = "교수",
                department = "학과",
                academicYear = "1학년",
                category = "",
                classification = "전선",
                credit = 3,
                quota = 20,
            ),
        )

    @Test
    fun `북마크는 담은 순서로 응답한다`() {
        coursebookRepository.save(Coursebook(year = 2026, semester = Semester.AUTUMN))
        val first = saveLecture("100.001")
        val second = saveLecture("100.002")
        val (token, _) = register("bookmarker")

        listOf(second, first).forEach {
            val added = v1Send(HttpMethod.POST, "/v1/bookmarks/lecture", """{"lecture_id":"${it.idV1}"}""", token)
            assertEquals(200, added.statusCode.value(), added.body)
        }

        val lectures = body(v1Get("/v1/bookmarks?year=2026&semester=3", token))["lectures"]
        assertEquals(listOf(second.idV1, first.idV1), lectures.values().map { it["_id"].asString() })
    }

    @Test
    fun `테마 목록은 기본 테마 뒤에 사용자 테마를 최근 수정 순으로 응답한다`() {
        val (token, me) = register("themer")
        val colors = listOf(ColorSet("#111111", "#EEEEEE"))
        val stale = timetableThemeRepository.save(TimetableTheme(userId = me.id!!, name = "예전 테마", colors = colors))
        val fresh = timetableThemeRepository.save(TimetableTheme(userId = me.id!!, name = "최근 테마", colors = colors))
        setTimestamp("timetable_theme", "updated_at", stale.id!!, Instant.parse("2026-03-02T00:00:00Z"))
        setTimestamp("timetable_theme", "updated_at", fresh.id!!, Instant.parse("2026-03-03T00:00:00Z"))

        val themes = body(v1Get("/v1/themes", token)).values().toList()
        val builtinCount = themes.count { !it["isCustom"].asBoolean() }
        assertEquals(List(builtinCount) { false }, themes.take(builtinCount).map { it["isCustom"].asBoolean() })
        assertEquals(listOf(fresh.idV1, stale.idV1), themes.drop(builtinCount).map { it["id"].asString() })
    }

    @Test
    fun `시간표 목록은 v1 ObjectId 순으로 응답한다`() {
        coursebookRepository.save(Coursebook(year = 2026, semester = Semester.AUTUMN))
        val (token, _) = register("tabler")
        val created =
            listOf("첫째", "둘째", "셋째").map { title ->
                val added = v1Send(HttpMethod.POST, "/v1/tables", """{"year":2026,"semester":3,"title":"$title"}""", token)
                assertEquals(200, added.statusCode.value(), added.body)
                body(added).values().first { it["title"].asString() == title }["_id"].asString()
            }
        // 이관된 시간표는 v2 id 순서와 v1 ObjectId 순서가 다를 수 있다. v2 id 순과 반대로 v1 ObjectId를 매긴다.
        val reversedObjectIds = listOf("650000000000000000000003", "650000000000000000000002", "650000000000000000000001")
        created.zip(reversedObjectIds).forEach { (idV1, objectId) ->
            jdbcTemplate.update("UPDATE timetable SET idv1 = ? WHERE idv1 = ?", objectId, idV1)
        }
        val expected = reversedObjectIds.reversed()

        assertEquals(expected, body(v1Get("/v1/tables", token)).values().map { it["_id"].asString() }.filter { it in expected })
        assertEquals(expected, body(v1Get("/v1/tables/2026/3", token)).values().map { it["_id"].asString() }.filter { it in expected })
        val renamed = v1Send(HttpMethod.PUT, "/v1/tables/${expected[0]}", """{"title":"이름 바꿈"}""", token)
        assertEquals(200, renamed.statusCode.value(), renamed.body)
        assertEquals(expected, body(renamed).values().map { it["_id"].asString() }.filter { it in expected })
    }

    private fun setTimestamp(
        table: String,
        column: String,
        id: Long,
        value: Instant,
    ) {
        jdbcTemplate.update("UPDATE `$table` SET $column = ? WHERE id = ?", Timestamp.from(value), id)
    }
}

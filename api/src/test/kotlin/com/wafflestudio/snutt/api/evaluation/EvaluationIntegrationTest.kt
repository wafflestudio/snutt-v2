package com.wafflestudio.snutt.api.evaluation

import com.wafflestudio.snutt.api.AbstractApiIntegrationTest
import com.wafflestudio.snutt.api.error.problemType
import com.wafflestudio.snutt.api.testutil.saveLectureWithTimes
import com.wafflestudio.snutt.core.common.client.Language
import com.wafflestudio.snutt.core.common.enums.DayOfWeek
import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.domain.evaluation.model.Course
import com.wafflestudio.snutt.core.domain.evaluation.model.Evaluation
import com.wafflestudio.snutt.core.domain.evaluation.model.EvaluationLike
import com.wafflestudio.snutt.core.domain.evaluation.repository.CourseRepository
import com.wafflestudio.snutt.core.domain.evaluation.repository.EvaluationLikeRepository
import com.wafflestudio.snutt.core.domain.evaluation.repository.EvaluationRepository
import com.wafflestudio.snutt.core.domain.evaluation.service.CourseAggregateUpdater
import com.wafflestudio.snutt.core.domain.lecture.model.ClassPlaceAndTime
import com.wafflestudio.snutt.core.domain.lecture.model.Lecture
import com.wafflestudio.snutt.core.domain.lecture.repository.LectureClassTimeRepository
import com.wafflestudio.snutt.core.domain.lecture.repository.LectureRepository
import com.wafflestudio.snutt.core.domain.user.model.User
import com.wafflestudio.snutt.core.domain.user.repository.UserRepository
import com.wafflestudio.snutt.v1compat.auth.LegacyTokenService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.transaction.support.TransactionTemplate

class EvaluationIntegrationTest : AbstractApiIntegrationTest() {
    @Autowired
    lateinit var courseRepository: CourseRepository

    @Autowired
    lateinit var legacyTokenService: LegacyTokenService

    @Autowired
    lateinit var lectureRepository: LectureRepository

    @Autowired
    lateinit var lectureClassTimeRepository: LectureClassTimeRepository

    @Autowired
    lateinit var evaluationRepository: EvaluationRepository

    @Autowired
    lateinit var evaluationLikeRepository: EvaluationLikeRepository

    @Autowired
    lateinit var userRepository: UserRepository

    @Autowired
    lateinit var courseAggregateUpdater: CourseAggregateUpdater

    @Autowired
    lateinit var transactionTemplate: TransactionTemplate

    private lateinit var verifiedToken: String
    private lateinit var unverifiedToken: String
    private lateinit var secondVerifiedToken: String
    private var lectureId: Long = 0L
    private var courseId: Long = 0L

    @BeforeEach
    fun seed() {
        val course =
            courseRepository.save(
                Course(
                    courseNumber = "M1522.004700",
                    instructor = "Chenglin Fan",
                    title = "계산이론연구 (Theoretical Foundation of AI)",
                ),
            )
        courseId = course.id!!
        lectureId =
            saveLectureWithTimes(
                lectureRepository,
                lectureClassTimeRepository,
                Lecture(
                    year = 2026,
                    semester = Semester.AUTUMN,
                    courseNumber = "M1522.004700",
                    lectureNumber = "001",
                    courseTitle = "계산이론연구 (Theoretical Foundation of AI)",
                    instructor = "Chenglin Fan",
                    department = "컴퓨터공학부",
                    academicYear = "석박사통합",
                    classification = "전선",
                    credit = 3,
                    quota = 10,
                    courseId = courseId,
                    courseTitleEn = "Theoretical Foundation of AI",
                    classificationEn = "Major Elective",
                ),
                listOf(
                    ClassPlaceAndTime(DayOfWeek.MONDAY, "302-107", 930, 1005),
                    ClassPlaceAndTime(DayOfWeek.WEDNESDAY, "302-107", 930, 1005),
                ),
            ).id!!
        val cursorCourse = courseRepository.save(Course(courseNumber = "2114.408A", instructor = "임하진", title = "HCI이론 및 실습"))
        lectureRepository.save(
            Lecture(
                year = 2026,
                semester = Semester.AUTUMN,
                courseNumber = "2114.408A",
                lectureNumber = "001",
                courseTitle = "HCI이론 및 실습",
                instructor = "임하진",
                department = "언론정보학과(연합전공 정보문화학)",
                academicYear = "4학년",
                classification = "전필",
                credit = 3,
                quota = 25,
                courseId = cursorCourse.id,
                courseTitleEn = "HCI Theory and Practice",
                instructorEn = "Lim Hajin",
            ),
        )

        verifiedToken = register("evaluser1")
        unverifiedToken = register("evaluser2")
        secondVerifiedToken = register("evaluser3")
        setEmailVerified("evaluser1")
        setEmailVerified("evaluser3")
    }

    private fun setEmailVerified(localId: String) {
        val user = userRepository.findByLocalIdAndActiveTrue(localId)!!
        user.isEmailVerified = true
        userRepository.save(user)
    }

    private fun evalBody(
        content: String = "설명이 친절하고 과제 난이도도 적당한 좋은 강의입니다",
        rating: Double = 4.5,
    ) = """{"content":"$content","gradeSatisfaction":4.0,"teachingSkill":4.5,"gains":3.5,"lifeBalance":4.0,"rating":$rating}"""

    @Test
    fun `이메일 미인증 사용자는 강의평을 쓸 수 없다`() {
        val response = post("/v2/lectures/$lectureId/evaluations", evalBody(), unverifiedToken)
        assertEquals(403, response.statusCode.value())
    }

    @Test
    fun `강의평 생성과 course 집계 갱신`() {
        val response = post("/v2/lectures/$lectureId/evaluations", evalBody(rating = 4.5), verifiedToken)
        assertEquals(200, response.statusCode.value())
        assertEquals(4.5, body(response)["rating"].asDouble())

        val course = courseRepository.findAll().first { it.courseNumber == "M1522.004700" }
        assertEquals(1, course.evalCount)
        assertEquals(4.5, course.avgRating)
    }

    @Test
    fun `중복 강의평은 거부된다`() {
        post("/v2/lectures/$lectureId/evaluations", evalBody(), verifiedToken)
        val duplicate = post("/v2/lectures/$lectureId/evaluations", evalBody(), verifiedToken)
        assertEquals(409, duplicate.statusCode.value())
    }

    @Test
    fun `개강 전 학기 강좌는 강의평 등록과 학기 변경이 거절되고 상세 목록에서 빠진다`() {
        val futureYear =
            java.time.LocalDate
                .now(java.time.ZoneId.of("Asia/Seoul"))
                .year + 2
        val futureLectureId =
            saveLectureWithTimes(
                lectureRepository,
                lectureClassTimeRepository,
                Lecture(
                    year = futureYear,
                    semester = Semester.SPRING,
                    courseNumber = "FUTURE.001",
                    lectureNumber = "001",
                    courseTitle = "미래학기강좌",
                    instructor = "미래교수",
                    department = "컴퓨터공학부",
                    credit = 4,
                    courseId = courseId,
                ),
                listOf(ClassPlaceAndTime(DayOfWeek.MONDAY, "301", 600, 675)),
            ).id!!
        transactionTemplate.executeWithoutResult { courseRepository.refreshLatestLectures(listOf(courseId)) }

        val create = post("/v2/lectures/$futureLectureId/evaluations", evalBody(), verifiedToken)
        assertEquals(400, create.statusCode.value())
        assertEquals(ErrorType.EVALUATION_SEMESTER_NOT_STARTED.problemType.toString(), body(create)["type"].asString())

        val created = post("/v2/lectures/$lectureId/evaluations", evalBody(), verifiedToken)
        assertEquals(200, created.statusCode.value())
        val evaluationId = body(created)["id"].asLong()
        val move = patch("/v2/evaluations/$evaluationId", """{"lectureId":$futureLectureId}""", verifiedToken)
        assertEquals(400, move.statusCode.value())
        assertEquals(ErrorType.EVALUATION_SEMESTER_NOT_STARTED.problemType.toString(), body(move)["type"].asString())

        val detail = body(get("/v2/courses/$courseId", verifiedToken))["lectures"].values().map { it["id"].asLong() }
        assertTrue(lectureId in detail)
        assertTrue(futureLectureId !in detail)

        val v1Token = legacyTokenService.issue(userRepository.findByLocalIdAndActiveTrue("evaluser1")!!)
        val v1Move =
            client()
                .patch()
                .uri("/v1/ev-service/v1/evaluations/$evaluationId")
                .header("x-access-token", v1Token)
                .body("""{"semester_lecture_id":"$futureLectureId"}""")
                .retrieve()
                .onStatus({ true }) { _, _ -> }
                .toEntity(String::class.java)
        assertEquals(400, v1Move.statusCode.value(), "body=${v1Move.body}")
        assertEquals(40040L, body(v1Move)["errcode"].asLong())
    }

    @Test
    fun `공감 추가와 취소`() {
        post("/v2/lectures/$lectureId/evaluations", evalBody(), verifiedToken)
        val list = get("/v2/courses/$courseId/evaluations", secondVerifiedToken)
        val evaluationId = body(list)["content"][0]["id"].asInt()

        val like = post("/v2/evaluations/$evaluationId/like", "{}", secondVerifiedToken)
        assertEquals(200, like.statusCode.value())
        val duplicateLike = post("/v2/evaluations/$evaluationId/like", "{}", secondVerifiedToken)
        assertEquals(409, duplicateLike.statusCode.value())

        val detail = get("/v2/evaluations/$evaluationId", secondVerifiedToken)
        assertEquals(1, body(detail)["likeCount"].asInt())
        assertEquals(true, body(detail)["isLiked"].asBoolean())

        val cancel = delete("/v2/evaluations/$evaluationId/like", secondVerifiedToken)
        assertEquals(200, cancel.statusCode.value())
        val afterCancel = get("/v2/evaluations/$evaluationId", secondVerifiedToken)
        assertEquals(0, body(afterCancel)["likeCount"].asInt())
    }

    @Test
    fun `수정 시 평점이 재계산되고 공감이 초기화된다`() {
        post("/v2/lectures/$lectureId/evaluations", evalBody(rating = 3.0), verifiedToken)
        post("/v2/lectures/$lectureId/evaluations", evalBody(rating = 5.0), secondVerifiedToken)

        val list = get("/v2/courses/$courseId/evaluations", verifiedToken)
        val otherEvaluation = body(list)["content"][1]
        val otherId = otherEvaluation["id"].asInt()
        post("/v2/evaluations/$otherId/like", "{}", verifiedToken)

        val update =
            patch(
                "/v2/evaluations/$otherId",
                """{"rating":1.0}""",
                secondVerifiedToken,
            )
        assertEquals(200, update.statusCode.value())

        val course = courseRepository.findAll().first { it.courseNumber == "M1522.004700" }
        assertEquals(2, course.evalCount)
        assertEquals(2.0, course.avgRating)
        assertEquals(0, body(get("/v2/evaluations/$otherId", verifiedToken))["likeCount"].asInt())
    }

    @Test
    fun `신고는 내 강의평이 아니어야 하고 중복 신고는 거부된다`() {
        post("/v2/lectures/$lectureId/evaluations", evalBody(), verifiedToken)
        val list = get("/v2/courses/$courseId/evaluations", secondVerifiedToken)
        val evaluationId = body(list)["content"][0]["id"].asInt()

        val selfReport = post("/v2/evaluations/$evaluationId/report", """{"content":"신고"}""", verifiedToken)
        assertEquals(409, selfReport.statusCode.value())

        val report = post("/v2/evaluations/$evaluationId/report", """{"content":"신고"}""", secondVerifiedToken)
        assertEquals(200, report.statusCode.value())
        val duplicateReport = post("/v2/evaluations/$evaluationId/report", """{"content":"신고"}""", secondVerifiedToken)
        assertEquals(409, duplicateReport.statusCode.value())
    }

    @Test
    fun `삭제는 숨김 처리하고 집계에서 빠진다`() {
        val create = post("/v2/lectures/$lectureId/evaluations", evalBody(rating = 2.0), verifiedToken)
        val evaluationId = body(create)["id"].asInt()

        val delete = delete("/v2/evaluations/$evaluationId", verifiedToken)
        assertEquals(200, delete.statusCode.value())

        val course = courseRepository.findAll().first { it.courseNumber == "M1522.004700" }
        assertEquals(0, course.evalCount)
        assertEquals(null, course.avgRating)
    }

    @Test
    fun `강의평 목록은 커서로 페이지네이션된다`() {
        val users =
            (1..22).map { i ->
                userRepository.save(
                    User(
                        email = "evalbulk$i@snu.ac.kr",
                        isEmailVerified = true,
                        nickname = "evalbulk$i",
                        nicknameTag = "0000",
                        localId = "evalbulk$i",
                    ),
                )
            }
        val cursorCourse = courseRepository.findAll().first { it.courseNumber == "2114.408A" }
        users.forEachIndexed { i, user ->
            evaluationRepository.save(
                Evaluation(
                    courseId = cursorCourse.id!!,
                    userId = user.id,
                    year = 2026,
                    semester = Semester.AUTUMN,
                    content = "커서강의평${i + 1}",
                    rating = 4.0,
                ),
            )
        }

        val page1 = get("/v2/courses/${cursorCourse.id}/evaluations", verifiedToken)
        val page1Node = body(page1)
        assertEquals(20, page1Node["content"].size())
        assertEquals(false, page1Node["last"].asBoolean())
        val cursor = page1Node["cursor"].asString()

        val page2 = get("/v2/courses/${cursorCourse.id}/evaluations?cursor=$cursor", verifiedToken)
        val page2Node = body(page2)
        assertEquals(2, page2Node["content"].size())
        assertEquals(true, page2Node["last"].asBoolean())
    }

    @Test
    fun `평점 집계 property 여러 강의평의 평균과 일치한다`() {
        val ratings = List(7) { 1.0 + it * 0.5 }
        val users =
            ratings.mapIndexed { i, _ ->
                userRepository.save(
                    User(
                        email = "evalprop$i@snu.ac.kr",
                        isEmailVerified = true,
                        nickname = "evalprop$i",
                        nicknameTag = "0000",
                        localId = "evalprop$i",
                    ),
                )
            }
        val course =
            courseRepository.save(
                Course(
                    courseNumber = "F31.113",
                    instructor = "안명숙",
                    title = "경영학을 위한 수학",
                ),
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
                    courseId = course.id,
                ),
            )
        users.zip(ratings).forEach { (user, rating) ->
            evaluationRepository.save(
                Evaluation(
                    courseId = course.id!!,
                    userId = user.id,
                    year = 2026,
                    semester = Semester.AUTUMN,
                    content = "프로퍼티강의평",
                    rating = rating,
                ),
            )
        }
        courseAggregateUpdater.update(course.id!!)
        val updated = courseRepository.findById(course.id!!).get()
        assertEquals(7, updated.evalCount)
        assertEquals(ratings.average(), updated.avgRating)
    }

    @Test
    fun `태그별 강의평 조회가 해당 과목의 집계 조건에 부합하는 evaluation만 반환한다`() {
        val user = userRepository.findByLocalIdAndActiveTrue("evaluser1")!!
        val course1 =
            courseRepository.save(
                Course(
                    courseNumber = "TAG.101",
                    instructor = "교수A",
                    title = "명강과목",
                ),
            )
        val course2 =
            courseRepository.save(
                Course(
                    courseNumber = "TAG.102",
                    instructor = "교수B",
                    title = "보통과목",
                ),
            )
        evaluationRepository.save(
            Evaluation(
                courseId = course1.id!!,
                userId = user.id,
                year = 2026,
                semester = Semester.AUTUMN,
                content = "최고의 명강",
                gradeSatisfaction = 5.0,
                teachingSkill = 5.0,
                gains = 5.0,
                lifeBalance = 4.0,
                rating = 5.0,
            ),
        )
        evaluationRepository.save(
            Evaluation(
                courseId = course2.id!!,
                userId = user.id,
                year = 2026,
                semester = Semester.AUTUMN,
                content = "힘든 교양",
                gradeSatisfaction = 2.0,
                teachingSkill = 2.0,
                gains = 2.0,
                lifeBalance = 1.0,
                rating = 2.0,
            ),
        )
        lectureRepository.save(
            Lecture(
                year = 2026,
                semester = Semester.AUTUMN,
                courseNumber = course2.courseNumber,
                lectureNumber = "001",
                courseTitle = course2.title,
                instructor = course2.instructor,
                classification = "교양",
                courseId = course2.id,
            ),
        )
        courseAggregateUpdater.update(course1.id!!)
        courseAggregateUpdater.update(course2.id!!)

        val wellTaught = get("/v2/evaluations/tags/WELL_TAUGHT", verifiedToken)
        assertEquals(200, wellTaught.statusCode.value())
        val wellTaughtItems = body(wellTaught)["content"]
        assertEquals(1, wellTaughtItems.size())
        assertEquals("최고의 명강", wellTaughtItems[0]["content"].asString())

        val liberalEducation = get("/v2/evaluations/tags/LIBERAL_EDUCATION", verifiedToken)
        assertEquals(200, liberalEducation.statusCode.value())
        val liberalItems = body(liberalEducation)["content"]
        assertEquals(1, liberalItems.size())
        assertEquals("힘든 교양", liberalItems[0]["content"].asString())
    }

    @Test
    fun `likeCount는 0 미만으로 감소하지 않는다`() {
        val create = post("/v2/lectures/$lectureId/evaluations", evalBody(), verifiedToken)
        val evalId = body(create)["id"].asLong()
        val secondUserId = userRepository.findByLocalIdAndActiveTrue("evaluser3")!!.id!!
        evaluationLikeRepository.save(EvaluationLike(evaluationId = evalId, userId = secondUserId))
        val cancel = delete("/v2/evaluations/$evalId/like", secondVerifiedToken)
        assertEquals(0, body(cancel)["likeCount"].asInt())
    }

    @Test
    fun `쉼표가 포함된 학과 필터로 과목을 찾는다`() {
        val department = "Department of Civil, Urban and Environmental Engineering"
        val course = courseRepository.save(Course(courseNumber = "CIV.101", instructor = "교수", title = "토목공학개론"))
        lectureRepository.save(
            Lecture(
                year = 2026,
                semester = Semester.AUTUMN,
                courseNumber = "CIV.101",
                lectureNumber = "001",
                courseTitle = "토목공학개론",
                instructor = "교수",
                department = department,
                classification = "전필",
                credit = 3,
                courseId = course.id,
            ),
        )
        transactionTemplate.executeWithoutResult { courseRepository.refreshLatestLectures(listOf(course.id!!)) }
        val request =
            client()
                .get()
                .uri { it.path("/v2/courses").queryParam("department", department).build() }
        request.headers { it.setBearerAuth(verifiedToken) }
        val response = request.retrieve().toEntity(String::class.java)
        assertEquals(200, response.statusCode.value(), "body=${response.body}")
        assertEquals(listOf("CIV.101"), body(response)["content"].values().map { it["courseNumber"].asString() })
    }

    @Test
    fun `x-language가 en이면 과목명과 교수명, 태그 문구를 영문으로 돌려준다`() {
        transactionTemplate.executeWithoutResult { courseRepository.refreshLatestLectures(courseRepository.findAll().map { it.id!! }) }
        val created = post("/v2/lectures/$lectureId/evaluations", evalBody(), verifiedToken)
        val evaluationId = body(created)["id"].asLong()

        val evaluation = body(get("/v2/evaluations/$evaluationId", verifiedToken, Language.EN))
        assertEquals("Theoretical Foundation of AI", evaluation["courseTitle"].asString())
        val listed = body(get("/v2/courses/$courseId/evaluations", secondVerifiedToken, Language.EN))["content"]
        assertEquals("Theoretical Foundation of AI", listed[0]["courseTitle"].asString())
        assertEquals(
            "계산이론연구 (Theoretical Foundation of AI)",
            body(get("/v2/evaluations/$evaluationId", verifiedToken))["courseTitle"].asString(),
        )

        val searched = body(get("/v2/courses?query=HCI", verifiedToken, Language.EN))["content"]
        assertEquals("HCI Theory and Practice", searched[0]["title"].asString())
        assertEquals("Lim Hajin", searched[0]["instructor"].asString())
        assertEquals("임하진", body(get("/v2/courses?query=HCI", verifiedToken))["content"][0]["instructor"].asString())

        val detail = body(get("/v2/courses/$courseId", verifiedToken, Language.EN))
        assertEquals("Theoretical Foundation of AI", detail["course"]["title"].asString())
        assertEquals("Major Elective", detail["lectures"][0]["classification"].asString())

        val tags = body(get("/v2/evaluations/tags", verifiedToken, Language.EN))
        assertEquals("Easy A", tags.single { it["key"].asString() == "SWEET" }["title"].asString())
        assertEquals("꿀강", body(get("/v2/evaluations/tags", verifiedToken)).single { it["key"].asString() == "SWEET" }["title"].asString())
    }

    @Test
    fun `과목 검색은 같은 강좌의 개설 학기와 필터를 함께 확인한다`() {
        val lecture = lectureRepository.findById(lectureId).orElseThrow()
        lectureRepository.save(
            Lecture(
                year = 2025,
                semester = Semester.SPRING,
                courseNumber = lecture.courseNumber,
                lectureNumber = "001",
                courseTitle = lecture.courseTitle,
                instructor = lecture.instructor,
                department = "옛학과",
                classification = "교양",
                credit = 2,
                courseId = courseId,
            ),
        )
        transactionTemplate.executeWithoutResult { courseRepository.refreshLatestLectures(listOf(courseId)) }
        val departments = body(get("/v2/tags/courses", verifiedToken))["department"].values().map { it.asString() }
        assertTrue(departments.containsAll(listOf("옛학과", "컴퓨터공학부")))

        fun search(filters: String) = body(get("/v2/courses?$filters", verifiedToken))["content"].values().map { it["id"].asLong() }
        assertEquals(listOf(courseId), search("department=옛학과"))
        assertEquals(listOf(courseId), search("credit=2"))
        assertEquals(listOf(courseId), search("department=옛학과&credit=2&classification=교양&year=2025&semester=1"))
        assertEquals(emptyList<Long>(), search("department=옛학과&credit=3"))
        assertEquals(emptyList<Long>(), search("department=옛학과&year=2026&semester=3"))
        assertEquals(listOf(courseId), search("department=옛학과&department=컴퓨터공학부"))
    }

    @Test
    fun `영문 요청의 과목 필터는 영문 강좌 정보로 조회한다`() {
        val lecture = lectureRepository.findById(lectureId).orElseThrow()
        lecture.departmentEn = "Computer Science and Engineering"
        lecture.classificationEn = "Major Elective"
        lecture.academicYearEn = "Undergraduate"
        lecture.categoryEn = "General Education"
        lectureRepository.save(lecture)
        transactionTemplate.executeWithoutResult { courseRepository.refreshLatestLectures(listOf(courseId)) }

        fun search(filters: String): List<Long> {
            val content = body(get("/v2/courses?$filters", verifiedToken, Language.EN))["content"]
            return content.values().map { it["id"].asLong() }
        }

        val department = java.net.URLEncoder.encode("Computer Science and Engineering", "UTF-8")
        val classification = java.net.URLEncoder.encode("Major Elective", "UTF-8")
        val koreanDepartment = java.net.URLEncoder.encode("컴퓨터공학부", "UTF-8")
        assertEquals(listOf(courseId), search("department=$department"))
        assertEquals(listOf(courseId), search("classification=$classification"))
        assertEquals(emptyList<Long>(), search("department=$koreanDepartment"))
    }
}

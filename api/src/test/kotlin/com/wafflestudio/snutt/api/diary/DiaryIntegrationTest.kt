package com.wafflestudio.snutt.api.diary

import com.wafflestudio.snutt.api.AbstractApiIntegrationTest
import com.wafflestudio.snutt.api.testutil.saveLectureWithTimes
import com.wafflestudio.snutt.core.common.enums.DayOfWeek
import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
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
import com.wafflestudio.snutt.core.domain.diary.service.DiaryQuestionnaireRequest
import com.wafflestudio.snutt.core.domain.diary.service.DiaryService
import com.wafflestudio.snutt.core.domain.diary.service.DiarySubmissionRequest
import com.wafflestudio.snutt.core.domain.lecture.model.ClassPlaceAndTime
import com.wafflestudio.snutt.core.domain.lecture.model.Lecture
import com.wafflestudio.snutt.core.domain.lecture.repository.LectureClassTimeRepository
import com.wafflestudio.snutt.core.domain.lecture.repository.LectureRepository
import com.wafflestudio.snutt.core.domain.timetable.model.LectureOverrides
import com.wafflestudio.snutt.core.domain.timetable.model.Timetable
import com.wafflestudio.snutt.core.domain.timetable.model.TimetableLecture
import com.wafflestudio.snutt.core.domain.timetable.repository.TimetableLectureRepository
import com.wafflestudio.snutt.core.domain.timetable.repository.TimetableRepository
import com.wafflestudio.snutt.core.domain.user.model.User
import com.wafflestudio.snutt.core.domain.user.repository.UserRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class DiaryIntegrationTest : AbstractApiIntegrationTest() {
    @Autowired
    lateinit var coursebookRepository: CoursebookRepository

    @Autowired
    lateinit var lectureRepository: LectureRepository

    @Autowired
    lateinit var lectureClassTimeRepository: LectureClassTimeRepository

    @Autowired
    lateinit var timetableRepository: TimetableRepository

    @Autowired
    lateinit var timetableLectureRepository: TimetableLectureRepository

    @Autowired
    lateinit var diaryDailyClassTypeRepository: DiaryDailyClassTypeRepository

    @Autowired
    lateinit var diaryQuestionRepository: DiaryQuestionRepository

    @Autowired
    lateinit var diaryQuestionTargetRepository: DiaryQuestionTargetRepository

    @Autowired
    lateinit var userRepository: UserRepository

    @Autowired
    lateinit var diaryService: DiaryService

    @Autowired
    lateinit var diarySubmissionRepository: DiarySubmissionRepository

    @Autowired
    lateinit var jdbcTemplate: JdbcTemplate

    private lateinit var token: String
    private lateinit var lectureIds: List<Long>
    private lateinit var questionIds: List<Long>

    @BeforeEach
    fun seed() {
        coursebookRepository.save(Coursebook(year = 2026, semester = Semester.AUTUMN))

        lectureIds =
            listOf(
                saveLectureWithTimes(
                    lectureRepository,
                    lectureClassTimeRepository,
                    Lecture(
                        year = 2026,
                        semester = Semester.AUTUMN,
                        courseNumber = "400.320",
                        lectureNumber = "002",
                        courseTitle = "공학연구의 실습 1",
                        instructor = "이제희",
                        department = "컴퓨터공학부",
                        academicYear = "3학년",
                        classification = "전선",
                        credit = 1,
                        quota = 20,
                    ),
                    listOf(ClassPlaceAndTime(DayOfWeek.FRIDAY, "302-310-2", 1140, 1250)),
                ),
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
                    ),
                    listOf(
                        ClassPlaceAndTime(DayOfWeek.MONDAY, "3-106", 570, 645),
                        ClassPlaceAndTime(DayOfWeek.WEDNESDAY, "3-106", 570, 645),
                    ),
                ),
            ).map { it.id!! }

        val classTypeIds =
            listOf("수업듣기", "공부하기").map { diaryDailyClassTypeRepository.save(DiaryDailyClassType(name = it)).id!! }
        questionIds =
            listOf(
                Triple("오늘 수업은 어땠나요?", "수업", listOf("좋아요", "싫어요")),
                Triple("오늘 공부는 어땠나요?", "공부", listOf("잘했어요", "못했어요")),
                Triple("오늘 하루는 어땠나요?", "하루", listOf("행복", "우울")),
            ).map { (question, short, answers) ->
                val saved =
                    diaryQuestionRepository.save(
                        DiaryQuestion(question = question, shortQuestion = short, answerList = answers, shortAnswerList = answers),
                    )
                diaryQuestionTargetRepository.saveAll(classTypeIds.map { DiaryQuestionTarget(saved.id!!, it) })
                saved.id!!
            }

        token = register("diaryuser")
        val userId = userRepository.findByLocalIdAndActiveTrue("diaryuser")!!.id!!
        val timetable = timetableRepository.findByUserIdAndYearAndSemesterAndIsPrimaryTrue(userId, 2026, Semester.AUTUMN)!!
        lectureIds.forEach { timetableLectureRepository.save(TimetableLecture(timetableId = timetable.id!!, lectureId = it)) }
    }

    @Test
    fun `질문지와 대상 강의가 생성된다`() {
        val questionnaire =
            post("/v2/diaries/questionnaire", """{"lectureId":${lectureIds[0]},"dailyClassTypes":["수업듣기","공부하기"]}""", token)
        assertEquals(200, questionnaire.statusCode.value())
        val node = body(questionnaire)
        assertEquals("공학연구의 실습 1", node["courseTitle"].asString())
        assertEquals(3, node["questions"].size())
        assertEquals("고급한국어", node["nextLecture"]["courseTitle"].asString())
    }

    @Test
    fun `대상 강의 추천은 대표 시간표 기준이다`() {
        val target = get("/v2/diaries/target?year=2026&semester=3", token)
        assertEquals(200, target.statusCode.value())
        assertTrue(body(target)["courseTitle"].asString() in listOf("공학연구의 실습 1", "고급한국어"))
    }

    @Test
    fun `일기 제출과 내 기록 조회와 삭제`() {
        val submit =
            post(
                "/v2/diaries",
                """{"lectureId":${lectureIds[0]},"dailyClassTypes":["수업듣기"],"questionAnswers":[{"questionId":${questionIds[0]},"answerIndex":0}],"comment":"좋은 하루였다"}""",
                token,
            )
        assertEquals(200, submit.statusCode.value())

        val my = get("/v2/diaries/me", token)
        assertEquals(200, my.statusCode.value())
        val groups = body(my)
        assertEquals(1, groups.size())
        assertEquals(2026, groups[0]["year"].asInt())
        val submissions = groups[0]["submissions"]
        assertEquals(1, submissions.size())
        val summary = submissions[0]
        assertEquals("공학연구의 실습 1", summary["courseTitle"].asString())
        val replies = summary["shortQuestionReplies"]
        assertEquals(1, replies.size())
        assertEquals("좋아요", replies[0]["shortAnswer"].asString())

        val tooLong =
            post(
                "/v2/diaries",
                """{"lectureId":${lectureIds[0]},"dailyClassTypes":[],"questionAnswers":[],"comment":"${"가".repeat(1001)}"}""",
                token,
            )
        assertEquals(400, tooLong.statusCode.value())

        val submissionId = summary["id"].asString()
        assertEquals(200, delete("/v2/diaries/$submissionId", token).statusCode.value())
        assertEquals(0, body(get("/v2/diaries/me", token)).size())
    }

    @Test
    fun `오늘 한 일 유형 목록`() {
        val types = body(get("/v2/diaries/daily-class-types", token))
        assertEquals(2, types.size())
        assertEquals(setOf("수업듣기", "공부하기"), types.values().map { it["name"].asString() }.toSet())
    }

    // 2026-11-18(수) 14:00 KST, 2026년 2학기(09-01 ~ 12-19) 중
    private val now = Instant.parse("2026-11-18T05:00:00Z")
    private val today = LocalDate.of(2026, 11, 18)
    private val kst = ZoneId.of("Asia/Seoul")
    private var courseNumberSeq = 0

    private data class TimetableEntry(
        val lectureId: Long?,
        val overrides: LectureOverrides? = null,
    )

    private fun classTime(
        day: DayOfWeek,
        startMinute: Int,
        endMinute: Int,
    ) = ClassPlaceAndTime(day, "301-101", startMinute, endMinute)

    private fun saveLecture(
        courseTitle: String,
        vararg times: ClassPlaceAndTime,
        year: Int = 2026,
        semester: Semester = Semester.AUTUMN,
    ): Lecture =
        saveLectureWithTimes(
            lectureRepository,
            lectureClassTimeRepository,
            Lecture(
                year = year,
                semester = semester,
                courseNumber = "M0000.%06d".format(++courseNumberSeq),
                lectureNumber = "001",
                courseTitle = courseTitle,
                credit = 3,
            ),
            times.toList(),
        )

    private fun Lecture.entry() = TimetableEntry(id!!)

    private fun customEntry(
        courseTitle: String,
        vararg times: ClassPlaceAndTime,
    ) = TimetableEntry(null, LectureOverrides(courseTitle = courseTitle, classPlaceAndTimes = times.toList()))

    private fun saveUser(localId: String = "classdateuser"): Long =
        userRepository.save(User(email = "$localId@snu.ac.kr", nickname = localId, nicknameTag = "0000", localId = localId)).id!!

    private fun savePrimaryTimetable(
        userId: Long,
        vararg entries: TimetableEntry,
        year: Int = 2026,
        semester: Semester = Semester.AUTUMN,
    ) {
        val timetable =
            timetableRepository.findByUserIdAndYearAndSemesterAndIsPrimaryTrue(userId, year, semester)
                ?: timetableRepository.save(Timetable(userId = userId, year = year, semester = semester, title = "대표", isPrimary = true))
        entries.forEach {
            timetableLectureRepository.save(
                TimetableLecture(timetableId = timetable.id!!, lectureId = it.lectureId, overrides = it.overrides),
            )
        }
    }

    private fun saveSubmission(
        userId: Long,
        lecture: Lecture?,
        classDate: LocalDate?,
        courseTitle: String = lecture?.courseTitle ?: "폐강",
    ): DiarySubmission =
        diarySubmissionRepository.save(
            DiarySubmission(
                userId = userId,
                year = 2026,
                semester = Semester.AUTUMN,
                lectureId = lecture?.id,
                courseTitle = courseTitle,
                comment = "",
                classDate = classDate,
            ),
        )

    private fun submissionRequest(
        lecture: Lecture,
        classDate: LocalDate? = null,
    ) = DiarySubmissionRequest(
        lectureId = lecture.id!!,
        dailyClassTypes = emptyList(),
        questionAnswers = emptyList(),
        comment = "",
        classDate = classDate,
    )

    // 성공하면 null, 거절되면 그 오류 종류
    private fun submit(
        userId: Long,
        lecture: Lecture,
        classDate: LocalDate? = null,
        at: Instant = now,
    ): ErrorType? =
        try {
            diaryService.submitDiary(userId, submissionRequest(lecture, classDate), at)
            null
        } catch (e: SnuttException) {
            e.error
        }

    private fun classDates(userId: Long) = diarySubmissionRepository.findByUserIdOrderByCreatedAtDesc(userId).map { it.classDate }

    @Test
    fun `작성 대상 후보는 수업이 시작된 오늘 강의를 방금 끝난 순으로 앞에 두고 가장 최근 수업일을 기록한 강의는 writable=false 다`() {
        val userId = saveUser()
        val justEnded =
            saveLecture(
                "방금 끝남",
                classTime(DayOfWeek.MONDAY, 12 * 60 + 30, 13 * 60 + 45),
                classTime(DayOfWeek.WEDNESDAY, 12 * 60 + 30, 13 * 60 + 45),
            )
        val endedLongAgo = saveLecture("오전에 끝남", classTime(DayOfWeek.WEDNESDAY, 9 * 60, 10 * 60 + 15))
        val inProgress = saveLecture("진행 중", classTime(DayOfWeek.WEDNESDAY, 13 * 60 + 30, 15 * 60))
        val writtenToday = saveLecture("오늘 기록함", classTime(DayOfWeek.WEDNESDAY, 8 * 60, 9 * 60))
        val notStarted = saveLecture("오늘 아직 시작 전", classTime(DayOfWeek.WEDNESDAY, 15 * 60 + 30, 16 * 60 + 45))
        val writtenYesterday = saveLecture("어제 수업 기록함", classTime(DayOfWeek.TUESDAY, 10 * 60, 11 * 60))
        val writtenTwoWeeksAgo = saveLecture("지지난주 기록함", classTime(DayOfWeek.THURSDAY, 10 * 60, 11 * 60))
        val noClassTime = saveLecture("시간 없음")
        savePrimaryTimetable(
            userId,
            writtenTwoWeeksAgo.entry(),
            endedLongAgo.entry(),
            notStarted.entry(),
            writtenYesterday.entry(),
            customEntry("직접 추가", classTime(DayOfWeek.WEDNESDAY, 13 * 60, 14 * 60)),
            inProgress.entry(),
            noClassTime.entry(),
            justEnded.entry(),
            writtenToday.entry(),
            justEnded.entry(),
        )
        saveSubmission(userId, writtenToday, today)
        saveSubmission(userId, writtenYesterday, LocalDate.of(2026, 11, 17))
        saveSubmission(userId, writtenTwoWeeksAgo, LocalDate.of(2026, 11, 5))
        saveSubmission(userId, noClassTime, today)

        val candidates = diaryService.getDiaryTargetCandidates(userId, 2026, Semester.AUTUMN, now)

        assertEquals(
            listOf(
                listOf("방금 끝남", true, true, today),
                listOf("오전에 끝남", true, true, today),
                listOf("오늘 기록함", true, false, today),
                listOf("진행 중", true, true, today),
                listOf("지지난주 기록함", false, true, LocalDate.of(2026, 11, 12)),
                listOf("오늘 아직 시작 전", false, true, LocalDate.of(2026, 11, 11)),
                listOf("어제 수업 기록함", false, false, LocalDate.of(2026, 11, 17)),
                listOf("시간 없음", false, false, null),
            ),
            candidates.map { listOf(it.lecture.courseTitle, it.heldToday, it.writable, it.lastClassDate) },
        )
    }

    @Test
    fun `학기가 끝났으면 학기 마지막 수업일을, 학기 시작 전이면 null 을 lastClassDate 로 주고 writable=false 다`() {
        val userId = saveUser()
        val spring2026 = saveLecture("수요일 수업", classTime(DayOfWeek.WEDNESDAY, 9 * 60, 10 * 60), semester = Semester.SPRING)
        val spring2027 = saveLecture("수요일 수업", classTime(DayOfWeek.WEDNESDAY, 9 * 60, 10 * 60), year = 2027, semester = Semester.SPRING)
        savePrimaryTimetable(userId, spring2026.entry(), semester = Semester.SPRING)
        savePrimaryTimetable(userId, spring2027.entry(), year = 2027, semester = Semester.SPRING)

        assertEquals(
            LocalDate.of(2026, 6, 17),
            diaryService.getDiaryTargetCandidates(userId, 2026, Semester.SPRING, now).single().lastClassDate,
        )
        val notStartedSemester = diaryService.getDiaryTargetCandidates(userId, 2027, Semester.SPRING, now).single()
        assertNull(notStartedSemester.lastClassDate)
        assertEquals(false, notStartedSemester.writable)
    }

    @Test
    fun `개강했어도 첫 수업 전이면 writable=false, 수업 시간이 없는 강의는 writable=true 다`() {
        val userId = saveUser()
        val lecture = saveLecture("수요일 수업", classTime(DayOfWeek.WEDNESDAY, 9 * 60, 10 * 60))
        val noClassTime = saveLecture("시간 없음")
        savePrimaryTimetable(userId, lecture.entry(), noClassTime.entry())

        // 개강 다음 날(09-02, 수) 08:00, 첫 수업 시작 전
        val candidates = diaryService.getDiaryTargetCandidates(userId, 2026, Semester.AUTUMN, Instant.parse("2026-09-01T23:00:00Z"))

        assertEquals(
            setOf(listOf("수요일 수업", false, null), listOf("시간 없음", true, null)),
            candidates.map { listOf(it.lecture.courseTitle, it.writable, it.lastClassDate) }.toSet(),
        )
    }

    @Test
    fun `대표 시간표가 없으면 작성 대상 후보는 빈 목록이다`() {
        assertEquals(emptyList<Any>(), diaryService.getDiaryTargetCandidates(saveUser(), 2026, Semester.AUTUMN, now))
    }

    @Test
    fun `질문지의 nextLecture 는 가장 최근 수업일을 기록한 강의와 현재 강의를 빼고 lastClassDate 와 함께 고른다`() {
        val userId = saveUser()
        val current = saveLecture("현재 강의", classTime(DayOfWeek.MONDAY, 9 * 60, 10 * 60))
        val written = saveLecture("기록한 강의", classTime(DayOfWeek.TUESDAY, 9 * 60, 10 * 60))
        val writable = saveLecture("쓸 수 있는 강의", classTime(DayOfWeek.FRIDAY, 9 * 60, 10 * 60))
        savePrimaryTimetable(userId, current.entry(), written.entry(), writable.entry())
        saveSubmission(userId, written, LocalDate.of(2026, 11, 17))

        repeat(10) {
            val nextLecture =
                diaryService.generateQuestionnaire(userId, DiaryQuestionnaireRequest(current.id!!, emptyList()), now).nextLecture!!
            assertEquals(writable.id, nextLecture.lecture.lectureId)
            assertEquals(LocalDate.of(2026, 11, 13), nextLecture.lastClassDate)
        }
    }

    @Test
    fun `질문지의 nextLecture 는 작성할 수 있는 다른 강의가 없으면 null 이다`() {
        val userId = saveUser()
        val current = saveLecture("현재 강의", classTime(DayOfWeek.MONDAY, 9 * 60, 10 * 60))
        val written = saveLecture("기록한 강의", classTime(DayOfWeek.TUESDAY, 9 * 60, 10 * 60))
        savePrimaryTimetable(userId, current.entry(), written.entry())
        saveSubmission(userId, written, LocalDate.of(2026, 11, 17))

        assertNull(diaryService.generateQuestionnaire(userId, DiaryQuestionnaireRequest(current.id!!, emptyList()), now).nextLecture)
    }

    @Test
    fun `classDate 가 없으면 가장 최근 수업일로 저장하고 같은 수업일에 다시 쓰면 거절한다`() {
        val userId = saveUser()
        val lecture = saveLecture("수요일 수업", classTime(DayOfWeek.WEDNESDAY, 9 * 60, 10 * 60))

        assertNull(submit(userId, lecture))

        assertEquals(listOf(today), classDates(userId))
        assertEquals(ErrorType.DIARY_SUBMISSION_TOO_FREQUENT, submit(userId, lecture, today))
    }

    @Test
    fun `지난 수업일을 지정하면 같은 강의라도 날짜별로 하나씩 쓸 수 있다`() {
        val userId = saveUser()
        val lecture = saveLecture("수요일 수업", classTime(DayOfWeek.WEDNESDAY, 9 * 60, 10 * 60))

        assertNull(submit(userId, lecture))
        assertNull(submit(userId, lecture, LocalDate.of(2026, 11, 11)))

        assertEquals(setOf(today, LocalDate.of(2026, 11, 11)), classDates(userId).toSet())
    }

    @Test
    fun `수업 요일이 아니거나 미래이거나 학기 밖인 classDate 는 거절한다`() {
        val userId = saveUser()
        val lecture = saveLecture("수요일 수업", classTime(DayOfWeek.WEDNESDAY, 9 * 60, 10 * 60))

        listOf(LocalDate.of(2026, 11, 17), LocalDate.of(2026, 11, 25), LocalDate.of(2026, 6, 17)).forEach { classDate ->
            assertEquals(ErrorType.DIARY_CLASS_DATE_INVALID, submit(userId, lecture, classDate), "classDate=$classDate")
        }
    }

    @Test
    fun `수업 시간이 있는데 아직 시작된 수업이 없으면(개강 전, 첫 수업 전) 거절한다`() {
        val userId = saveUser()
        val lecture = saveLecture("수요일 수업", classTime(DayOfWeek.WEDNESDAY, 9 * 60, 10 * 60))

        listOf(
            // 개강 전
            Instant.parse("2026-08-26T05:00:00Z") to null,
            // 개강 다음 날(09-02, 수) 08:00, 첫 수업 시작 전
            Instant.parse("2026-09-01T23:00:00Z") to null,
            Instant.parse("2026-09-01T23:00:00Z") to LocalDate.of(2026, 9, 2),
        ).forEach { (at, classDate) ->
            assertEquals(ErrorType.DIARY_CLASS_DATE_INVALID, submit(userId, lecture, classDate, at), "at=$at classDate=$classDate")
        }
        assertEquals(emptyList<LocalDate?>(), classDates(userId))
    }

    @Test
    fun `오늘 수업이 시작 전이면 오늘 날짜를 지정해도 거절한다`() {
        val userId = saveUser()
        val lecture = saveLecture("수요일 수업", classTime(DayOfWeek.WEDNESDAY, 9 * 60, 10 * 60))

        // 11-18(수) 08:00, 09:00 수업 시작 전
        assertEquals(ErrorType.DIARY_CLASS_DATE_INVALID, submit(userId, lecture, today, Instant.parse("2026-11-17T23:00:00Z")))
    }

    @Test
    fun `수업 시간이 없는 강의는 작성한 날짜로 저장한다`() {
        val userId = saveUser()
        val lecture = saveLecture("시간 없음")

        assertNull(submit(userId, lecture))

        assertEquals(listOf(today), classDates(userId))
    }

    @Test
    fun `수업 날짜 도입 전 기록(classDate 없음)은 중복 판정에 걸리지 않는다`() {
        val userId = saveUser()
        val lecture = saveLecture("수요일 수업", classTime(DayOfWeek.WEDNESDAY, 9 * 60, 10 * 60))
        saveSubmission(userId, lecture, null)

        assertNull(submit(userId, lecture))

        assertEquals(setOf(null, today), classDates(userId).toSet())
    }

    @Test
    fun `백필은 classDate 가 없는 기록을 작성 시각 이전 가장 최근 수업일로 채우고 강의가 없으면 작성한 날짜로 둔다`() {
        val userId = saveUser()
        val lecture =
            saveLecture(
                "월수 수업",
                classTime(DayOfWeek.MONDAY, 12 * 60 + 30, 13 * 60 + 45),
                classTime(DayOfWeek.WEDNESDAY, 12 * 60 + 30, 13 * 60 + 45),
            )

        fun saveAtKst(
            lecture: Lecture?,
            createdAtInKst: LocalDateTime,
        ): Long {
            val id = saveSubmission(userId, lecture, null).id!!
            val createdAtInUtc = createdAtInKst.atZone(kst).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime()
            jdbcTemplate.update("UPDATE diary_submission SET created_at = ? WHERE id = ?", createdAtInUtc.toString(), id)
            return id
        }

        val beforeClass = saveAtKst(lecture, LocalDateTime.of(2026, 11, 18, 11, 0))
        val afterClass = saveAtKst(lecture, LocalDateTime.of(2026, 11, 18, 14, 0))
        val noLecture = saveAtKst(null, LocalDateTime.of(2026, 11, 18, 23, 30))
        val alreadyFilled = saveSubmission(userId, lecture, LocalDate.of(2026, 11, 2)).id!!

        assertEquals(3, diaryService.backfillSubmissionClassDates())

        val classDates = diarySubmissionRepository.findAll().associate { it.id to it.classDate }
        assertEquals(LocalDate.of(2026, 11, 16), classDates[beforeClass])
        assertEquals(today, classDates[afterClass])
        assertEquals(today, classDates[noLecture])
        assertEquals(LocalDate.of(2026, 11, 2), classDates[alreadyFilled])
        assertEquals(0, diaryService.backfillSubmissionClassDates())
    }

    @Test
    fun `v2 일기 작성은 classDate 를 받아 저장하고 내 기록 조회에 내려준다`() {
        val submit =
            post(
                "/v2/diaries",
                """{"lectureId":${lectureIds[1]},"dailyClassTypes":[],"questionAnswers":[],"comment":"","classDate":"2026-11-18"}""",
                token,
            )
        assertEquals(200, submit.statusCode.value(), "body=${submit.body}")

        assertEquals("2026-11-18", body(get("/v2/diaries/me", token))[0]["submissions"][0]["classDate"].asString())

        val invalid =
            post(
                "/v2/diaries",
                """{"lectureId":${lectureIds[1]},"dailyClassTypes":[],"questionAnswers":[],"comment":"","classDate":"2026-11-17"}""",
                token,
            )
        assertEquals(400, invalid.statusCode.value())
        val duplicate =
            post(
                "/v2/diaries",
                """{"lectureId":${lectureIds[1]},"dailyClassTypes":[],"questionAnswers":[],"comment":"","classDate":"2026-11-18"}""",
                token,
            )
        assertEquals(400, duplicate.statusCode.value())
        assertTrue(duplicate.body!!.contains("이미 이 수업의 강의 일기장을 작성했습니다"), "body=${duplicate.body}")
    }

    @Test
    fun `v2 작성 대상 후보 목록`() {
        val userId = userRepository.findByLocalIdAndActiveTrue("diaryuser")!!.id!!
        val noClassTime = saveLecture("자료구조")
        savePrimaryTimetable(userId, noClassTime.entry(), customEntry("직접 추가", classTime(DayOfWeek.MONDAY, 9 * 60, 10 * 60)))

        val targets = get("/v2/diaries/targets?year=2026&semester=3", token)

        assertEquals(200, targets.statusCode.value(), "body=${targets.body}")
        val byTitle = body(targets).values().associateBy { it["courseTitle"].asString() }
        assertEquals(setOf("공학연구의 실습 1", "고급한국어", "자료구조"), byTitle.keys)
        val dataStructure = byTitle.getValue("자료구조")
        assertEquals(noClassTime.id, dataStructure["lectureId"].asLong())
        assertEquals(false, dataStructure["heldToday"].asBoolean())
        assertEquals(true, dataStructure["writable"].asBoolean())
        assertNull(dataStructure["lastClassDate"])
    }

    @Test
    fun `v2 어드민 수업 날짜 백필`() {
        val adminToken = register("diaryadmin")
        userRepository.findByLocalIdAndActiveTrue("diaryadmin")!!.let { user ->
            user.isAdmin = true
            userRepository.save(user)
        }
        saveSubmission(saveUser(), null, null)

        val backfill = post("/v2/admin/diary/submissions/backfill-class-date", null, adminToken)

        assertEquals(200, backfill.statusCode.value(), "body=${backfill.body}")
        assertEquals(1, body(backfill)["count"].asInt())
        assertEquals(403, post("/v2/admin/diary/submissions/backfill-class-date", null, token).statusCode.value())
    }
}

package com.wafflestudio.snutt.core.domain.diary.service

import com.wafflestudio.snutt.core.common.enums.DayOfWeek
import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.core.common.util.SemesterCalendar
import com.wafflestudio.snutt.core.domain.diary.model.DiaryDailyClassType
import com.wafflestudio.snutt.core.domain.diary.model.DiaryQuestion
import com.wafflestudio.snutt.core.domain.diary.model.DiaryQuestionTarget
import com.wafflestudio.snutt.core.domain.diary.model.DiarySubmission
import com.wafflestudio.snutt.core.domain.diary.model.DiarySubmissionAnswer
import com.wafflestudio.snutt.core.domain.diary.model.DiarySubmissionDailyClassType
import com.wafflestudio.snutt.core.domain.diary.model.QuestionAnswer
import com.wafflestudio.snutt.core.domain.diary.repository.DiaryDailyClassTypeRepository
import com.wafflestudio.snutt.core.domain.diary.repository.DiaryQuestionRepository
import com.wafflestudio.snutt.core.domain.diary.repository.DiaryQuestionTargetRepository
import com.wafflestudio.snutt.core.domain.diary.repository.DiarySubmissionAnswerRepository
import com.wafflestudio.snutt.core.domain.diary.repository.DiarySubmissionDailyClassTypeRepository
import com.wafflestudio.snutt.core.domain.diary.repository.DiarySubmissionRepository
import com.wafflestudio.snutt.core.domain.lecture.model.ClassPlaceAndTime
import com.wafflestudio.snutt.core.domain.lecture.repository.LectureRepository
import com.wafflestudio.snutt.core.domain.lecture.service.LectureService
import com.wafflestudio.snutt.core.domain.timetable.dto.TimetableLectureDisplay
import com.wafflestudio.snutt.core.domain.timetable.repository.TimetableLectureRepository
import com.wafflestudio.snutt.core.domain.timetable.repository.TimetableRepository
import com.wafflestudio.snutt.core.domain.timetable.service.TimetableService
import com.wafflestudio.snutt.core.domain.user.repository.UserRepository
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

data class DiaryQuestionnaireRequest(
    val lectureId: Long,
    val dailyClassTypes: List<String>,
)

data class DiarySubmissionRequest(
    val lectureId: Long,
    val dailyClassTypes: List<String>,
    val questionAnswers: List<QuestionAnswer>,
    val comment: String,
    // 일기를 쓰는 수업이 열린 날(KST). 없으면 서버가 그 강의의 가장 최근 수업일로 정한다.
    val classDate: LocalDate? = null,
)

data class DiaryTargetCandidate(
    val lecture: TimetableLectureDisplay,
    val heldToday: Boolean,
    val writable: Boolean,
    val lastClassDate: LocalDate?,
)

data class DiaryQuestionnaireDisplay(
    val courseTitle: String,
    val courseTitleEn: String?,
    val questions: List<DiaryQuestion>,
    val nextLecture: DiaryTargetCandidate?,
)

@Service
class DiaryService(
    private val diaryDailyClassTypeRepository: DiaryDailyClassTypeRepository,
    private val diaryQuestionRepository: DiaryQuestionRepository,
    private val diarySubmissionRepository: DiarySubmissionRepository,
    private val diaryQuestionTargetRepository: DiaryQuestionTargetRepository,
    private val diarySubmissionDailyClassTypeRepository: DiarySubmissionDailyClassTypeRepository,
    private val diarySubmissionAnswerRepository: DiarySubmissionAnswerRepository,
    private val timetableRepository: TimetableRepository,
    private val timetableLectureRepository: TimetableLectureRepository,
    private val lectureRepository: LectureRepository,
    private val timetableService: TimetableService,
    private val lectureService: LectureService,
    private val userRepository: UserRepository,
) {
    companion object {
        const val COMMENT_MAX_LENGTH = 1000
        private const val QUESTION_COUNT = 3
        private val KST = ZoneId.of("Asia/Seoul")
    }

    fun generateQuestionnaire(
        userId: Long,
        request: DiaryQuestionnaireRequest,
        now: Instant = Instant.now(),
    ): DiaryQuestionnaireDisplay {
        val lecture =
            lectureRepository.findByIdOrNull(request.lectureId)
                ?: throw SnuttException(ErrorType.LECTURE_NOT_FOUND)
        val questions =
            if (request.dailyClassTypes.isEmpty()) {
                emptyList()
            } else {
                diaryQuestionRepository
                    .findActiveByDailyClassTypes(request.dailyClassTypes)
                    .shuffled()
                    .take(QUESTION_COUNT)
            }
        val nextLecture =
            getDiaryTargetCandidates(userId, lecture.year, lecture.semester, now)
                .filter { it.writable && it.lecture.lectureId != lecture.id }
                .let { writable -> writable.firstOrNull { it.heldToday } ?: writable.randomOrNull() }
        return DiaryQuestionnaireDisplay(
            courseTitle = lecture.courseTitle,
            courseTitleEn = lecture.courseTitleEn,
            questions = questions,
            nextLecture = nextLecture,
        )
    }

    fun getDiaryTargetLecture(
        userId: Long,
        year: Int,
        semester: Semester,
        lectureIdsToExclude: List<Long>,
    ): TimetableLectureDisplay? {
        val timetable =
            timetableRepository.findByUserIdAndYearAndSemesterAndIsPrimaryTrue(userId, year, semester)
                ?: throw SnuttException(ErrorType.PRIMARY_TIMETABLE_NOT_FOUND)
        val recentlySubmittedIds =
            diarySubmissionRepository
                .findByUserIdAndCreatedAtAfter(userId, Instant.now().minus(1, ChronoUnit.DAYS))
                .mapNotNull { it.lectureId }
        val eligible =
            timetableService
                .displayOf(timetable)
                .lectures
                .filter { it.lectureId != null && it.lectureId !in lectureIdsToExclude }
        val candidates = eligible.filter { it.lectureId !in recentlySubmittedIds }.ifEmpty { eligible }
        return candidates.randomOrNull()
    }

    fun getDiaryTargetCandidates(
        userId: Long,
        year: Int,
        semester: Semester,
        now: Instant = Instant.now(),
    ): List<DiaryTargetCandidate> {
        val timetable =
            timetableRepository.findByUserIdAndYearAndSemesterAndIsPrimaryTrue(userId, year, semester)
                ?: return emptyList()
        val nowInKst = now.atZone(KST)
        val today = nowInKst.toLocalDate()
        val nowMinute = nowInKst.hour * 60 + nowInKst.minute
        val semesterDateRange = SemesterCalendar.dateRange(year, semester)

        val lecturesWithLastClassDate =
            timetableService
                .displayOf(timetable)
                .lectures
                .filterNot { it.lectureId == null }
                .sortedBy { it.id }
                .distinctBy { it.lectureId }
                .map { it to lastClassDate(it.classPlaceAndTimes, semesterDateRange, nowInKst) }
        // 수업 시간이 있는데 아직 시작된 수업이 없으면(개강 전, 첫 수업 전) 쓸 수 있는 수업일이 없다.
        val writableClassDates: Map<Long?, LocalDate?> =
            lecturesWithLastClassDate.associate { (lecture, _) ->
                lecture.lectureId to defaultClassDate(lecture.classPlaceAndTimes, semesterDateRange, nowInKst)
            }
        val submittedLectureIdClassDates =
            writableClassDates.values
                .filterNotNull()
                .toSet()
                .takeIf { it.isNotEmpty() }
                ?.let { classDates -> diarySubmissionRepository.findByUserIdAndClassDateIn(userId, classDates) }
                .orEmpty()
                .map { it.lectureId to it.classDate }
                .toSet()

        return lecturesWithLastClassDate
            .map { (lecture, lastClassDate) ->
                val heldToday = lastClassDate == today
                val writableClassDate = writableClassDates[lecture.lectureId]
                val writable =
                    writableClassDate != null &&
                        Pair<Long?, LocalDate?>(lecture.lectureId, writableClassDate) !in submittedLectureIdClassDates
                val order =
                    if (heldToday) {
                        val todayEndMinutes = lecture.classPlaceAndTimes.filter { it.day == today.toSnuttDayOfWeek() }.map { it.endMinute }
                        todayClassOrder(todayEndMinutes, nowMinute)
                    } else {
                        2 to 0
                    }
                DiaryTargetCandidate(lecture, heldToday, writable, lastClassDate) to order
            }.sortedWith(compareBy({ (_, order) -> order.first }, { (_, order) -> order.second }))
            .map { (candidate, _) -> candidate }
    }

    // 오늘 이미 끝난 수업이 있는 강의는 가장 최근에 끝난 순, 아직 끝나지 않은 강의는 곧 끝나는 순, 오늘 수업이 없는 강의는 시간표 순.
    private fun todayClassOrder(
        todayEndMinutes: List<Int>,
        nowMinute: Int,
    ): Pair<Int, Int> {
        if (todayEndMinutes.isEmpty()) return 2 to 0
        val lastEndedMinute = todayEndMinutes.filter { it <= nowMinute }.maxOrNull()
        if (lastEndedMinute != null) return 0 to nowMinute - lastEndedMinute
        return 1 to todayEndMinutes.min() - nowMinute
    }

    // 학기 안에서 at 시점까지 이 강의 수업이 시작된 가장 최근 날(KST). 수업 시간이 없거나 그런 날이 없으면 null.
    private fun lastClassDate(
        classPlaceAndTimes: List<ClassPlaceAndTime>,
        semesterDateRange: ClosedRange<LocalDate>,
        at: ZonedDateTime,
    ): LocalDate? =
        generateSequence(minOf(at.toLocalDate(), semesterDateRange.endInclusive)) { it.minusDays(1) }
            .take(8)
            .firstOrNull { isClassStarted(it, classPlaceAndTimes, semesterDateRange, at) }

    // date 가 학기 안이고, 그날 이 강의 수업이 at 시점까지 시작됐는지.
    private fun isClassStarted(
        date: LocalDate,
        classPlaceAndTimes: List<ClassPlaceAndTime>,
        semesterDateRange: ClosedRange<LocalDate>,
        at: ZonedDateTime,
    ): Boolean {
        val today = at.toLocalDate()
        val nowMinute = at.hour * 60 + at.minute
        return date <= today &&
            date in semesterDateRange &&
            classPlaceAndTimes.any { it.day == date.toSnuttDayOfWeek() && (date < today || it.startMinute <= nowMinute) }
    }

    // 수업 시간이 없는 강의는 기준이 될 수업일이 없으므로 작성한 날짜로 둔다.
    // 수업 시간이 있는데 아직 시작된 수업이 없으면(개강 전, 첫 수업 전) null 이다.
    private fun defaultClassDate(
        classPlaceAndTimes: List<ClassPlaceAndTime>,
        semesterDateRange: ClosedRange<LocalDate>,
        at: ZonedDateTime,
    ): LocalDate? =
        if (classPlaceAndTimes.isEmpty()) {
            at.toLocalDate()
        } else {
            lastClassDate(classPlaceAndTimes, semesterDateRange, at)
        }

    private fun LocalDate.toSnuttDayOfWeek(): DayOfWeek = DayOfWeek.fromValue(dayOfWeek.value - 1)

    fun getActiveDailyClassTypes(): List<DiaryDailyClassType> = diaryDailyClassTypeRepository.findAllByActiveTrueOrderByNameAsc()

    fun getAllDailyClassTypes(): List<DiaryDailyClassType> = diaryDailyClassTypeRepository.findAll()

    fun getActiveQuestions(): List<DiaryQuestion> = diaryQuestionRepository.findAllByActiveTrue()

    /** 질문 id → 대상 수업 유형 id 목록 */
    fun getQuestionTargetDailyClassTypeIds(questionIds: Collection<Long>): Map<Long, List<Long>> =
        if (questionIds.isEmpty()) {
            emptyMap()
        } else {
            diaryQuestionTargetRepository
                .findByQuestionIdIn(questionIds)
                .groupBy({ it.questionId }, { it.dailyClassTypeId })
        }

    @Transactional
    fun submitDiary(
        userId: Long,
        request: DiarySubmissionRequest,
        now: Instant = Instant.now(),
    ) {
        if (request.comment.length > COMMENT_MAX_LENGTH) throw SnuttException(ErrorType.DIARY_COMMENT_TOO_LONG)
        val lecture =
            lectureRepository.findByIdOrNull(request.lectureId)
                ?: throw SnuttException(ErrorType.DIARY_TARGET_LECTURE_NOT_FOUND)
        userRepository.findForUpdateById(userId) ?: throw SnuttException(ErrorType.USER_NOT_FOUND)
        val nowInKst = now.atZone(KST)
        val lectureId = lecture.id!!
        val primary = timetableRepository.findByUserIdAndYearAndSemesterAndIsPrimaryTrue(userId, lecture.year, lecture.semester)
        val entry = primary?.let { timetableLectureRepository.findFirstByTimetableIdAndLectureIdOrderById(it.id!!, lectureId) }
        val classPlaceAndTimes =
            entry?.overrides?.classPlaceAndTimes ?: lectureService.classTimesByLectureId(listOf(lectureId))[lectureId].orEmpty()
        val semesterDateRange = SemesterCalendar.dateRange(lecture.year, lecture.semester)
        val defaultClassDate = defaultClassDate(classPlaceAndTimes, semesterDateRange, nowInKst)
        // 서버가 정해 주는 날짜이거나, 학기 안에서 이미 수업이 시작된 날이면 유효하다.
        val classDate =
            request.classDate
                ?.also {
                    if (it != defaultClassDate && !isClassStarted(it, classPlaceAndTimes, semesterDateRange, nowInKst)) {
                        throw SnuttException(ErrorType.DIARY_CLASS_DATE_INVALID)
                    }
                }
                ?: defaultClassDate
                ?: throw SnuttException(ErrorType.DIARY_CLASS_DATE_INVALID)
        if (diarySubmissionRepository.existsByUserIdAndLectureIdAndClassDate(userId, lectureId, classDate)) {
            throw SnuttException(ErrorType.DIARY_SUBMISSION_TOO_FREQUENT)
        }
        val questionIds = request.questionAnswers.map { it.questionId }
        if (questionIds.size != questionIds.toSet().size) throw SnuttException(ErrorType.INVALID_DIARY_QUESTION)
        val questionsById = diaryQuestionRepository.findAllById(questionIds).associateBy { it.id }
        if (questionsById.size != questionIds.size) throw SnuttException(ErrorType.DIARY_QUESTION_NOT_FOUND)
        if (questionsById.values.any { !it.active }) throw SnuttException(ErrorType.INVALID_DIARY_QUESTION)
        request.questionAnswers.forEach { answer ->
            val question = questionsById[answer.questionId] ?: throw SnuttException(ErrorType.DIARY_QUESTION_NOT_FOUND)
            if (answer.answerIndex !in question.answerList.indices) {
                throw SnuttException(ErrorType.INVALID_DIARY_QUESTION)
            }
        }
        if (request.dailyClassTypes.size != request.dailyClassTypes.toSet().size) {
            throw SnuttException(ErrorType.DIARY_DAILY_CLASS_TYPE_NOT_FOUND)
        }
        val dailyClassTypeIds = diaryDailyClassTypeRepository.findAllByNameInAndActiveTrue(request.dailyClassTypes).map { it.id!! }
        if (dailyClassTypeIds.size != request.dailyClassTypes.size) {
            throw SnuttException(ErrorType.DIARY_DAILY_CLASS_TYPE_NOT_FOUND)
        }
        val submission =
            diarySubmissionRepository.save(
                DiarySubmission(
                    userId = userId,
                    year = lecture.year,
                    semester = lecture.semester,
                    lectureId = lecture.id,
                    courseTitle = lecture.courseTitle,
                    comment = request.comment,
                    classDate = classDate,
                ),
            )
        diarySubmissionDailyClassTypeRepository.saveAll(
            dailyClassTypeIds.map { DiarySubmissionDailyClassType(submission.id!!, it) },
        )
        diarySubmissionAnswerRepository.saveAll(
            request.questionAnswers.map { DiarySubmissionAnswer(submission.id!!, it.questionId, it.answerIndex) },
        )
    }

    fun getMySubmissions(userId: Long): List<DiarySubmission> = diarySubmissionRepository.findByUserIdOrderByCreatedAtDesc(userId)

    data class DiaryShortQuestionReply(
        val questionId: Long,
        val shortQuestion: String,
        val shortAnswer: String,
    )

    fun getSubmissionIdShortQuestionRepliesMap(submissions: List<DiarySubmission>): Map<Long, List<DiaryShortQuestionReply>> {
        val answersBySubmissionId =
            diarySubmissionAnswerRepository
                .findBySubmissionIdIn(submissions.map { it.id!! })
                .groupBy { it.submissionId }
        val questions =
            diaryQuestionRepository
                .findAllById(
                    answersBySubmissionId.values
                        .flatten()
                        .map { it.questionId }
                        .distinct(),
                ).associateBy { it.id!! }
        return submissions.associate { submission ->
            submission.id!! to
                answersBySubmissionId[submission.id].orEmpty().mapNotNull { answer ->
                    val question = questions[answer.questionId] ?: return@mapNotNull null
                    DiaryShortQuestionReply(
                        questionId = answer.questionId,
                        shortQuestion = question.shortQuestion,
                        shortAnswer = question.shortAnswerList.getOrNull(answer.answerIndex).orEmpty(),
                    )
                }
        }
    }

    @Transactional
    fun removeSubmission(
        submissionId: Long,
        userId: Long,
    ) {
        val submission =
            diarySubmissionRepository.findByIdOrNull(submissionId)
                ?: throw SnuttException(ErrorType.DIARY_SUBMISSION_NOT_FOUND)
        if (submission.userId != userId) throw SnuttException(ErrorType.DIARY_SUBMISSION_NOT_FOUND)
        diarySubmissionRepository.delete(submission)
    }

    @Transactional
    fun addOrEnableDailyClassType(name: String) {
        val existing = diaryDailyClassTypeRepository.findByName(name)
        if (existing != null) {
            existing.active = true
        } else {
            diaryDailyClassTypeRepository.save(DiaryDailyClassType(name = name))
        }
    }

    @Transactional
    fun disableDailyClassType(name: String) {
        diaryDailyClassTypeRepository.findByName(name)?.let { it.active = false }
    }

    @Transactional
    fun addQuestion(
        question: String,
        shortQuestion: String,
        answers: List<String>,
        shortAnswers: List<String>,
        targetDailyClassTypes: List<String>,
        active: Boolean = true,
    ) {
        val targetIds = diaryDailyClassTypeRepository.findAllByNameIn(targetDailyClassTypes).map { it.id!! }
        val questionEntity =
            diaryQuestionRepository.save(
                DiaryQuestion(
                    question = question,
                    shortQuestion = shortQuestion,
                    answerList = answers,
                    shortAnswerList = shortAnswers,
                    active = active,
                ),
            )
        diaryQuestionTargetRepository.saveAll(
            targetIds.map { DiaryQuestionTarget(questionEntity.id!!, it) },
        )
    }

    @Transactional
    fun removeQuestion(questionId: Long) {
        diaryQuestionRepository.findByIdOrNull(questionId)?.let { it.active = false }
    }

    // 수업 날짜 도입 전 기록의 classDate 를 작성 시각 이전 가장 최근 수업일로 채운다. 강의가 지워졌거나 수업일을 못 찾으면 작성한 날짜(KST)로 둔다.
    @Transactional
    fun backfillSubmissionClassDates(): Int {
        val submissions = diarySubmissionRepository.findByClassDateIsNull()
        val classTimesByLectureId = lectureService.classTimesByLectureId(submissions.mapNotNull { it.lectureId }.distinct())
        submissions.forEach { submission ->
            val createdAtInKst = checkNotNull(submission.createdAt).atZone(KST)
            submission.classDate =
                submission.lectureId
                    ?.let { classTimesByLectureId[it] }
                    ?.let { lastClassDate(it, SemesterCalendar.dateRange(submission.year, submission.semester), createdAtInKst) }
                    ?: createdAtInKst.toLocalDate()
        }
        return submissions.size
    }
}

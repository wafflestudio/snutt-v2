package com.wafflestudio.snutt.api.v2.diary

import com.wafflestudio.snutt.api.auth.CurrentUserId
import com.wafflestudio.snutt.core.common.client.ClientInfo
import com.wafflestudio.snutt.core.common.client.CurrentClient
import com.wafflestudio.snutt.core.common.client.Language
import com.wafflestudio.snutt.core.common.client.select
import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.core.domain.diary.model.DiaryDailyClassType
import com.wafflestudio.snutt.core.domain.diary.model.DiarySubmission
import com.wafflestudio.snutt.core.domain.diary.model.QuestionAnswer
import com.wafflestudio.snutt.core.domain.diary.service.DiaryQuestionnaireDisplay
import com.wafflestudio.snutt.core.domain.diary.service.DiaryQuestionnaireRequest
import com.wafflestudio.snutt.core.domain.diary.service.DiaryService
import com.wafflestudio.snutt.core.domain.diary.service.DiarySubmissionRequest
import com.wafflestudio.snutt.core.domain.diary.service.DiaryTargetCandidate
import com.wafflestudio.snutt.core.domain.lecture.model.ClassPlaceAndTime
import com.wafflestudio.snutt.core.domain.timetable.dto.TimetableLectureDisplay
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate

data class DiaryQuestionnaireRequestDto(
    val lectureId: Long,
    val dailyClassTypes: List<String>,
)

data class DiarySubmissionRequestDto(
    val lectureId: Long,
    val dailyClassTypes: List<String>,
    val questionAnswers: List<QuestionAnswer>,
    val comment: String,
    val classDate: LocalDate? = null,
)

data class DiaryQuestionnaireResponse(
    val courseTitle: String,
    val questions: List<DiaryQuestionResponse>,
    val nextLecture: DiaryTargetLectureResponse?,
)

data class DiaryQuestionResponse(
    val id: Long,
    val question: String,
    val shortQuestion: String,
    val answers: List<String>,
    val shortAnswers: List<String>,
)

data class DiaryTargetLectureResponse(
    val lectureId: Long,
    val courseTitle: String,
    val instructor: String?,
    val credit: Int?,
    val classPlaceAndTimes: List<ClassPlaceAndTime>,
    val lastClassDate: LocalDate? = null,
)

data class DiaryTargetCandidateResponse(
    val lectureId: Long,
    val courseTitle: String,
    val heldToday: Boolean,
    val writable: Boolean,
    val lastClassDate: LocalDate?,
)

data class DiaryDailyClassTypeResponse(
    val id: Long,
    val name: String,
)

data class DiarySubmissionSummaryResponse(
    val id: Long,
    val lectureId: Long?,
    val year: Int,
    val semester: Semester,
    val courseTitle: String,
    val comment: String,
    val createdAt: Long,
    val classDate: LocalDate?,
    val shortQuestionReplies: List<DiaryShortQuestionReplyResponse>,
)

data class DiaryShortQuestionReplyResponse(
    val questionId: Long,
    val shortQuestion: String,
    val shortAnswer: String,
)

data class DiarySubmissionsOfYearSemesterResponse(
    val year: Int,
    val semester: Semester,
    val submissions: List<DiarySubmissionSummaryResponse>,
)

private fun DiaryQuestionnaireDisplay.toResponse(language: Language) =
    DiaryQuestionnaireResponse(
        courseTitle = language.select(courseTitle, courseTitleEn),
        questions =
            questions.map {
                DiaryQuestionResponse(
                    id = checkNotNull(it.id),
                    question = it.question,
                    shortQuestion = it.shortQuestion,
                    answers = it.answerList,
                    shortAnswers = it.shortAnswerList,
                )
            },
        nextLecture = nextLecture?.let { it.lecture.toResponse(language).copy(lastClassDate = it.lastClassDate) },
    )

private fun TimetableLectureDisplay.toResponse(language: Language) =
    DiaryTargetLectureResponse(
        lectureId = checkNotNull(lectureId),
        courseTitle = language.select(courseTitle, courseTitleEn),
        instructor = language.select(instructor, instructorEn),
        credit = credit,
        classPlaceAndTimes = classPlaceAndTimes,
    )

private fun DiaryTargetCandidate.toResponse(language: Language) =
    DiaryTargetCandidateResponse(
        lectureId = checkNotNull(lecture.lectureId),
        courseTitle = language.select(lecture.courseTitle, lecture.courseTitleEn),
        heldToday = heldToday,
        writable = writable,
        lastClassDate = lastClassDate,
    )

private fun DiaryDailyClassType.toResponse() = DiaryDailyClassTypeResponse(id = id!!, name = name)

@RestController
@RequestMapping("/v2/diaries")
class DiaryController(
    private val diaryService: DiaryService,
) {
    @PostMapping("/questionnaire")
    fun getQuestionnaire(
        @CurrentUserId userId: Long,
        @RequestBody body: DiaryQuestionnaireRequestDto,
        @CurrentClient clientInfo: ClientInfo,
    ): DiaryQuestionnaireResponse =
        diaryService
            .generateQuestionnaire(
                userId,
                DiaryQuestionnaireRequest(lectureId = body.lectureId, dailyClassTypes = body.dailyClassTypes),
            ).toResponse(clientInfo.language)

    @GetMapping("/target")
    fun getRandomTargetLecture(
        @CurrentUserId userId: Long,
        @RequestParam year: Int,
        @RequestParam semester: Semester,
        @CurrentClient clientInfo: ClientInfo,
    ): DiaryTargetLectureResponse {
        val target =
            diaryService.getDiaryTargetLecture(userId, year, semester, emptyList())
                ?: throw SnuttException(ErrorType.DIARY_TARGET_LECTURE_NOT_FOUND)
        return target.toResponse(clientInfo.language)
    }

    @GetMapping("/targets")
    fun getTargetLectureCandidates(
        @CurrentUserId userId: Long,
        @RequestParam year: Int,
        @RequestParam semester: Semester,
        @CurrentClient clientInfo: ClientInfo,
    ): List<DiaryTargetCandidateResponse> =
        diaryService.getDiaryTargetCandidates(userId, year, semester).map { it.toResponse(clientInfo.language) }

    @GetMapping("/daily-class-types")
    fun getDailyClassTypes(): List<DiaryDailyClassTypeResponse> = diaryService.getActiveDailyClassTypes().map { it.toResponse() }

    @GetMapping("/me")
    fun getMySubmissions(
        @CurrentUserId userId: Long,
    ): List<DiarySubmissionsOfYearSemesterResponse> {
        val submissions = diaryService.getMySubmissions(userId)
        val repliesMap = diaryService.getSubmissionIdShortQuestionRepliesMap(submissions)
        return submissions
            .groupBy { it.year to it.semester }
            .map { (key, list) ->
                DiarySubmissionsOfYearSemesterResponse(
                    year = key.first,
                    semester = key.second,
                    submissions =
                        list.map {
                            it.toSummary(
                                repliesMap[it.id].orEmpty().map { reply ->
                                    DiaryShortQuestionReplyResponse(reply.questionId, reply.shortQuestion, reply.shortAnswer)
                                },
                            )
                        },
                )
            }.sortedWith(compareByDescending<DiarySubmissionsOfYearSemesterResponse> { it.year }.thenByDescending { it.semester.value })
    }

    @PostMapping("")
    fun submitDiary(
        @CurrentUserId userId: Long,
        @RequestBody body: DiarySubmissionRequestDto,
    ) {
        diaryService.submitDiary(
            userId,
            DiarySubmissionRequest(
                lectureId = body.lectureId,
                dailyClassTypes = body.dailyClassTypes,
                questionAnswers = body.questionAnswers,
                comment = body.comment,
                classDate = body.classDate,
            ),
        )
    }

    @DeleteMapping("/{submissionId}")
    fun removeDiarySubmission(
        @CurrentUserId userId: Long,
        @PathVariable submissionId: Long,
    ) {
        diaryService.removeSubmission(submissionId, userId)
    }
}

private fun DiarySubmission.toSummary(replies: List<DiaryShortQuestionReplyResponse>): DiarySubmissionSummaryResponse =
    DiarySubmissionSummaryResponse(
        id = id!!,
        lectureId = lectureId,
        year = year,
        semester = semester,
        courseTitle = courseTitle,
        comment = comment,
        createdAt = checkNotNull(createdAt).toEpochMilli(),
        classDate = classDate,
        shortQuestionReplies = replies,
    )

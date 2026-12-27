package com.wafflestudio.snutt.api.v2.evaluation

import com.wafflestudio.snutt.api.auth.CurrentUserId
import com.wafflestudio.snutt.api.auth.EmailVerifiedRequired
import com.wafflestudio.snutt.core.common.client.ClientInfo
import com.wafflestudio.snutt.core.common.client.CurrentClient
import com.wafflestudio.snutt.core.common.client.Language
import com.wafflestudio.snutt.core.common.client.select
import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.common.pagination.CursorPage
import com.wafflestudio.snutt.core.domain.evaluation.dto.EvaluationSort
import com.wafflestudio.snutt.core.domain.evaluation.model.EvaluationTag
import com.wafflestudio.snutt.core.domain.evaluation.service.EvaluationReportRequest
import com.wafflestudio.snutt.core.domain.evaluation.service.EvaluationService
import com.wafflestudio.snutt.core.domain.evaluation.service.EvaluationUpdateRequest
import com.wafflestudio.snutt.core.domain.evaluation.service.EvaluationWriteRequest
import com.wafflestudio.snutt.core.domain.evaluation.service.LectureTakenByUser
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

data class EvaluationWriteRequestBody(
    @field:NotBlank val content: String,
    val gradeSatisfaction: Double,
    val teachingSkill: Double,
    val gains: Double,
    val lifeBalance: Double,
    val rating: Double,
)

data class TakenLectureResponse(
    val id: Long,
    val lectureId: Long,
    val title: String,
    val instructor: String,
    val courseNumber: String,
    val department: String?,
    val credit: Int?,
    val academicYear: String?,
    val category: String?,
    val classification: String?,
    val takenYear: Int,
    val takenSemester: Semester,
    val avgRating: Double?,
    val evalCount: Long,
    @param:Schema(
        description =
            "해당 강의에 해당 학기(`takenYear`, `takenSemester`)에 본인이 강의평을 썼으면 true, " +
                "강의평이 없거나 다른 학기에만 썼으면 false다.",
    )
    val myEvaluationExists: Boolean,
    @param:Schema(description = "해당 강의에 달린 강의평 중 최근 학기 순으로 최대 2개다. 수강 학기와 작성자를 구분하지 않는다.")
    val recentEvaluations: List<EvaluationResponse>,
)

internal fun LectureTakenByUser.toResponse(
    name: CourseName,
    language: Language,
    recentEvaluations: List<EvaluationResponse>,
) = TakenLectureResponse(
    id = requireNotNull(course.id),
    lectureId = lectureId,
    title = name.title,
    instructor = name.instructor,
    courseNumber = course.courseNumber,
    department = language.select(lecture.department, lecture.departmentEn),
    credit = lecture.credit,
    academicYear = language.select(lecture.academicYear, lecture.academicYearEn),
    category = language.select(lecture.category, lecture.categoryEn),
    classification = language.select(lecture.classification, lecture.classificationEn),
    takenYear = takenYear,
    takenSemester = takenSemester,
    avgRating = course.avgRating,
    evalCount = course.evalCount,
    myEvaluationExists = myEvaluationExists,
    recentEvaluations = recentEvaluations,
)

data class EvaluationUpdateRequestBody(
    val lectureId: Long? = null,
    val content: String? = null,
    val gradeSatisfaction: Double? = null,
    val teachingSkill: Double? = null,
    val gains: Double? = null,
    val lifeBalance: Double? = null,
    val rating: Double? = null,
)

data class EvaluationReportRequestBody(
    @field:NotBlank val content: String,
)

data class EvaluationResponse(
    val id: Long,
    val courseId: Long,
    val courseTitle: String,
    val instructor: String,
    val content: String,
    val gradeSatisfaction: Double?,
    val teachingSkill: Double?,
    val gains: Double?,
    val lifeBalance: Double?,
    val rating: Double,
    val likeCount: Long,
    val isLiked: Boolean,
    val fromSnuev: Boolean,
    val year: Int,
    val semester: Semester,
    val isMine: Boolean,
)

data class CourseEvaluationDetailsResponse(
    val courseId: Long,
    val evalCount: Long,
    val avgGradeSatisfaction: Double?,
    val avgTeachingSkill: Double?,
    val avgGains: Double?,
    val avgLifeBalance: Double?,
    val avgRating: Double?,
)

data class EvaluationTagResponse(
    val key: String,
    val title: String,
    val description: String,
)

@RestController
@EmailVerifiedRequired
class EvaluationController(
    private val evaluationService: EvaluationService,
    private val evaluationResponseMapper: EvaluationResponseMapper,
) {
    @GetMapping("/v2/courses/{courseId}/evaluations")
    fun getEvaluationsOfCourse(
        @CurrentUserId userId: Long,
        @PathVariable courseId: Long,
        @RequestParam(required = false) cursor: String?,
        @RequestParam(defaultValue = "20") limit: Int,
        @RequestParam(defaultValue = "LATEST") sort: EvaluationSort,
        @RequestParam(required = false) year: Int?,
        @RequestParam(required = false) semester: Semester?,
        @CurrentClient clientInfo: ClientInfo,
    ): CursorPage<EvaluationResponse> =
        evaluationService
            .getEvaluationsOfCourse(userId, courseId, cursor, limit, sort, year, semester, includeMine = true)
            .let { evaluationResponseMapper.toResponse(it, clientInfo.language) }

    @PostMapping("/v2/lectures/{lectureId}/evaluations")
    fun createEvaluation(
        @CurrentUserId userId: Long,
        @PathVariable lectureId: Long,
        @Valid @RequestBody body: EvaluationWriteRequestBody,
        @CurrentClient clientInfo: ClientInfo,
    ): EvaluationResponse =
        evaluationService
            .createEvaluation(
                userId,
                lectureId,
                EvaluationWriteRequest(
                    content = body.content,
                    gradeSatisfaction = body.gradeSatisfaction,
                    teachingSkill = body.teachingSkill,
                    gains = body.gains,
                    lifeBalance = body.lifeBalance,
                    rating = body.rating,
                ),
            ).let { evaluationResponseMapper.toResponse(it, clientInfo.language) }

    @GetMapping("/v2/courses/{courseId}/evaluations/me")
    fun getMyEvaluationsOfCourse(
        @CurrentUserId userId: Long,
        @PathVariable courseId: Long,
        @CurrentClient clientInfo: ClientInfo,
    ): List<EvaluationResponse> =
        evaluationService.getMyEvaluationsOfCourse(userId, courseId).let {
            evaluationResponseMapper.toResponse(it, clientInfo.language)
        }

    @GetMapping("/v2/courses/{courseId}/evaluation-summary")
    fun getEvaluationSummaryOfCourse(
        @PathVariable courseId: Long,
    ): CourseEvaluationDetailsResponse {
        val summary = evaluationService.getCourseEvaluationSummary(courseId)
        return CourseEvaluationDetailsResponse(
            courseId = courseId,
            evalCount = summary.evalCount,
            avgGradeSatisfaction = summary.avgGradeSatisfaction,
            avgTeachingSkill = summary.avgTeachingSkill,
            avgGains = summary.avgGains,
            avgLifeBalance = summary.avgLifeBalance,
            avgRating = summary.avgRating,
        )
    }

    @GetMapping("/v2/evaluations/me")
    fun getMyEvaluations(
        @CurrentUserId userId: Long,
        @RequestParam(required = false) cursor: String?,
        @RequestParam(defaultValue = "20") limit: Int,
        @CurrentClient clientInfo: ClientInfo,
    ): CursorPage<EvaluationResponse> =
        evaluationService.getMyEvaluations(userId, cursor, limit).let {
            evaluationResponseMapper.toResponse(it, clientInfo.language)
        }

    @GetMapping("/v2/evaluations/tags")
    fun getEvaluationTags(
        @CurrentClient clientInfo: ClientInfo,
    ): List<EvaluationTagResponse> =
        EvaluationTag.entries.map {
            EvaluationTagResponse(
                key = it.name,
                title = it.title.of(clientInfo.language),
                description = it.description.of(clientInfo.language),
            )
        }

    @GetMapping("/v2/evaluations/tags/{tag}")
    fun getEvaluationsByTag(
        @CurrentUserId userId: Long,
        @PathVariable tag: EvaluationTag,
        @RequestParam(required = false) cursor: String?,
        @RequestParam(defaultValue = "20") limit: Int,
        @CurrentClient clientInfo: ClientInfo,
    ): CursorPage<EvaluationResponse> =
        evaluationService.getEvaluationsByTag(userId, tag, cursor, limit).let {
            evaluationResponseMapper.toResponse(it, clientInfo.language)
        }

    @GetMapping("/v2/evaluations/{evaluationId}")
    fun getEvaluation(
        @CurrentUserId userId: Long,
        @PathVariable evaluationId: Long,
        @CurrentClient clientInfo: ClientInfo,
    ): EvaluationResponse =
        evaluationService.getEvaluation(userId, evaluationId).let {
            evaluationResponseMapper.toResponse(it, clientInfo.language)
        }

    @PatchMapping("/v2/evaluations/{evaluationId}")
    fun updateEvaluation(
        @CurrentUserId userId: Long,
        @PathVariable evaluationId: Long,
        @RequestBody body: EvaluationUpdateRequestBody,
        @CurrentClient clientInfo: ClientInfo,
    ): EvaluationResponse {
        val request =
            EvaluationUpdateRequest(
                moveToLectureId = body.lectureId,
                content = body.content,
                gradeSatisfaction = body.gradeSatisfaction,
                teachingSkill = body.teachingSkill,
                gains = body.gains,
                lifeBalance = body.lifeBalance,
                rating = body.rating,
            )
        return evaluationResponseMapper.toResponse(evaluationService.updateEvaluation(userId, evaluationId, request), clientInfo.language)
    }

    @DeleteMapping("/v2/evaluations/{evaluationId}")
    fun deleteEvaluation(
        @CurrentUserId userId: Long,
        @PathVariable evaluationId: Long,
    ) {
        evaluationService.deleteEvaluation(userId, evaluationId)
    }

    @PostMapping("/v2/evaluations/{evaluationId}/report")
    fun reportEvaluation(
        @CurrentUserId userId: Long,
        @PathVariable evaluationId: Long,
        @Valid @RequestBody body: EvaluationReportRequestBody,
    ) {
        evaluationService.reportEvaluation(userId, evaluationId, EvaluationReportRequest(content = body.content))
    }

    @PostMapping("/v2/evaluations/{evaluationId}/like")
    fun likeEvaluation(
        @CurrentUserId userId: Long,
        @PathVariable evaluationId: Long,
        @CurrentClient clientInfo: ClientInfo,
    ): EvaluationResponse = evaluationResponseMapper.toResponse(evaluationService.likeEvaluation(userId, evaluationId), clientInfo.language)

    @DeleteMapping("/v2/evaluations/{evaluationId}/like")
    fun cancelLikeEvaluation(
        @CurrentUserId userId: Long,
        @PathVariable evaluationId: Long,
        @CurrentClient clientInfo: ClientInfo,
    ): EvaluationResponse =
        evaluationResponseMapper.toResponse(evaluationService.cancelLikeEvaluation(userId, evaluationId), clientInfo.language)
}

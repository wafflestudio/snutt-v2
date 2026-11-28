package com.wafflestudio.snutt.v1compat.ev

import com.fasterxml.jackson.annotation.JsonProperty
import com.wafflestudio.snutt.core.common.client.ClientInfo
import com.wafflestudio.snutt.core.common.client.CurrentClient
import com.wafflestudio.snutt.core.common.client.Language
import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.core.domain.evaluation.dto.EvaluationSort
import com.wafflestudio.snutt.core.domain.evaluation.service.EvaluationReportRequest
import com.wafflestudio.snutt.core.domain.evaluation.service.EvaluationService
import com.wafflestudio.snutt.core.domain.evaluation.service.EvaluationUpdateRequest
import com.wafflestudio.snutt.core.domain.evaluation.service.EvaluationWriteRequest
import com.wafflestudio.snutt.core.domain.user.model.User
import com.wafflestudio.snutt.v1compat.auth.V1CurrentUser
import com.wafflestudio.snutt.v1compat.auth.V1EmailVerifiedRequired
import com.wafflestudio.snutt.v1compat.id.V1IdRepository
import com.wafflestudio.snutt.v1compat.id.V1IdTable
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

data class LegacyEvaluationWriteRequest(
    val content: String,
    @param:JsonProperty("grade_satisfaction")
    val gradeSatisfaction: Double,
    @param:JsonProperty("teaching_skill")
    val teachingSkill: Double,
    val gains: Double,
    @param:JsonProperty("life_balance")
    val lifeBalance: Double,
    val rating: Double,
)

data class LegacyEvaluationUpdateRequest(
    val content: String? = null,
    @param:JsonProperty("grade_satisfaction")
    val gradeSatisfaction: Double? = null,
    @param:JsonProperty("teaching_skill")
    val teachingSkill: Double? = null,
    val gains: Double? = null,
    @param:JsonProperty("life_balance")
    val lifeBalance: Double? = null,
    val rating: Double? = null,
    @param:JsonProperty("semester_lecture_id")
    val semesterLectureId: String? = null,
)

data class LegacyEvaluationReportRequest(
    val content: String,
)

data class LegacyMyLectureEvaluationsResponse(
    val evaluations: List<LegacyEvaluationWithSemesterDto>,
)

data class LegacyEvLectureSummaryResponse(
    val id: Long?,
    val title: String,
    val instructor: String?,
    val department: String?,
    @param:JsonProperty("course_number")
    val courseNumber: String,
    val credit: Int?,
    @param:JsonProperty("academic_year")
    val academicYear: String?,
    val category: String?,
    val classification: String?,
    val evaluation: LegacyEvAveragesDto,
)

data class LegacyEvAveragesDto(
    @param:JsonProperty("avg_grade_satisfaction")
    val avgGradeSatisfaction: Double?,
    @param:JsonProperty("avg_teaching_skill")
    val avgTeachingSkill: Double?,
    @param:JsonProperty("avg_gains")
    val avgGains: Double?,
    @param:JsonProperty("avg_life_balance")
    val avgLifeBalance: Double?,
    @param:JsonProperty("avg_rating")
    val avgRating: Double?,
    @param:JsonProperty("evaluation_count")
    val evaluationCount: Long,
)

data class LegacyEvaluationReportResponse(
    val id: Long?,
    @param:JsonProperty("lecture_evaluation_id")
    val lectureEvaluationId: Long,
    @param:JsonProperty("user_id")
    val userId: String?,
    val content: String,
    @param:JsonProperty("is_hidden")
    val isHidden: Boolean,
)

@RestController
@V1EmailVerifiedRequired
@RequestMapping(V1_EV_SERVICE_PATH, V1_EV_PATH, EV_SERVICE_PATH, EV_PATH)
class V1CompatEvController(
    private val v1Ids: V1IdRepository,
    private val evaluationService: EvaluationService,
    private val legacyCourseRepository: LegacyCourseRepository,
) {
    @GetMapping("/lectures/{lectureId}/evaluations")
    fun getEvaluationsOfLecture(
        @V1CurrentUser user: User,
        @PathVariable lectureId: Long,
        @RequestParam(required = false) cursor: String?,
        @Parameter(schema = Schema(allowableValues = ["latest", "recommended"]))
        @RequestParam(required = false)
        sort: String?,
        @RequestParam(required = false) year: Int?,
        @RequestParam(required = false) semester: Semester?,
        @Parameter(description = "true면 본인 강의평을 첫 페이지 맨 위에 포함한다")
        @RequestParam("include_mine", defaultValue = "false")
        includeMine: Boolean,
    ): LegacyEvCursorPage<LegacyEvaluationWithSemesterDto> {
        val page =
            evaluationService.getEvaluationsOfCourse(
                userId = user.id!!,
                courseId = lectureId,
                cursor = legacyCursor(cursor),
                sort = legacyEvaluationSort(sort),
                year = year,
                semester = semester,
                includeMine = includeMine,
            )
        val userIds = v1Ids.v1Ids(V1IdTable.USER, page.content.mapNotNull { it.evaluation.userId })
        return page.toLegacyEvPage { it.toLegacyWithSemester(it.evaluation.userId?.let(userIds::getValue)) }
    }

    @PostMapping("/semester-lectures/{semesterLectureId}/evaluations")
    fun createEvaluation(
        @V1CurrentUser user: User,
        @PathVariable semesterLectureId: Long,
        @RequestBody body: LegacyEvaluationWriteRequest,
    ): LegacyEvaluationCreateResponse =
        evaluationService
            .createEvaluation(
                user.id!!,
                semesterLectureId,
                EvaluationWriteRequest(
                    content = body.content,
                    gradeSatisfaction = body.gradeSatisfaction,
                    teachingSkill = body.teachingSkill,
                    gains = body.gains,
                    lifeBalance = body.lifeBalance,
                    rating = body.rating,
                ),
            ).toLegacyCreate(user.idV1)

    @GetMapping("/lectures/{lectureId}/evaluations/users/me")
    fun getMyEvaluationsOfLecture(
        @V1CurrentUser user: User,
        @PathVariable lectureId: Long,
    ): LegacyMyLectureEvaluationsResponse {
        val evaluations = evaluationService.getMyEvaluationsOfCourse(user.id!!, lectureId)
        return LegacyMyLectureEvaluationsResponse(evaluations = evaluations.map { it.toLegacyWithSemester(user.idV1) })
    }

    @GetMapping("/lectures/{lectureId}/evaluation-summary")
    fun getEvaluationSummaryOfLecture(
        @PathVariable lectureId: Long,
        @CurrentClient clientInfo: ClientInfo,
    ): LegacyEvLectureSummaryResponse {
        val course = legacyCourseRepository.get(lectureId).localized(clientInfo.language)
        return LegacyEvLectureSummaryResponse(
            id = course.id,
            title = course.title,
            instructor = course.instructor,
            department = course.department,
            courseNumber = course.courseNumber,
            credit = course.credit,
            academicYear = course.academicYear,
            category = course.category,
            classification = course.classification,
            evaluation =
                LegacyEvAveragesDto(
                    avgGradeSatisfaction = course.avgGradeSatisfaction,
                    avgTeachingSkill = course.avgTeachingSkill,
                    avgGains = course.avgGains,
                    avgLifeBalance = course.avgLifeBalance,
                    avgRating = course.avgRating,
                    evaluationCount = course.evalCount,
                ),
        )
    }

    @GetMapping("/evaluations/users/me")
    fun getMyEvaluations(
        @V1CurrentUser user: User,
        @RequestParam(required = false) cursor: String?,
        @CurrentClient clientInfo: ClientInfo,
    ): LegacyEvCursorPage<LegacyEvaluationWithLectureDto> {
        val page = evaluationService.getMyEvaluations(user.id!!, legacyCursor(cursor))
        val courseMap = courseMap(page.content.map { it.evaluation.courseId }, clientInfo.language)
        val userIds = v1Ids.v1Ids(V1IdTable.USER, page.content.mapNotNull { it.evaluation.userId })
        return page.toLegacyEvPage { it.toLegacyWithLecture(courseMap, it.evaluation.userId?.let(userIds::getValue)) }
    }

    @GetMapping("/evaluations/{evaluationId}")
    fun getEvaluation(
        @V1CurrentUser user: User,
        @PathVariable evaluationId: Long,
    ): LegacyEvaluationWithSemesterDto {
        val display = evaluationService.getEvaluation(user.id!!, evaluationId)
        return display.toLegacyWithSemester(display.evaluation.userId?.let { v1Ids.v1Id(V1IdTable.USER, it) })
    }

    @PatchMapping("/evaluations/{evaluationId}")
    fun updateEvaluation(
        @V1CurrentUser user: User,
        @PathVariable evaluationId: Long,
        @RequestBody body: LegacyEvaluationUpdateRequest,
    ): LegacyEvaluationWithSemesterDto {
        val request =
            EvaluationUpdateRequest(
                moveToLectureId =
                    body.semesterLectureId?.let {
                        it.toLongOrNull()
                            ?: throw SnuttException(ErrorType.EVALUATION_TARGET_NOT_FOUND)
                    },
                content = body.content,
                gradeSatisfaction = body.gradeSatisfaction,
                teachingSkill = body.teachingSkill,
                gains = body.gains,
                lifeBalance = body.lifeBalance,
                rating = body.rating,
            )
        val display = evaluationService.updateEvaluation(user.id!!, evaluationId, request)
        return display.toLegacyWithSemester(display.evaluation.userId?.let { v1Ids.v1Id(V1IdTable.USER, it) }, nullScoresAsZero = false)
    }

    @DeleteMapping("/evaluations/{evaluationId}")
    fun deleteEvaluation(
        @V1CurrentUser user: User,
        @PathVariable evaluationId: Long,
    ) {
        evaluationService.deleteEvaluation(user.id!!, evaluationId)
    }

    @PostMapping("/evaluations/{evaluationId}/report")
    fun reportEvaluation(
        @V1CurrentUser user: User,
        @PathVariable evaluationId: Long,
        @RequestBody body: LegacyEvaluationReportRequest,
    ): LegacyEvaluationReportResponse {
        val report = evaluationService.reportEvaluation(user.id!!, evaluationId, EvaluationReportRequest(content = body.content))
        return LegacyEvaluationReportResponse(
            id = report.id,
            lectureEvaluationId = report.evaluationId,
            userId = user.idV1,
            content = report.content,
            isHidden = report.isHidden,
        )
    }

    @PostMapping("/evaluations/{evaluationId}/likes")
    fun likeEvaluation(
        @V1CurrentUser user: User,
        @PathVariable evaluationId: Long,
    ): LegacyEvaluationLikeResponse = evaluationService.likeEvaluation(user.id!!, evaluationId).toLegacyLike()

    @DeleteMapping("/evaluations/{evaluationId}/likes")
    fun cancelLikeEvaluation(
        @V1CurrentUser user: User,
        @PathVariable evaluationId: Long,
    ): LegacyEvaluationLikeResponse = evaluationService.cancelLikeEvaluation(user.id!!, evaluationId).toLegacyLike()

    @GetMapping("/tags/main")
    fun getMainTags(
        @CurrentClient clientInfo: ClientInfo,
    ): LegacyEvTagGroupDto = legacyMainTagGroup(clientInfo.language)

    @GetMapping("/tags/main/{tagId}/evaluations")
    fun getMainTagEvaluations(
        @V1CurrentUser user: User,
        @PathVariable tagId: Long,
        @RequestParam(required = false) cursor: String?,
        @CurrentClient clientInfo: ClientInfo,
    ): LegacyEvCursorPage<LegacyEvaluationWithLectureDto> {
        val tag = evaluationTagOfLegacyId(tagId) ?: throw SnuttException(ErrorType.INVALID_PARAMETER)
        val page = evaluationService.getEvaluationsByTag(user.id!!, tag, legacyCursor(cursor))
        val courseMap = courseMap(page.content.map { it.evaluation.courseId }, clientInfo.language)
        val userIds = v1Ids.v1Ids(V1IdTable.USER, page.content.mapNotNull { it.evaluation.userId })
        return page.toLegacyEvPage { it.toLegacyWithLecture(courseMap, it.evaluation.userId?.let(userIds::getValue)) }
    }

    private fun courseMap(
        courseIds: Collection<Long>,
        language: Language,
    ): Map<Long, LegacyCourseMetadata> = legacyCourseRepository.getByIds(courseIds).mapValues { it.value.localized(language) }
}

/**
 * 강의평 웹은 첫 페이지에 `cursor=`(빈 값)를 보낼 수 있다. v1 EV PageUtils.getCursor는 해석할 수 없는 커서를 모두 null(첫 페이지)로
 * 봤으므로 빈 값은 커서 없음으로 넘긴다. 빈 값이 아닌 잘못된 커서는 v2처럼 400으로 남긴다.
 */
private fun legacyCursor(cursor: String?): String? = cursor?.takeIf { it.isNotBlank() }

private fun legacyEvaluationSort(value: String?): EvaluationSort {
    if (value.isNullOrEmpty()) return EvaluationSort.LATEST
    return EvaluationSort.entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
        ?: throw SnuttException(ErrorType.INVALID_EVALUATION_SORT)
}

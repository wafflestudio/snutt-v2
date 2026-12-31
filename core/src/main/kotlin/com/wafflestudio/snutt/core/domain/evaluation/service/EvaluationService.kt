package com.wafflestudio.snutt.core.domain.evaluation.service

import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.core.common.error.conflictAs
import com.wafflestudio.snutt.core.common.pagination.CursorCodec
import com.wafflestudio.snutt.core.common.pagination.CursorPage
import com.wafflestudio.snutt.core.common.pagination.validateLimit
import com.wafflestudio.snutt.core.common.util.SemesterCalendar
import com.wafflestudio.snutt.core.domain.evaluation.dto.CourseAggregate
import com.wafflestudio.snutt.core.domain.evaluation.dto.EvaluationCursor
import com.wafflestudio.snutt.core.domain.evaluation.dto.EvaluationIdCursor
import com.wafflestudio.snutt.core.domain.evaluation.dto.EvaluationSort
import com.wafflestudio.snutt.core.domain.evaluation.model.Evaluation
import com.wafflestudio.snutt.core.domain.evaluation.model.EvaluationLike
import com.wafflestudio.snutt.core.domain.evaluation.model.EvaluationReport
import com.wafflestudio.snutt.core.domain.evaluation.model.EvaluationTag
import com.wafflestudio.snutt.core.domain.evaluation.repository.CourseRepository
import com.wafflestudio.snutt.core.domain.evaluation.repository.EvaluationLikeRepository
import com.wafflestudio.snutt.core.domain.evaluation.repository.EvaluationReportRepository
import com.wafflestudio.snutt.core.domain.evaluation.repository.EvaluationRepository
import com.wafflestudio.snutt.core.domain.lecture.model.Lecture
import com.wafflestudio.snutt.core.domain.lecture.repository.LectureRepository
import org.springframework.data.domain.Limit
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

data class EvaluationWriteRequest(
    val content: String,
    val gradeSatisfaction: Double,
    val teachingSkill: Double,
    val gains: Double,
    val lifeBalance: Double,
    val rating: Double,
)

data class EvaluationUpdateRequest(
    val content: String? = null,
    val gradeSatisfaction: Double? = null,
    val teachingSkill: Double? = null,
    val gains: Double? = null,
    val lifeBalance: Double? = null,
    val rating: Double? = null,
    val moveToLectureId: Long? = null,
)

data class EvaluationReportRequest(
    val content: String,
)

data class EvaluationDisplay(
    val evaluation: Evaluation,
    val isLiked: Boolean,
    val isMine: Boolean,
)

@Service
class EvaluationService(
    private val evaluationRepository: EvaluationRepository,
    private val evaluationLikeRepository: EvaluationLikeRepository,
    private val evaluationReportRepository: EvaluationReportRepository,
    private val lectureRepository: LectureRepository,
    private val courseRepository: CourseRepository,
    private val courseAggregateUpdater: CourseAggregateUpdater,
    private val cursorCodec: CursorCodec,
) {
    companion object {
        private const val MIN_CONTENT_LENGTH = 20
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun createEvaluation(
        userId: Long,
        lectureId: Long,
        request: EvaluationWriteRequest,
    ): EvaluationDisplay {
        val content = normalizeContent(request.content)
        val lecture = getLectureForEvaluation(lectureId)
        val courseId = lecture.courseId ?: throw SnuttException(ErrorType.EVALUATION_TARGET_NOT_FOUND)
        val course = courseRepository.findForUpdateById(courseId) ?: throw SnuttException(ErrorType.COURSE_NOT_FOUND)
        validateRatings(request.gradeSatisfaction, request.teachingSkill, request.gains, request.lifeBalance, request.rating)
        ensureNotEvaluated(courseId, lecture.year, lecture.semester, userId)
        val evaluation =
            conflictAs(ErrorType.DUPLICATE_EVALUATION) {
                evaluationRepository.save(
                    Evaluation(
                        courseId = courseId,
                        userId = userId,
                        year = lecture.year,
                        semester = lecture.semester,
                        content = content,
                        gradeSatisfaction = request.gradeSatisfaction,
                        teachingSkill = request.teachingSkill,
                        gains = request.gains,
                        lifeBalance = request.lifeBalance,
                        rating = request.rating,
                    ),
                )
            }
        courseAggregateUpdater.update(course)
        return evaluation.toDisplay(userId, isLiked = false)
    }

    @Transactional(readOnly = true)
    fun getEvaluationsOfCourse(
        userId: Long,
        courseId: Long,
        cursor: String?,
        limit: Int,
        sort: EvaluationSort = EvaluationSort.LATEST,
        year: Int? = null,
        semester: Semester? = null,
        includeMine: Boolean,
    ): CursorPage<EvaluationDisplay> {
        validateLimit(limit)
        val courseIds = reviewCourseIds(courseId)
        val totalCount = evaluationRepository.countVisible(courseIds, year, semester)
        val page =
            evaluationRepository.findPageOfCourse(
                courseIds = courseIds,
                userId = userId,
                year = year,
                semester = semester,
                cursor = decodeEvaluationCursor(cursor, sort),
                pageSize = limit + 1,
                sort = sort,
                includeMine = includeMine,
            )
        return cursorCodec.pageOf(page, limit, totalCount, { it.toCursor(sort, userId) }) { it.toDisplays(userId) }
    }

    fun getRecentEvaluationsOfCourses(
        userId: Long,
        courseIds: Collection<Long>,
        limit: Int,
    ): Map<Long, List<EvaluationDisplay>> =
        evaluationRepository
            .findRecentOfCourses(courseIds, limit)
            .toDisplays(userId)
            .groupBy { it.evaluation.courseId }

    @Transactional(readOnly = true)
    fun getMyEvaluationsOfCourse(
        userId: Long,
        courseId: Long,
    ): List<EvaluationDisplay> {
        val courseIds = reviewCourseIds(courseId)
        return evaluationRepository
            .findByCourseIdInAndUserIdAndIsHiddenFalseOrderByYearDescSemesterDescIdDesc(courseIds, userId)
            .toDisplays(userId)
    }

    @Transactional(readOnly = true)
    fun getCourseEvaluationSummary(courseId: Long): CourseAggregate = evaluationRepository.findCourseAggregate(reviewCourseIds(courseId))

    private fun reviewCourseIds(courseId: Long): List<Long> =
        courseRepository.findCourseIdsSharingTitleAndInstructor(courseId).takeIf { it.isNotEmpty() }
            ?: throw SnuttException(ErrorType.COURSE_NOT_FOUND)

    fun getMyEvaluations(
        userId: Long,
        cursor: String?,
        limit: Int,
    ): CursorPage<EvaluationDisplay> {
        validateLimit(limit)
        val totalCount = evaluationRepository.countByUserIdAndIsHiddenFalse(userId)
        val page = evaluationRepository.findMine(userId, decodeEvaluationIdCursor(cursor), Limit.of(limit + 1))
        return cursorCodec.pageOf(page, limit, totalCount, { EvaluationIdCursor(it.id!!) }) { it.toDisplays(userId) }
    }

    fun getEvaluationsByTag(
        userId: Long,
        tag: EvaluationTag,
        cursor: String?,
        limit: Int,
    ): CursorPage<EvaluationDisplay> {
        validateLimit(limit)
        val page = evaluationRepository.findByTag(tag, decodeEvaluationIdCursor(cursor), limit + 1)
        return cursorCodec.pageOf(page, limit, null, { EvaluationIdCursor(it.id!!) }) { it.toDisplays(userId) }
    }

    fun getEvaluation(
        userId: Long,
        evaluationId: Long,
    ): EvaluationDisplay =
        (evaluationRepository.findByIdAndIsHiddenFalse(evaluationId) ?: throw SnuttException(ErrorType.EVALUATION_NOT_FOUND))
            .toDisplay(userId)

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun updateEvaluation(
        userId: Long,
        evaluationId: Long,
        request: EvaluationUpdateRequest,
    ): EvaluationDisplay {
        val moveTo = request.moveToLectureId?.let(::getLectureForEvaluation)
        val evaluation = lockMyEvaluation(userId, evaluationId)
        val course = courseRepository.findForUpdateById(evaluation.courseId) ?: throw SnuttException(ErrorType.COURSE_NOT_FOUND)
        validateRatings(request.gradeSatisfaction, request.teachingSkill, request.gains, request.lifeBalance, request.rating)
        val content = request.content?.let(::normalizeContent)
        if (moveTo != null && moveTo.courseId != evaluation.courseId) throw SnuttException(ErrorType.EVALUATION_LECTURE_MISMATCH)

        val changed = evaluation.apply(request, content, moveTo)
        if (changed) {
            evaluation.likeCount = 0
            evaluationLikeRepository.deleteByEvaluationId(evaluationId)
        }
        if (moveTo != null && (moveTo.year != evaluation.year || moveTo.semester != evaluation.semester)) {
            ensureNotEvaluated(evaluation.courseId, moveTo.year, moveTo.semester, userId)
            evaluation.year = moveTo.year
            evaluation.semester = moveTo.semester
            conflictAs(ErrorType.DUPLICATE_EVALUATION) { evaluationRepository.flush() }
        }
        courseAggregateUpdater.update(course)
        return if (changed) evaluation.toDisplay(userId, isLiked = false) else evaluation.toDisplay(userId)
    }

    private fun Evaluation.apply(
        request: EvaluationUpdateRequest,
        newContent: String?,
        moveTo: Lecture?,
    ): Boolean {
        val before = contentSnapshot()
        newContent?.let { content = it }
        request.gradeSatisfaction?.let { gradeSatisfaction = it }
        request.teachingSkill?.let { teachingSkill = it }
        request.gains?.let { gains = it }
        request.lifeBalance?.let { lifeBalance = it }
        request.rating?.let { rating = it }
        val moved = moveTo != null && (moveTo.year != year || moveTo.semester != semester)
        return moved || before != contentSnapshot()
    }

    private fun Evaluation.contentSnapshot() = listOf(content, gradeSatisfaction, teachingSkill, gains, lifeBalance, rating)

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun deleteEvaluation(
        userId: Long,
        evaluationId: Long,
    ) {
        val evaluation = lockMyEvaluation(userId, evaluationId)
        evaluation.isHidden = true
        courseAggregateUpdater.update(evaluation.courseId)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun reportEvaluation(
        userId: Long,
        evaluationId: Long,
        request: EvaluationReportRequest,
    ): EvaluationReport {
        if (request.content.isBlank()) throw SnuttException(ErrorType.EVALUATION_REPORT_CONTENT_BLANK)
        val evaluation =
            evaluationRepository.findByIdAndIsHiddenFalse(evaluationId)
                ?: throw SnuttException(ErrorType.EVALUATION_NOT_FOUND)
        if (evaluation.userId == userId) throw SnuttException(ErrorType.MY_EVALUATION_REPORT)
        return conflictAs(ErrorType.DUPLICATE_EVALUATION_REPORT) {
            evaluationReportRepository.saveAndFlush(
                EvaluationReport(evaluationId = evaluationId, userId = userId, content = request.content),
            )
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun likeEvaluation(
        userId: Long,
        evaluationId: Long,
    ): EvaluationDisplay {
        val evaluation = lockEvaluation(evaluationId)
        conflictAs(ErrorType.DUPLICATE_EVALUATION_LIKE) {
            evaluationLikeRepository.save(EvaluationLike(evaluationId = evaluationId, userId = userId))
        }
        evaluation.likeCount += 1
        return evaluation.toDisplay(userId, isLiked = true)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun cancelLikeEvaluation(
        userId: Long,
        evaluationId: Long,
    ): EvaluationDisplay {
        val evaluation = lockEvaluation(evaluationId)
        val deleted = evaluationLikeRepository.deleteByEvaluationIdAndUserId(evaluationId, userId)
        if (deleted == 0) throw SnuttException(ErrorType.EVALUATION_NOT_LIKED)
        evaluation.likeCount = (evaluation.likeCount - 1).coerceAtLeast(0)
        return evaluation.toDisplay(userId, isLiked = false)
    }

    private fun getLectureForEvaluation(lectureId: Long): Lecture {
        val lecture = lectureRepository.findByIdOrNull(lectureId) ?: throw SnuttException(ErrorType.LECTURE_NOT_FOUND)
        if (!SemesterCalendar.hasStarted(lecture.year, lecture.semester)) throw SnuttException(ErrorType.EVALUATION_SEMESTER_NOT_STARTED)
        return lecture
    }

    private fun lockEvaluation(evaluationId: Long): Evaluation =
        evaluationRepository.findForUpdateByIdAndIsHiddenFalse(evaluationId) ?: throw SnuttException(ErrorType.EVALUATION_NOT_FOUND)

    private fun lockMyEvaluation(
        userId: Long,
        evaluationId: Long,
    ): Evaluation =
        lockEvaluation(evaluationId).also {
            if (it.userId != userId) throw SnuttException(ErrorType.NOT_MY_EVALUATION)
        }

    private fun ensureNotEvaluated(
        courseId: Long,
        year: Int,
        semester: Semester,
        userId: Long,
    ) {
        if (evaluationRepository.existsByCourseIdAndYearAndSemesterAndUserIdAndIsHiddenFalse(courseId, year, semester, userId)) {
            throw SnuttException(ErrorType.DUPLICATE_EVALUATION)
        }
    }

    private fun normalizeContent(content: String): String =
        content.trim().also {
            if (it.length < MIN_CONTENT_LENGTH) throw SnuttException(ErrorType.EVALUATION_CONTENT_TOO_SHORT)
        }

    private fun validateRatings(vararg ratings: Double?) {
        if (ratings.filterNotNull().any { it < 1.0 || it > 5.0 }) {
            throw SnuttException(ErrorType.EVALUATION_RATING_OUT_OF_RANGE)
        }
    }

    private fun decodeEvaluationCursor(
        cursor: String?,
        sort: EvaluationSort,
    ): EvaluationCursor? =
        cursorCodec.decode<EvaluationCursor>(cursor)?.also {
            val validSortKey =
                when (sort) {
                    EvaluationSort.LATEST -> it.year > 0
                    EvaluationSort.RECOMMENDED -> it.likeCount != null && it.likeCount >= 0
                }
            if (it.sort != sort || it.evaluationId <= 0 || !validSortKey) throw SnuttException(ErrorType.INVALID_CURSOR)
        }

    private fun decodeEvaluationIdCursor(cursor: String?): Long? =
        cursorCodec.decode<EvaluationIdCursor>(cursor)?.let {
            if (it.evaluationId <= 0) throw SnuttException(ErrorType.INVALID_CURSOR)
            it.evaluationId
        }

    private fun Collection<Evaluation>.toDisplays(userId: Long): List<EvaluationDisplay> {
        if (isEmpty()) return emptyList()
        val likedEvaluationIds =
            evaluationLikeRepository
                .findByUserIdAndEvaluationIdIn(userId, map { it.id!! })
                .map { it.evaluationId }
                .toSet()
        return map { it.toDisplay(userId, it.id in likedEvaluationIds) }
    }

    private fun Evaluation.toCursor(
        sort: EvaluationSort,
        viewerId: Long,
    ): EvaluationCursor =
        EvaluationCursor(
            sort = sort,
            year = year,
            semester = semester,
            evaluationId = id!!,
            likeCount = likeCount.takeIf { sort == EvaluationSort.RECOMMENDED },
            mine = userId == viewerId,
        )

    private fun Evaluation.toDisplay(
        userId: Long,
        isLiked: Boolean = evaluationLikeRepository.existsByEvaluationIdAndUserId(id!!, userId),
    ) = EvaluationDisplay(
        evaluation = this,
        isLiked = isLiked,
        isMine = this.userId == userId,
    )
}

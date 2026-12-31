package com.wafflestudio.snutt.core.domain.evaluation.service

import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.common.model.YearAndSemester
import com.wafflestudio.snutt.core.common.pagination.validateLimit
import com.wafflestudio.snutt.core.common.util.SemesterCalendar
import com.wafflestudio.snutt.core.domain.coursebook.repository.CoursebookRepository
import com.wafflestudio.snutt.core.domain.evaluation.model.Course
import com.wafflestudio.snutt.core.domain.evaluation.repository.CourseRepository
import com.wafflestudio.snutt.core.domain.evaluation.repository.EvaluationRepository
import com.wafflestudio.snutt.core.domain.lecture.model.Lecture
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

data class LectureTakenByUser(
    val course: Course,
    val lecture: Lecture,
    val takenYear: Int,
    val takenSemester: Semester,
    val evalCount: Long,
    val avgRating: Double?,
    val myEvaluationExists: Boolean,
    val recentEvaluations: List<EvaluationDisplay>,
) {
    val lectureId: Long get() = checkNotNull(lecture.id)
}

@Service
class TakenLectureService(
    private val coursebookRepository: CoursebookRepository,
    private val courseRepository: CourseRepository,
    private val evaluationRepository: EvaluationRepository,
    private val evaluationService: EvaluationService,
) {
    companion object {
        private const val RECENT_EVALUATION_COUNT = 2
    }

    @Transactional(readOnly = true)
    fun getMyLatestLectures(
        userId: Long,
        excludeEvaluated: Boolean,
        limit: Int,
    ): List<LectureTakenByUser> {
        validateLimit(limit)
        val latestStarted = SemesterCalendar.latestStarted() ?: return emptyList()
        val targetSemesters =
            coursebookRepository
                .findLatestTwoUpTo(latestStarted.year, latestStarted.semester)
                .map { YearAndSemester(it.year, it.semester) }
        if (targetSemesters.isEmpty()) return emptyList()

        val rows =
            courseRepository
                .findTakenLectures(userId, targetSemesters)
                .distinctBy { Triple(it.course.id, it.year, it.semester) }
        if (rows.isEmpty()) return emptyList()

        val evaluated =
            evaluationRepository
                .findEvaluatedCourseSemesters(userId, rows.map { it.course.id!! }.distinct())
                .map { Triple(it.courseId, it.year, it.semester) }
                .toSet()
        val targetRows =
            rows
                .filterNot { excludeEvaluated && Triple(it.course.id, it.year, it.semester) in evaluated }
                .take(limit)
        if (targetRows.isEmpty()) return emptyList()

        val members = courseRepository.findGroupMembers(targetRows.map { it.course.id!! }.distinct())
        val groups = members.groupBy { it.courseId }
        val recentEvaluations =
            evaluationService.getRecentEvaluationsOfCourses(
                userId,
                members.map { it.memberId }.distinct(),
                RECENT_EVALUATION_COUNT,
            )
        return targetRows.map { row ->
            val group = groups.getValue(row.course.id!!)
            val count = group.sumOf { it.evalCount }
            val recent =
                group
                    .flatMap { recentEvaluations[it.memberId].orEmpty() }
                    .sortedWith(
                        compareByDescending<EvaluationDisplay> {
                            it.evaluation.year
                        }.thenByDescending { it.evaluation.semester }.thenByDescending { it.evaluation.id },
                    ).take(RECENT_EVALUATION_COUNT)
            LectureTakenByUser(
                course = row.course,
                lecture = row.lecture,
                takenYear = row.year,
                takenSemester = row.semester,
                evalCount = count,
                avgRating = if (count == 0L) null else group.sumOf { (it.avgRating ?: 0.0) * it.evalCount } / count,
                myEvaluationExists = Triple(row.course.id, row.year, row.semester) in evaluated,
                recentEvaluations = recent,
            )
        }
    }
}

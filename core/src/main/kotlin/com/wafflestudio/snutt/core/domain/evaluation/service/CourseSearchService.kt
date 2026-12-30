package com.wafflestudio.snutt.core.domain.evaluation.service

import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.core.common.pagination.CursorCodec
import com.wafflestudio.snutt.core.common.pagination.CursorPage
import com.wafflestudio.snutt.core.common.pagination.validateLimit
import com.wafflestudio.snutt.core.common.util.SemesterCalendar
import com.wafflestudio.snutt.core.domain.evaluation.dto.CourseAggregate
import com.wafflestudio.snutt.core.domain.evaluation.dto.CourseSearchCriteria
import com.wafflestudio.snutt.core.domain.evaluation.dto.CourseSearchCursor
import com.wafflestudio.snutt.core.domain.evaluation.model.Course
import com.wafflestudio.snutt.core.domain.evaluation.repository.CourseRepository
import com.wafflestudio.snutt.core.domain.evaluation.repository.CourseSearchHit
import com.wafflestudio.snutt.core.domain.evaluation.repository.EvaluatedCourseSemester
import com.wafflestudio.snutt.core.domain.evaluation.repository.EvaluationRepository
import com.wafflestudio.snutt.core.domain.lecture.model.Lecture
import com.wafflestudio.snutt.core.domain.lecture.repository.LectureRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

data class CourseLectureDisplay(
    val lecture: Lecture,
    val myEvaluationExists: Boolean,
)

data class CourseWithLectures(
    val course: Course,
    val evaluation: CourseAggregate,
    val lectures: List<CourseLectureDisplay>,
)

@Service
class CourseSearchService(
    private val courseRepository: CourseRepository,
    private val lectureRepository: LectureRepository,
    private val evaluationRepository: EvaluationRepository,
    private val cursorCodec: CursorCodec,
) {
    @Transactional(readOnly = true)
    fun search(
        criteria: CourseSearchCriteria,
        cursor: String?,
        limit: Int,
    ): CursorPage<CourseSearchHit> {
        validateLimit(limit)
        val decoded =
            cursorCodec.decode<CourseSearchCursor>(cursor)?.also {
                if (it.evalCount < 0 || it.courseId <= 0) throw SnuttException(ErrorType.INVALID_CURSOR)
            }
        return cursorCodec.pageOf(
            items = courseRepository.search(criteria, decoded, limit + 1),
            pageSize = limit,
            cursorOf = { CourseSearchCursor(it.evalCount, it.course.id!!) },
            transform = { it },
        )
    }

    @Transactional(readOnly = true)
    fun getCourseWithLectures(
        courseId: Long,
        userId: Long,
    ): CourseWithLectures {
        val course = courseRepository.findById(courseId).orElseThrow { SnuttException(ErrorType.COURSE_NOT_FOUND) }
        val courseIds = courseRepository.findCourseIdsSharingTitleAndInstructor(courseId)
        val evaluated = evaluationRepository.findEvaluatedCourseSemesters(userId, courseIds).toSet()
        val lectures = lectureRepository.findByCourseIdInOrderByYearDescSemesterDescIdAsc(courseIds)
        return CourseWithLectures(
            course = course,
            evaluation = evaluationRepository.findCourseAggregate(courseIds),
            lectures =
                lectures.filter { SemesterCalendar.hasStarted(it.year, it.semester) }.map {
                    CourseLectureDisplay(it, EvaluatedCourseSemester(it.courseId!!, it.year, it.semester) in evaluated)
                },
        )
    }
}

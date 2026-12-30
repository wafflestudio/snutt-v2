package com.wafflestudio.snutt.api.v2.evaluation

import com.wafflestudio.snutt.api.auth.CurrentUserId
import com.wafflestudio.snutt.api.auth.EmailVerifiedRequired
import com.wafflestudio.snutt.core.common.client.ClientInfo
import com.wafflestudio.snutt.core.common.client.CurrentClient
import com.wafflestudio.snutt.core.common.client.select
import com.wafflestudio.snutt.core.common.enums.LectureCategoryPre2025
import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.core.common.model.YearAndSemester
import com.wafflestudio.snutt.core.common.pagination.CursorPage
import com.wafflestudio.snutt.core.domain.evaluation.dto.CourseSearchCriteria
import com.wafflestudio.snutt.core.domain.evaluation.model.Course
import com.wafflestudio.snutt.core.domain.evaluation.service.CourseSearchService
import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

data class CourseResponse(
    val id: Long,
    val title: String,
    val instructor: String,
    val courseNumber: String,
    val evaluation: CourseEvaluationSummaryResponse,
)

data class CourseEvaluationSummaryResponse(
    val avgRating: Double?,
    val evalCount: Long,
)

data class CourseLectureResponse(
    val id: Long,
    val courseId: Long,
    val courseNumber: String,
    val lectureNumber: String,
    val courseTitle: String,
    val credit: Int,
    val academicYear: String?,
    val classification: String?,
    val category: String?,
    val department: String?,
    val year: Int,
    val semester: Semester,
    val myEvaluationExists: Boolean,
)

data class CourseDetailResponse(
    val course: CourseResponse,
    val lectures: List<CourseLectureResponse>,
)

private fun Course.toResponse(
    name: CourseName,
    avgRating: Double?,
    evalCount: Long,
) = CourseResponse(
    id = id!!,
    title = name.title,
    instructor = name.instructor,
    courseNumber = courseNumber,
    evaluation = CourseEvaluationSummaryResponse(avgRating = avgRating, evalCount = evalCount),
)

@RestController
@EmailVerifiedRequired
@RequestMapping("/v2/courses")
class CourseController(
    private val courseSearchService: CourseSearchService,
) {
    @GetMapping("")
    fun searchCourses(
        @RequestParam(required = false, defaultValue = "") query: String,
        // OpenAPI 문서에는 파라미터를 그대로 노출하고, 값은 쉼표 분리를 피해 요청에서 원문으로 읽는다.
        @RequestParam(required = false) classification: List<String>?,
        @RequestParam(required = false) department: List<String>?,
        @RequestParam(required = false) academicYear: List<String>?,
        @RequestParam(required = false) credit: List<Int>?,
        @RequestParam(required = false) category: List<String>?,
        @RequestParam(required = false) categoryPre2025: List<String>?,
        @RequestParam(required = false) year: Int?,
        @RequestParam(required = false) semester: Semester?,
        @RequestParam(required = false) cursor: String?,
        @RequestParam(defaultValue = "20") limit: Int,
        request: HttpServletRequest,
        @CurrentClient clientInfo: ClientInfo,
    ): CursorPage<CourseResponse> {
        if ((year == null) != (semester == null)) throw SnuttException(ErrorType.INVALID_PARAMETER)
        val yearSemesters = if (year != null && semester != null) listOf(YearAndSemester(year, semester)) else emptyList()
        val page =
            courseSearchService.search(
                CourseSearchCriteria(
                    query = query,
                    language = clientInfo.language,
                    classification = request.rawValues("classification"),
                    department = request.rawValues("department"),
                    academicYear = request.rawValues("academicYear"),
                    credit = credit.orEmpty(),
                    category = request.rawValues("category"),
                    categoryPre2025 = request.rawValues("categoryPre2025").map(LectureCategoryPre2025::toKorean),
                    yearSemesters = yearSemesters,
                ),
                cursor,
                limit,
            )
        return page.map { hit -> hit.course.toResponse(hit.course.nameIn(clientInfo.language), hit.avgRating, hit.evalCount) }
    }

    private fun HttpServletRequest.rawValues(name: String): List<String> = getParameterValues(name)?.filter { it.isNotBlank() }.orEmpty()

    @GetMapping("/{courseId}")
    fun getCourse(
        @CurrentUserId userId: Long,
        @PathVariable courseId: Long,
        @CurrentClient clientInfo: ClientInfo,
    ): CourseDetailResponse {
        val result = courseSearchService.getCourseWithLectures(courseId, userId)
        val language = clientInfo.language
        val name = result.course.nameIn(language)
        return CourseDetailResponse(
            course = result.course.toResponse(name, result.evaluation.avgRating, result.evaluation.evalCount),
            lectures =
                result.lectures.map { display ->
                    val lecture = display.lecture
                    CourseLectureResponse(
                        id = lecture.id!!,
                        courseId = checkNotNull(lecture.courseId),
                        courseNumber = lecture.courseNumber,
                        lectureNumber = lecture.lectureNumber,
                        courseTitle = language.select(lecture.courseTitle, lecture.courseTitleEn),
                        credit = lecture.credit,
                        academicYear = language.select(lecture.academicYear, lecture.academicYearEn),
                        classification = language.select(lecture.classification, lecture.classificationEn),
                        category = language.select(lecture.category, lecture.categoryEn),
                        department = language.select(lecture.department, lecture.departmentEn),
                        year = lecture.year,
                        semester = lecture.semester,
                        myEvaluationExists = display.myEvaluationExists,
                    )
                },
        )
    }
}

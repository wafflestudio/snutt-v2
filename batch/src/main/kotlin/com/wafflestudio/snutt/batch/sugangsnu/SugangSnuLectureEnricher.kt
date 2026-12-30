package com.wafflestudio.snutt.batch.sugangsnu

import com.wafflestudio.snutt.core.common.enums.Semester
import org.springframework.core.io.ResourceLoader
import org.springframework.stereotype.Component

@Component
class SugangSnuLectureEnricher(
    private val sugangSnuLectureApi: SugangSnuLectureApi,
    resourceLoader: ResourceLoader,
) {
    private val categoryPre2025Map: Map<String, String> by lazy {
        resourceLoader
            .getResource("classpath:categoryPre2025.txt")
            .inputStream
            .bufferedReader()
            .useLines { lines ->
                lines
                    .filter { it.contains(":") }
                    .associate { line ->
                        val (courseNumber, category) = line.split(":", limit = 2)
                        courseNumber to category
                    }
            }
    }

    fun enrich(
        year: Int,
        semester: Semester,
        row: SugangLectureRow,
    ): SugangLectureRow {
        val info = sugangSnuLectureApi.getLectureInfo(year, semester, row.courseNumber, row.lectureNumber)
        val sub = info.subInfo
        val courseTitle =
            sub.courseName.nullIfBlank()?.let { name ->
                if (sub.courseSubName.isNullOrBlank()) name else "$name (${sub.courseSubName})"
            } ?: row.courseTitle
        val department =
            sub.departmentKorNm.nullIfBlank()?.let { dept ->
                sub.majorKorNm.nullIfBlank()?.let { "$dept($it)" } ?: dept
            } ?: row.department
        val academicYear =
            sub.academicCourse.nullIfBlank()?.takeIf { it != "학사" }
                ?: formatAcademicYearKo(sub.academicYear)
                ?: row.academicYear
        val courseTitleEn =
            sub.courseNameEng.nullIfBlank()?.let { name ->
                if (sub.courseSubNameEng.isNullOrBlank()) name else "$name (${sub.courseSubNameEng})"
            } ?: row.courseTitleEn
        val departmentEn =
            sub.departmentEngNm.nullIfBlank()?.let { dept ->
                sub.majorEngNm.nullIfBlank()?.let { "$dept($it)" } ?: dept
            } ?: row.departmentEn
        val academicYearEn =
            sub.academicCourseEng.nullIfBlank()?.takeIf { it != "Bachelor" }
                ?: formatAcademicYearEn(sub.academicYear)
                ?: row.academicYearEn
        val times = SugangSnuClassTimeUtils.convertTextToClassTimeObject(info.ltTime, info.ltRoom)
        return row.copy(
            courseTitle = courseTitle,
            instructor =
                sub.professorName
                    ?.substringBeforeLast(" (")
                    ?.trim()
                    .nullIfBlank() ?: row.instructor,
            category = sub.category.nullIfBlank() ?: row.category,
            department = department,
            academicYear = academicYear,
            quota = sub.quota ?: row.quota,
            remark = sub.remark.nullIfBlank() ?: row.remark,
            courseTitleEn = courseTitleEn,
            instructorEn = sub.professorNameEng?.substringBeforeLast(" (")?.takeIf { it.isNotBlank() } ?: row.instructorEn,
            categoryEn = sub.categoryEng.nullIfBlank() ?: row.categoryEn,
            departmentEn = departmentEn,
            academicYearEn = academicYearEn,
            classificationEn = sub.classificationEng.nullIfBlank() ?: row.classificationEn,
            remarkEn = sub.remarkEng.nullIfBlank() ?: row.remarkEn,
            classPlaceAndTimes =
                when {
                    !times.isNullOrEmpty() -> times
                    !row.classPlaceAndTimes.isNullOrEmpty() -> row.classPlaceAndTimes
                    times == null || row.classPlaceAndTimes == null -> null
                    else -> emptyList()
                },
            categoryPre2025 = categoryPre2025Map[row.courseNumber] ?: row.categoryPre2025,
        )
    }
}

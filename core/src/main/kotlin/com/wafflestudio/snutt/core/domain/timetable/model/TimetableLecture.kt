package com.wafflestudio.snutt.core.domain.timetable.model

import com.fasterxml.jackson.annotation.JsonValue
import com.wafflestudio.snutt.core.common.compat.V1Entity
import com.wafflestudio.snutt.core.domain.lecture.model.ClassPlaceAndTime
import com.wafflestudio.snutt.core.domain.lecture.model.Lecture
import com.wafflestudio.snutt.core.domain.theme.model.ColorSet
import jakarta.persistence.Entity
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes

enum class LectureOverrideField(
    @get:JsonValue val fieldName: String,
) {
    COURSE_TITLE("courseTitle"),
    INSTRUCTOR("instructor"),
    CREDIT("credit"),
    REMARK("remark"),
    CLASS_PLACE_AND_TIMES("classPlaceAndTimes"),
    ACADEMIC_YEAR("academicYear"),
    CATEGORY("category"),
    CLASSIFICATION("classification"),
    CATEGORY_PRE2025("categoryPre2025"),
}

data class LectureOverrides(
    val courseTitle: String? = null,
    val instructor: String? = null,
    val credit: Int? = null,
    val remark: String? = null,
    val classPlaceAndTimes: List<ClassPlaceAndTime>? = null,
    val academicYear: String? = null,
    val category: String? = null,
    val classification: String? = null,
    val categoryPre2025: String? = null,
) {
    fun without(fields: Set<LectureOverrideField>): LectureOverrides =
        copy(
            courseTitle = courseTitle.takeUnless { LectureOverrideField.COURSE_TITLE in fields },
            instructor = instructor.takeUnless { LectureOverrideField.INSTRUCTOR in fields },
            credit = credit.takeUnless { LectureOverrideField.CREDIT in fields },
            remark = remark.takeUnless { LectureOverrideField.REMARK in fields },
            classPlaceAndTimes = classPlaceAndTimes.takeUnless { LectureOverrideField.CLASS_PLACE_AND_TIMES in fields },
            academicYear = academicYear.takeUnless { LectureOverrideField.ACADEMIC_YEAR in fields },
            category = category.takeUnless { LectureOverrideField.CATEGORY in fields },
            classification = classification.takeUnless { LectureOverrideField.CLASSIFICATION in fields },
            categoryPre2025 = categoryPre2025.takeUnless { LectureOverrideField.CATEGORY_PRE2025 in fields },
        )

    fun withoutValuesOf(
        lecture: Lecture,
        classTimes: List<ClassPlaceAndTime>,
    ): LectureOverrides =
        copy(
            courseTitle = courseTitle.unlessValueOf(lecture.courseTitle, lecture.courseTitleEn),
            instructor = instructor.unlessValueOf(lecture.instructor, lecture.instructorEn),
            credit = credit.takeUnless { it == lecture.credit },
            remark = remark.unlessValueOf(lecture.remark, lecture.remarkEn),
            classPlaceAndTimes = classPlaceAndTimes.takeUnless { it == classTimes },
            academicYear = academicYear.unlessValueOf(lecture.academicYear, lecture.academicYearEn),
            category = category.unlessValueOf(lecture.category, lecture.categoryEn),
            classification = classification.unlessValueOf(lecture.classification, lecture.classificationEn),
            categoryPre2025 = categoryPre2025.unlessValueOf(lecture.categoryPre2025, null),
        )

    private fun String?.unlessValueOf(
        value: String?,
        valueEn: String?,
    ): String? = takeUnless { it == value.orEmpty() || it == valueEn }
}

@Entity
class TimetableLecture(
    var timetableId: Long,
    var lectureId: Long? = null,
    @JdbcTypeCode(SqlTypes.JSON)
    var overrides: LectureOverrides? = null,
    @JdbcTypeCode(SqlTypes.JSON)
    var customColor: ColorSet? = null,
    var paletteIndex: Int = 0,
    var legacyColorIndex: Int? = null,
) : V1Entity() {
    fun copyFor(targetTimetableId: Long) =
        TimetableLecture(
            timetableId = targetTimetableId,
            lectureId = lectureId,
            overrides = overrides,
            customColor = customColor,
            paletteIndex = paletteIndex,
            legacyColorIndex = legacyColorIndex,
        )

    fun clearOverrides() {
        overrides = null
    }

    fun updateOverrides(transform: (LectureOverrides) -> LectureOverrides) {
        overrides = transform(overrides ?: LectureOverrides()).takeUnless { it == LectureOverrides() }
    }
}

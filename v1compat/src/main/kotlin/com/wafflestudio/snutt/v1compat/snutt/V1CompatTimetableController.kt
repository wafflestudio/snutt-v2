package com.wafflestudio.snutt.v1compat.snutt

import com.fasterxml.jackson.annotation.JsonProperty
import com.wafflestudio.snutt.core.common.client.ClientInfo
import com.wafflestudio.snutt.core.common.client.CurrentClient
import com.wafflestudio.snutt.core.common.client.Language
import com.wafflestudio.snutt.core.common.enums.DayOfWeek
import com.wafflestudio.snutt.core.common.enums.LectureCategoryPre2025
import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.core.domain.lecture.model.ClassPlaceAndTime
import com.wafflestudio.snutt.core.domain.theme.model.ColorSet
import com.wafflestudio.snutt.core.domain.theme.model.ThemeKind
import com.wafflestudio.snutt.core.domain.theme.service.TimetableThemeService
import com.wafflestudio.snutt.core.domain.timetable.dto.TimetableDisplay
import com.wafflestudio.snutt.core.domain.timetable.model.Timetable
import com.wafflestudio.snutt.core.domain.timetable.service.CustomTimetableLectureAddRequest
import com.wafflestudio.snutt.core.domain.timetable.service.TimetableLectureAddRequest
import com.wafflestudio.snutt.core.domain.timetable.service.TimetableLectureModifyRequest
import com.wafflestudio.snutt.core.domain.timetable.service.TimetableLectureService
import com.wafflestudio.snutt.core.domain.timetable.service.TimetableService
import com.wafflestudio.snutt.core.domain.user.model.User
import com.wafflestudio.snutt.v1compat.auth.V1CurrentUser
import com.wafflestudio.snutt.v1compat.id.V1IdRepository
import com.wafflestudio.snutt.v1compat.id.V1IdTable
import com.wafflestudio.snutt.v1compat.snutt.dto.LegacyTimetableDto
import com.wafflestudio.snutt.v1compat.snutt.dto.legacyBuiltinCode
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.Instant

data class LegacyTimetableBriefDto(
    @param:JsonProperty("_id")
    val id: String,
    val year: Int,
    val semester: Semester,
    val title: String,
    val isPrimary: Boolean,
    @param:JsonProperty("updated_at")
    val updatedAt: Instant,
    @param:JsonProperty("total_credit")
    val totalCredit: Int,
)

data class LegacyTimetableAddRequest(
    val year: Int,
    val semester: Semester,
    val title: String,
)

data class LegacyTimetableModifyRequest(
    val title: String,
)

data class LegacyTimetableModifyThemeRequest(
    val theme: Int? = null,
    val themeId: String? = null,
)

@RestController
@RequestMapping("/v1/tables", "/tables")
class V1CompatTimetableController(
    private val v1Ids: V1IdRepository,
    private val timetableService: TimetableService,
    private val timetableLectureService: TimetableLectureService,
    private val timetableThemeService: TimetableThemeService,
) {
    @GetMapping("")
    fun getTimetableBriefs(
        @V1CurrentUser user: User,
    ): List<LegacyTimetableBriefDto> {
        val userId = user.id!!
        return timetableService.toBriefs(timetableService.getTimetables(userId).inCreatedOrder()).map { brief ->
            LegacyTimetableBriefDto(
                id = brief.idV1,
                year = brief.year,
                semester = brief.semester,
                title = brief.title,
                isPrimary = brief.isPrimary,
                updatedAt = brief.updatedAt,
                totalCredit = brief.totalCredit,
            )
        }
    }

    @GetMapping("/recent")
    fun getMostRecentlyUpdatedTimetable(
        @V1CurrentUser user: User,
        @CurrentClient clientInfo: ClientInfo,
    ): LegacyTimetableDto {
        val timetable = timetableService.getMostRecentlyUpdatedTimetable(user.id!!)
        return toLegacy(user, timetable, clientInfo.language)
    }

    @GetMapping("/{year}/{semester}")
    fun getTimetablesBySemester(
        @V1CurrentUser user: User,
        @PathVariable year: Int,
        @PathVariable semester: Semester,
        @CurrentClient clientInfo: ClientInfo,
    ): List<LegacyTimetableDto> =
        timetableService
            .getTimetablesBySemester(user.id!!, year, semester)
            .inCreatedOrder()
            .map { toLegacy(user, it, clientInfo.language) }

    @PostMapping("")
    fun addTimetable(
        @V1CurrentUser user: User,
        @RequestParam(required = false) source: String?,
        @RequestBody body: LegacyTimetableAddRequest,
    ): List<LegacyTimetableBriefDto> {
        val userId = user.id!!
        if (source == null) {
            timetableService.addTimetable(userId, body.year, body.semester, body.title)
        } else {
            timetableService.copyTimetable(userId, v1Ids.id(V1IdTable.TIMETABLE, source))
        }
        return getTimetableBriefs(user)
    }

    @GetMapping("/{timetableId}")
    fun getTimetable(
        @V1CurrentUser user: User,
        @PathVariable timetableId: String,
        @CurrentClient clientInfo: ClientInfo,
    ): LegacyTimetableDto {
        val id = v1Ids.id(V1IdTable.TIMETABLE, timetableId)
        return toLegacy(user, timetableService.getTimetable(user.id!!, id), clientInfo.language)
    }

    @PutMapping("/{timetableId}")
    fun modifyTimetable(
        @V1CurrentUser user: User,
        @PathVariable timetableId: String,
        @RequestBody body: LegacyTimetableModifyRequest,
    ): List<LegacyTimetableBriefDto> {
        timetableService.modifyTimetableTitle(user.id!!, v1Ids.id(V1IdTable.TIMETABLE, timetableId), body.title)
        return getTimetableBriefs(user)
    }

    @DeleteMapping("/{timetableId}")
    fun deleteTimetable(
        @V1CurrentUser user: User,
        @PathVariable timetableId: String,
    ): List<LegacyTimetableBriefDto> {
        timetableService.deleteTimetable(user.id!!, v1Ids.id(V1IdTable.TIMETABLE, timetableId))
        return getTimetableBriefs(user)
    }

    @PostMapping("/{timetableId}/copy")
    fun copyTimetable(
        @V1CurrentUser user: User,
        @PathVariable timetableId: String,
    ): List<LegacyTimetableBriefDto> {
        timetableService.copyTimetable(user.id!!, v1Ids.id(V1IdTable.TIMETABLE, timetableId))
        return getTimetableBriefs(user)
    }

    @PutMapping("/{timetableId}/theme")
    fun modifyTimetableTheme(
        @V1CurrentUser user: User,
        @PathVariable timetableId: String,
        @RequestBody body: LegacyTimetableModifyThemeRequest,
        @CurrentClient clientInfo: ClientInfo,
    ): LegacyTimetableDto {
        if ((body.themeId == null) == (body.theme == null)) throw SnuttException(ErrorType.INVALID_PARAMETER)
        val themeId =
            body.themeId?.let { v1Ids.id(V1IdTable.THEME, it) } ?: timetableThemeService.builtinThemeId(legacyBuiltinCode(body.theme!!))
        val display = timetableService.modifyTimetableTheme(user.id!!, v1Ids.id(V1IdTable.TIMETABLE, timetableId), themeId)
        return toLegacy(user, display, clientInfo.language)
    }

    @PostMapping("/{timetableId}/primary")
    fun setPrimary(
        @V1CurrentUser user: User,
        @PathVariable timetableId: String,
    ) {
        timetableService.setPrimary(user.id!!, v1Ids.id(V1IdTable.TIMETABLE, timetableId))
    }

    @DeleteMapping("/{timetableId}/primary")
    fun unsetPrimary(
        @V1CurrentUser user: User,
        @PathVariable timetableId: String,
    ) {
        timetableService.unsetPrimary(user.id!!, v1Ids.id(V1IdTable.TIMETABLE, timetableId))
    }

    @PostMapping("/{timetableId}/lecture")
    fun addCustomLecture(
        @V1CurrentUser user: User,
        @PathVariable timetableId: String,
        @RequestParam(required = false) isForced: Boolean?,
        @RequestBody body: LegacyCustomLectureRequest,
        @CurrentClient clientInfo: ClientInfo,
    ): LegacyTimetableDto {
        val timetable = timetableService.getTimetable(user.id!!, v1Ids.id(V1IdTable.TIMETABLE, timetableId))
        val theme = timetableThemeService.getTheme(user.id!!, timetable.themeId)
        val legacyColorIndex =
            body.colorIndex?.takeIf { it > 0 && theme.kind != ThemeKind.BUILTIN }
        val (paletteIndex, customColor) =
            if (legacyColorIndex != null) {
                if (legacyColorIndex - 1 !in theme.colors.indices) throw SnuttException(ErrorType.INVALID_REQUEST_BODY)
                null to (body.color?.toColorSet() ?: theme.colors[legacyColorIndex - 1])
            } else {
                colorSelection(user.id!!, timetable, body.color, body.colorIndex)
            }
        val display =
            timetableLectureService.addCustomLecture(
                user.id!!,
                timetable.id!!,
                CustomTimetableLectureAddRequest(
                    courseTitle = body.courseTitle,
                    instructor = body.instructor,
                    credit = body.credit,
                    classPlaceAndTimes = body.classPlaceAndTimes?.map { it.toClassPlaceAndTime() }.orEmpty(),
                    remark = body.remark,
                    customColor = customColor,
                    paletteIndex = paletteIndex,
                    legacyColorIndex = legacyColorIndex,
                    isForced = isForced ?: body.isForced ?: false,
                ),
            )
        return toLegacy(user, display, clientInfo.language)
    }

    @PostMapping("/{timetableId}/lecture/{lectureId}")
    fun addLecture(
        @V1CurrentUser user: User,
        @PathVariable timetableId: String,
        @PathVariable lectureId: String,
        @RequestParam(required = false) isForced: Boolean?,
        @RequestBody(required = false) body: LegacyForcedRequest?,
        @CurrentClient clientInfo: ClientInfo,
    ): LegacyTimetableDto {
        val display =
            timetableLectureService.addLecture(
                user.id!!,
                v1Ids.id(V1IdTable.TIMETABLE, timetableId),
                TimetableLectureAddRequest(
                    lectureId = v1Ids.id(V1IdTable.LECTURE, lectureId),
                    isForced =
                        isForced ?: body?.isForced ?: false,
                ),
            )
        return toLegacy(user, display, clientInfo.language)
    }

    @PutMapping("/{timetableId}/lecture/{timetableLectureId}/reset")
    fun resetTimetableLecture(
        @V1CurrentUser user: User,
        @PathVariable timetableId: String,
        @PathVariable timetableLectureId: String,
        @RequestParam(required = false) isForced: Boolean?,
        @RequestBody(required = false) body: LegacyForcedRequest?,
        @CurrentClient clientInfo: ClientInfo,
    ): LegacyTimetableDto {
        val display =
            timetableLectureService.resetLecture(
                user.id!!,
                v1Ids.id(V1IdTable.TIMETABLE, timetableId),
                v1Ids.timetableLectureId(timetableId, timetableLectureId),
                isForced ?: body?.isForced ?: false,
            )
        return toLegacy(user, display, clientInfo.language)
    }

    @PutMapping("/{timetableId}/lecture/{timetableLectureId}")
    fun modifyTimetableLecture(
        @V1CurrentUser user: User,
        @PathVariable timetableId: String,
        @PathVariable timetableLectureId: String,
        @RequestParam(required = false) isForced: Boolean?,
        @RequestBody body: LegacyModifyLectureRequest,
        @CurrentClient clientInfo: ClientInfo,
    ): LegacyTimetableDto {
        val timetable = timetableService.getTimetable(user.id!!, v1Ids.id(V1IdTable.TIMETABLE, timetableId))
        val entryId = v1Ids.timetableLectureId(timetableId, timetableLectureId)
        // v1 은 사용자 테마에서 colorIndex 를 받으면 색은 두고 번호만 저장한다.
        val legacyColorIndex =
            body.colorIndex?.takeIf {
                it > 0 && timetableThemeService.getTheme(user.id!!, timetable.themeId).kind != ThemeKind.BUILTIN
            }
        val (paletteIndex, customColor) =
            if (legacyColorIndex != null) {
                null to (body.color?.toColorSet() ?: currentColor(user.id!!, timetable.id!!, entryId))
            } else {
                colorSelection(user.id!!, timetable, body.color, body.colorIndex)
            }
        val display =
            timetableLectureService.modifyLecture(
                user.id!!,
                v1Ids.id(V1IdTable.TIMETABLE, timetableId),
                entryId,
                TimetableLectureModifyRequest(
                    courseTitle = body.courseTitle,
                    instructor = body.instructor,
                    credit = body.credit,
                    classPlaceAndTimes = body.classPlaceAndTimes?.map { it.toClassPlaceAndTime() },
                    remark = body.remark,
                    customColor = customColor,
                    paletteIndex = paletteIndex,
                    legacyColorIndex = legacyColorIndex,
                    academicYear = body.academicYear,
                    category = body.category,
                    classification = body.classification,
                    categoryPre2025 = body.categoryPre2025?.let { LectureCategoryPre2025.toKorean(it) },
                    isForced = isForced ?: body.isForced ?: false,
                ),
            )
        return toLegacy(user, display, clientInfo.language)
    }

    private fun currentColor(
        userId: Long,
        timetableId: Long,
        timetableLectureId: Long,
    ): ColorSet =
        timetableService
            .getTimetableDisplay(userId, timetableId)
            .lectures
            .firstOrNull { it.id == timetableLectureId }
            ?.color
            ?: throw SnuttException(ErrorType.TIMETABLE_LECTURE_NOT_FOUND)

    private fun colorSelection(
        userId: Long,
        timetable: Timetable,
        color: LegacyColorRequest?,
        colorIndex: Int?,
    ): Pair<Int?, ColorSet?> {
        if (colorIndex != null && colorIndex < 0) throw SnuttException(ErrorType.INVALID_REQUEST_BODY)
        if (colorIndex != null && colorIndex > 0) return colorIndex - 1 to null
        val value = color?.toColorSet() ?: return null to null
        val theme = timetableThemeService.getTheme(userId, timetable.themeId)
        if (theme.kind == ThemeKind.BUILTIN) return null to value
        val palette = theme.colors
        val index =
            palette.indices
                .filter {
                    palette[it].backgroundColor.equals(value.backgroundColor, true) &&
                        palette[it].foregroundColor.equals(value.foregroundColor, true)
                }.singleOrNull()
        return if (index == null) null to value else index to null
    }

    @DeleteMapping("/{timetableId}/lecture/{timetableLectureId}")
    fun deleteTimetableLecture(
        @V1CurrentUser user: User,
        @PathVariable timetableId: String,
        @PathVariable timetableLectureId: String,
        @CurrentClient clientInfo: ClientInfo,
    ): LegacyTimetableDto {
        val display =
            timetableLectureService.deleteLecture(
                user.id!!,
                v1Ids.id(V1IdTable.TIMETABLE, timetableId),
                v1Ids.timetableLectureId(timetableId, timetableLectureId),
            )
        return toLegacy(user, display, clientInfo.language)
    }

    // v1은 시간표를 생성 순으로 응답했다. 이관된 시간표의 createdAt은 v1 생성 시각이다.
    private fun List<Timetable>.inCreatedOrder() = sortedWith(compareBy({ it.createdAt }, { it.id }))

    private fun toLegacy(
        user: User,
        timetable: Timetable,
        language: Language,
    ): LegacyTimetableDto = toLegacy(user, timetableService.displayOf(timetable), language)

    private fun toLegacy(
        user: User,
        display: TimetableDisplay,
        language: Language,
    ): LegacyTimetableDto = LegacyTimetableDto(user.idV1, display, language)
}

data class LegacyForcedRequest(
    @param:JsonProperty("is_forced")
    val isForced: Boolean? = null,
)

data class LegacyColorRequest(
    val bg: String? = null,
    val fg: String? = null,
)

fun LegacyColorRequest.toColorSet(): ColorSet? {
    if (bg == null && fg == null) return null
    return ColorSet(
        backgroundColor = bg ?: throw SnuttException(ErrorType.INVALID_REQUEST_BODY),
        foregroundColor = fg ?: throw SnuttException(ErrorType.INVALID_REQUEST_BODY),
    )
}

fun LegacyColorRequest.requireColorSet(): ColorSet = toColorSet() ?: throw SnuttException(ErrorType.INVALID_REQUEST_BODY)

data class LegacyClassTimeRequest(
    val day: DayOfWeek,
    val place: String? = null,
    val startMinute: Int,
    val endMinute: Int,
)

fun LegacyClassTimeRequest.toClassPlaceAndTime() =
    ClassPlaceAndTime(
        day = day,
        place = place.orEmpty(),
        startMinute = startMinute,
        endMinute = endMinute,
    )

data class LegacyCustomLectureRequest(
    @param:JsonProperty("course_title")
    val courseTitle: String,
    val instructor: String? = null,
    val credit: Int? = null,
    @param:JsonProperty("class_time_json")
    val classPlaceAndTimes: List<LegacyClassTimeRequest>? = null,
    val remark: String? = null,
    val color: LegacyColorRequest? = null,
    val colorIndex: Int? = null,
    @param:JsonProperty("is_forced")
    val isForced: Boolean? = null,
)

data class LegacyModifyLectureRequest(
    @param:JsonProperty("course_title")
    val courseTitle: String? = null,
    @param:JsonProperty("academic_year")
    val academicYear: String? = null,
    val category: String? = null,
    val classification: String? = null,
    val categoryPre2025: String? = null,
    val instructor: String? = null,
    val credit: Int? = null,
    @param:JsonProperty("class_time_json")
    val classPlaceAndTimes: List<LegacyClassTimeRequest>? = null,
    val remark: String? = null,
    val color: LegacyColorRequest? = null,
    val colorIndex: Int? = null,
    @param:JsonProperty("is_forced")
    val isForced: Boolean? = null,
)

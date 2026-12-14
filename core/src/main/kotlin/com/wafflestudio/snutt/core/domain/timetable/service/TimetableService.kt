package com.wafflestudio.snutt.core.domain.timetable.service

import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.core.common.model.YearAndSemester
import com.wafflestudio.snutt.core.common.util.CopyTitle
import com.wafflestudio.snutt.core.domain.coursebook.service.CoursebookService
import com.wafflestudio.snutt.core.domain.lecture.repository.LectureRepository
import com.wafflestudio.snutt.core.domain.lecture.service.LectureService
import com.wafflestudio.snutt.core.domain.theme.service.TimetableThemeService
import com.wafflestudio.snutt.core.domain.timetable.dto.TimetableBriefDto
import com.wafflestudio.snutt.core.domain.timetable.dto.TimetableDisplay
import com.wafflestudio.snutt.core.domain.timetable.dto.TimetableLectureDisplay
import com.wafflestudio.snutt.core.domain.timetable.model.Timetable
import com.wafflestudio.snutt.core.domain.timetable.repository.TimetableLectureRepository
import com.wafflestudio.snutt.core.domain.timetable.repository.TimetableRepository
import com.wafflestudio.snutt.core.domain.user.event.UserRegisteredEvent
import com.wafflestudio.snutt.core.domain.user.repository.UserRepository
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class TimetableService(
    private val timetableRepository: TimetableRepository,
    private val timetableLectureRepository: TimetableLectureRepository,
    private val lectureRepository: LectureRepository,
    private val lectureService: LectureService,
    private val coursebookService: CoursebookService,
    private val timetableThemeService: TimetableThemeService,
    private val userRepository: UserRepository,
) {
    companion object {
        private const val TITLE_MAX_LENGTH = 100
    }

    fun getTimetables(userId: Long): List<Timetable> = timetableRepository.findByUserId(userId)

    fun getMostRecentlyUpdatedTimetable(userId: Long): Timetable =
        timetableRepository.findFirstByUserIdOrderByUpdatedAtDesc(userId) ?: throw SnuttException(ErrorType.TIMETABLE_NOT_FOUND)

    fun getTimetablesBySemester(
        userId: Long,
        year: Int,
        semester: Semester,
    ): List<Timetable> = timetableRepository.findByUserIdAndYearAndSemester(userId, year, semester)

    fun getTimetable(
        userId: Long,
        timetableId: Long,
    ): Timetable = timetableRepository.findByIdAndUserId(timetableId, userId) ?: throw SnuttException(ErrorType.TIMETABLE_NOT_FOUND)

    fun getTimetableDisplay(
        userId: Long,
        timetableId: Long,
    ): TimetableDisplay = displayOf(getTimetable(userId, timetableId))

    fun displayOf(timetable: Timetable): TimetableDisplay = displaysOf(listOf(timetable)).getValue(timetable.id!!)

    fun toBriefs(timetables: List<Timetable>): List<TimetableBriefDto> {
        val displays = displaysOf(timetables)
        return timetables.map { timetable ->
            TimetableBriefDto(timetable, displays.getValue(timetable.id!!).lectures.sumOf { it.credit ?: 0 })
        }
    }

    fun displaysOf(timetables: List<Timetable>): Map<Long, TimetableDisplay> {
        val themes = timetableThemeService.getThemesByIds(timetables.map { it.themeId })
        val entries = timetableLectureRepository.findByTimetableIdIn(timetables.mapNotNull { it.id })
        val lectureMap =
            lectureRepository.findAllById(entries.mapNotNull { it.lectureId }).associateBy { it.id!! }
        val classTimesMap =
            lectureService.classTimesByLectureId(entries.mapNotNull { it.lectureId })
        val entriesByTimetableId = entries.groupBy { it.timetableId }
        return timetables.associate { timetable ->
            val theme = themes.getValue(timetable.themeId)
            timetable.id!! to
                TimetableDisplay(
                    timetable = timetable,
                    theme = theme,
                    lectures =
                        entriesByTimetableId[timetable.id].orEmpty().map {
                            TimetableLectureDisplay(
                                it,
                                lectureMap[it.lectureId],
                                classTimesMap[it.lectureId].orEmpty(),
                                theme,
                            )
                        },
                )
        }
    }

    @Transactional
    fun addTimetable(
        userId: Long,
        year: Int,
        semester: Semester,
        title: String,
    ): Timetable {
        userRepository.findForUpdateById(userId) ?: throw SnuttException(ErrorType.USER_NOT_FOUND)
        validateTitleAndSemester(year, semester, title)
        val existing = timetableRepository.findByUserIdAndYearAndSemester(userId, year, semester)
        if (existing.any { it.title == title }) throw SnuttException(ErrorType.DUPLICATE_TIMETABLE_TITLE)
        return timetableRepository.save(
            Timetable(
                userId = userId,
                year = year,
                semester = semester,
                title = title,
                themeId = timetableThemeService.getDefaultThemeId(userId),
                isPrimary = existing.isEmpty(),
            ),
        )
    }

    @Transactional
    fun modifyTimetableTitle(
        userId: Long,
        timetableId: Long,
        title: String,
    ): Timetable {
        userRepository.findForUpdateById(userId) ?: throw SnuttException(ErrorType.USER_NOT_FOUND)
        val timetable = getTimetable(userId, timetableId)
        validateTimetableTitle(userId, timetable.year, timetable.semester, title, timetable.id)
        timetable.title = title
        return timetable
    }

    @Transactional
    fun deleteTimetable(
        userId: Long,
        timetableId: Long,
    ) {
        userRepository.findForUpdateById(userId) ?: throw SnuttException(ErrorType.USER_NOT_FOUND)
        if (timetableRepository.countByUserId(userId) <= 1L) throw SnuttException(ErrorType.CANNOT_DELETE_LAST_TIMETABLE)
        timetableRepository.delete(getTimetable(userId, timetableId))
    }

    @Transactional
    fun copyTimetable(
        userId: Long,
        timetableId: Long,
        title: String? = null,
    ): Timetable {
        userRepository.findForUpdateById(userId) ?: throw SnuttException(ErrorType.USER_NOT_FOUND)
        // 원본 시간표를 잠근 뒤 담긴 강의를 읽는다. 수강편람 동기화가 원본에서 빼는 중인 강의(폐강·겹침)를 복사본에 되살리지 않는다.
        val timetable =
            timetableRepository.findForUpdateByIdAndUserId(timetableId, userId) ?: throw SnuttException(ErrorType.TIMETABLE_NOT_FOUND)
        val siblingTitles = timetableRepository.findByUserIdAndYearAndSemester(userId, timetable.year, timetable.semester).map { it.title }
        val copiedTitle = CopyTitle.next(title ?: timetable.title, siblingTitles)
        if (copiedTitle.length > TITLE_MAX_LENGTH) throw SnuttException(ErrorType.INVALID_TIMETABLE_TITLE)
        val copied =
            timetableRepository.save(
                Timetable(
                    userId = userId,
                    year = timetable.year,
                    semester = timetable.semester,
                    title = copiedTitle,
                    themeId = timetable.themeId,
                    isPrimary = false,
                ),
            )

        val sources = timetableLectureRepository.findByTimetableId(timetable.id!!)
        // 담을 강의를 먼저 id 순으로 공유 락으로 잠근다. 행을 넣을 때마다 외래 키 검사가 담긴 순서대로 강의 락을 잡으면, 강의를 id 순으로
        // X락으로 잠그는 수강편람 동기화(강의 반영·폐강 삭제)와 사이클이 생긴다.
        val lectureIds = sources.mapNotNull { it.lectureId }.distinct()
        if (lectureIds.isNotEmpty()) lectureRepository.lockAllForShareByIdIn(lectureIds)
        sources.forEach { source -> timetableLectureRepository.save(source.copyFor(copied.id!!)) }
        return copied
    }

    @Transactional
    fun modifyTimetableTheme(
        userId: Long,
        timetableId: Long,
        themeId: Long,
    ): TimetableDisplay {
        // 사용자 행 → 시간표 순. 테마 팔레트 변경(TimetableThemeService.modifyTheme)과 같은 순서로 잠근다.
        userRepository.findForUpdateById(userId) ?: throw SnuttException(ErrorType.USER_NOT_FOUND)
        val timetable =
            timetableRepository.findForUpdateByIdAndUserId(timetableId, userId)
                ?: throw SnuttException(ErrorType.TIMETABLE_NOT_FOUND)
        val theme = timetableThemeService.getTheme(userId, themeId)
        timetable.themeId = theme.id

        val lectures = timetableLectureRepository.findForUpdateByTimetableIdIn(listOf(timetable.id!!))
        lectures.forEachIndexed { index, timetableLecture ->
            timetableLecture.paletteIndex = index % theme.colors.size
            timetableLecture.customColor = null
            timetableLecture.legacyColorIndex = null
        }
        return displayOf(timetable)
    }

    /**
     * 대표 여부는 TimetableRepository.updateIsPrimary(벌크 update, clearAutomatically)로 바꾼다. 같은 트랜잭션에서 이 호출 전에 읽은
     * 엔티티는 준영속이 되므로, 이 메서드를 다른 트랜잭션 안에서 부르고 그 뒤에 엔티티를 고치면 변경이 저장되지 않는다.
     */
    @Transactional
    fun setPrimary(
        userId: Long,
        timetableId: Long,
    ) {
        userRepository.findForUpdateById(userId) ?: throw SnuttException(ErrorType.USER_NOT_FOUND)
        val newPrimary = getTimetable(userId, timetableId)
        if (newPrimary.isPrimary) return
        // updated_at을 건드리지 않도록 대표 여부 컬럼만 고친다(TimetableRepository.updateIsPrimary).
        timetableRepository
            .findByUserIdAndYearAndSemesterAndIsPrimaryTrue(userId, newPrimary.year, newPrimary.semester)
            ?.let { timetableRepository.updateIsPrimary(it.id!!, false) }
        timetableRepository.updateIsPrimary(newPrimary.id!!, true)
    }

    @Transactional
    fun unsetPrimary(
        userId: Long,
        timetableId: Long,
    ) {
        val timetable = getTimetable(userId, timetableId)
        if (!timetable.isPrimary) return
        timetableRepository.updateIsPrimary(timetable.id!!, false)
    }

    fun getUserPrimaryTable(
        userId: Long,
        year: Int,
        semester: Semester,
    ): Timetable =
        timetableRepository.findByUserIdAndYearAndSemesterAndIsPrimaryTrue(userId, year, semester)
            ?: throw SnuttException(ErrorType.PRIMARY_TIMETABLE_NOT_FOUND)

    fun getCoursebooksWithPrimaryTable(userId: Long): List<YearAndSemester> =
        timetableRepository
            .findByUserIdAndIsPrimaryTrue(userId)
            .map { YearAndSemester(it.year, it.semester) }
            .distinct()
            .sortedWith(compareByDescending<YearAndSemester> { it.year }.thenByDescending { it.semester.value })

    @EventListener
    @Transactional
    fun createDefaultTimetable(event: UserRegisteredEvent) {
        val coursebook = coursebookService.findLatestCoursebook() ?: return
        timetableRepository.save(
            Timetable(
                userId = event.userId,
                year = coursebook.year,
                semester = coursebook.semester,
                title = "나의 시간표",
                themeId = timetableThemeService.getDefaultThemeId(event.userId),
                isPrimary = true,
            ),
        )
    }

    private fun validateTitleAndSemester(
        year: Int,
        semester: Semester,
        title: String,
    ) {
        if (title.isEmpty() || title.length > TITLE_MAX_LENGTH) throw SnuttException(ErrorType.INVALID_TIMETABLE_TITLE)
        if (!coursebookService.existsCoursebook(year, semester)) throw SnuttException(ErrorType.INVALID_TIMETABLE_SEMESTER)
    }

    private fun validateTimetableTitle(
        userId: Long,
        year: Int,
        semester: Semester,
        title: String,
        excludeTimetableId: Long? = null,
    ) {
        validateTitleAndSemester(year, semester, title)
        val duplicate = timetableRepository.findByUserIdAndYearAndSemesterAndTitle(userId, year, semester, title)
        if (duplicate != null && duplicate.id != excludeTimetableId) {
            throw SnuttException(ErrorType.DUPLICATE_TIMETABLE_TITLE)
        }
    }
}

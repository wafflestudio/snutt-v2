package com.wafflestudio.snutt.core.common.util

import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.common.model.YearAndSemester
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalDate

class SemesterCalendarTest {
    @Test
    fun `latestStarted는 개강한 가장 최신 학기를 반환한다`() {
        assertEquals(YearAndSemester(2024, Semester.WINTER), SemesterCalendar.latestStarted(LocalDate.of(2025, 3, 1)))
        assertEquals(YearAndSemester(2025, Semester.SPRING), SemesterCalendar.latestStarted(LocalDate.of(2025, 3, 2)))
        assertEquals(YearAndSemester(2025, Semester.SPRING), SemesterCalendar.latestStarted(LocalDate.of(2025, 6, 23)))
        assertEquals(YearAndSemester(2025, Semester.SUMMER), SemesterCalendar.latestStarted(LocalDate.of(2025, 6, 24)))
        assertEquals(YearAndSemester(2026, Semester.AUTUMN), SemesterCalendar.latestStarted(LocalDate.of(2026, 12, 19)))
        assertEquals(YearAndSemester(2026, Semester.WINTER), SemesterCalendar.latestStarted(LocalDate.of(2026, 12, 20)))
    }
}

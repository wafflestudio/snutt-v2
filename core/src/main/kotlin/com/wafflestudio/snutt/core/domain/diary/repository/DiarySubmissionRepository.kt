package com.wafflestudio.snutt.core.domain.diary.repository

import com.wafflestudio.snutt.core.domain.diary.model.DiarySubmission
import org.springframework.data.jpa.repository.JpaRepository
import java.time.Instant
import java.time.LocalDate

interface DiarySubmissionRepository : JpaRepository<DiarySubmission, Long> {
    fun findByUserIdOrderByCreatedAtDesc(userId: Long): List<DiarySubmission>

    fun findByUserIdAndCreatedAtAfter(
        userId: Long,
        createdAt: Instant,
    ): List<DiarySubmission>

    fun existsByUserIdAndLectureIdAndClassDate(
        userId: Long,
        lectureId: Long,
        classDate: LocalDate,
    ): Boolean

    fun findByUserIdAndClassDateIn(
        userId: Long,
        classDates: Collection<LocalDate>,
    ): List<DiarySubmission>

    fun findByClassDateIsNull(): List<DiarySubmission>
}

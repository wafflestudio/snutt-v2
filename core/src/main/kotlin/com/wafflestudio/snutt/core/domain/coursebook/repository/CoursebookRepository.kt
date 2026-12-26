package com.wafflestudio.snutt.core.domain.coursebook.repository

import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.domain.coursebook.model.Coursebook
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

interface CoursebookRepository : JpaRepository<Coursebook, Long> {
    @Modifying
    @Transactional
    @Query("UPDATE Coursebook c SET c.updatedAt = :updatedAt WHERE c.year = :year AND c.semester = :semester")
    fun touchUpdatedAt(
        year: Int,
        semester: Semester,
        updatedAt: Instant,
    )

    fun findFirstByOrderByYearDescSemesterDesc(): Coursebook?

    @Query(
        """
        SELECT c FROM Coursebook c
        WHERE c.year < :year OR (c.year = :year AND c.semester <= :semester)
        ORDER BY c.year DESC, c.semester DESC
        LIMIT 2
        """,
    )
    fun findLatestTwoUpTo(
        year: Int,
        semester: Semester,
    ): List<Coursebook>

    fun findAllByOrderByYearDescSemesterDesc(): List<Coursebook>

    fun existsByYearAndSemester(
        year: Int,
        semester: Semester,
    ): Boolean
}

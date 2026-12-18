package com.wafflestudio.snutt.core.domain.diary.model

import com.wafflestudio.snutt.core.common.compat.V1Entity
import com.wafflestudio.snutt.core.common.enums.Semester
import jakarta.persistence.Entity
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.time.LocalDate

data class QuestionAnswer(
    val questionId: Long,
    val answerIndex: Int,
)

@Entity
class DiarySubmission(
    var userId: Long,
    var year: Int,
    @JdbcTypeCode(SqlTypes.TINYINT)
    var semester: Semester,
    var lectureId: Long? = null,
    var courseTitle: String,
    @JdbcTypeCode(SqlTypes.LONGVARCHAR)
    var comment: String,
    // 일기를 쓴 수업이 열린 날(KST). 수업 날짜 도입 전 기록은 null.
    var classDate: LocalDate? = null,
) : V1Entity()

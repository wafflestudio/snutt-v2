package com.wafflestudio.snutt.core.domain.evaluation.dto

import com.wafflestudio.snutt.core.common.enums.Semester

data class EvaluationCursor(
    val sort: EvaluationSort,
    val year: Int,
    val semester: Semester,
    val evaluationId: Long,
    val likeCount: Long? = null,
    val mine: Boolean = false,
)

data class EvaluationIdCursor(
    val evaluationId: Long,
)

data class CourseAggregate(
    val evalCount: Long,
    val avgGradeSatisfaction: Double?,
    val avgTeachingSkill: Double?,
    val avgGains: Double?,
    val avgLifeBalance: Double?,
    val avgRating: Double?,
)

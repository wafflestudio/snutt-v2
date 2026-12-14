package com.wafflestudio.snutt.v1compat.snutt.dto

data class LegacyOkResponse(
    val message: String = "ok",
)

data class LegacyPageResponse<T>(
    val content: List<T>,
    val totalCount: Int,
)

/**
 * v1 수강편람 강의는 학년·분류·구분·학과·강사·비고가 비어 있어도 ""로 내려갔다.
 * v2는 빈 값을 null로 저장하므로, 수강편람 강의에 한해 ""로 되돌린다.
 */
internal fun String?.catalogText(isCatalogLecture: Boolean = true): String? = if (isCatalogLecture) orEmpty() else this

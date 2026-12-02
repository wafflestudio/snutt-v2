package com.wafflestudio.snutt.core.common.compat

// 구앱은 딥링크의 id를 v1 응답의 ObjectId와 로컬 비교하므로, 클라이언트로 내보내는 링크의 v2 숫자 id를 ObjectId로 바꾼다.
// 저장된 링크와 v2 API 응답은 숫자 그대로 두고, v1compat과 함께 제거한다.
object V1Deeplinks {
    private val ID_PATH = Regex("^snutt(-dev)?://(timetable-lecture|bookmarks|diary)(\\?|$)")
    private val TIMETABLE_ID = Regex("(?<=[?&])timetableId=(\\d{1,18})(?=&|$)")
    private val LECTURE_ID = Regex("(?<=[?&])lectureId=(\\d{1,18})(?=&|$)")

    data class Ids(
        val timetableIds: Set<Long>,
        val lectureIds: Set<Long>,
    )

    fun idsOf(deeplinks: Collection<String?>): Ids {
        val targets = deeplinks.filterNotNull().filter(ID_PATH::containsMatchIn)
        return Ids(
            timetableIds = targets.flatMapTo(hashSetOf()) { numericIds(TIMETABLE_ID, it) },
            lectureIds = targets.flatMapTo(hashSetOf()) { numericIds(LECTURE_ID, it) },
        )
    }

    // 대상을 찾지 못한 링크는 이관(NotificationStep.unresolvedDeeplink)과 같이 null로 내린다.
    fun toV1(
        deeplink: String?,
        timetableIdV1s: Map<Long, String>,
        lectureIdV1s: Map<Long, String>,
    ): String? {
        if (deeplink == null || !ID_PATH.containsMatchIn(deeplink)) return deeplink
        val ids = numericIds(TIMETABLE_ID, deeplink).map(timetableIdV1s::get) + numericIds(LECTURE_ID, deeplink).map(lectureIdV1s::get)
        if (ids.any { it == null }) return null
        return deeplink
            .replace(TIMETABLE_ID) { "timetableId=${timetableIdV1s.getValue(it.groupValues[1].toLong())}" }
            .replace(LECTURE_ID) { "lectureId=${lectureIdV1s.getValue(it.groupValues[1].toLong())}" }
    }

    private fun numericIds(
        pattern: Regex,
        deeplink: String,
    ): List<Long> = pattern.findAll(deeplink).map { it.groupValues[1].toLong() }.toList()
}

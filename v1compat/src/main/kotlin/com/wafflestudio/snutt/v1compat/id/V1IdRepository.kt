package com.wafflestudio.snutt.v1compat.id

import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import org.bson.types.ObjectId
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository

enum class V1IdTable(
    val table: String,
    val notFound: ErrorType,
) {
    USER("user", ErrorType.USER_NOT_FOUND),
    LECTURE("lecture", ErrorType.LECTURE_NOT_FOUND),
    TIMETABLE("timetable", ErrorType.TIMETABLE_NOT_FOUND),

    // v1 시간표 복사본은 강의 _id를 공유하므로 ObjectId 조회에는 timetableLectureId()로 시간표를 함께 지정한다.
    TIMETABLE_LECTURE("timetable_lecture", ErrorType.TIMETABLE_LECTURE_NOT_FOUND),
    THEME("timetable_theme", ErrorType.THEME_NOT_FOUND),
    PUBLICATION("published_theme", ErrorType.NOT_PUBLISHED_THEME),
    FRIEND("friend", ErrorType.FRIEND_NOT_FOUND),
    DIARY_QUESTION("diary_question", ErrorType.DIARY_QUESTION_NOT_FOUND),
    DIARY_SUBMISSION("diary_submission", ErrorType.DIARY_SUBMISSION_NOT_FOUND),

    // v2에 팝업 없음 에러가 없다. v1 팝업 삭제는 없는 id도 성공이었으므로 idOrNull()로만 조회한다.
    POPUP("popup", ErrorType.INVALID_PARAMETER),
}

@Repository
class V1IdRepository(
    private val jdbc: NamedParameterJdbcTemplate,
) {
    fun id(
        type: V1IdTable,
        idV1: String,
        notFound: ErrorType = type.notFound,
    ): Long = idOrNull(type, idV1) ?: throw SnuttException(notFound)

    fun idOrNull(
        type: V1IdTable,
        idV1: String,
    ): Long? {
        require(type != V1IdTable.TIMETABLE_LECTURE) { "시간표 강의는 timetableLectureId()로 시간표와 함께 조회해야 한다" }
        if (!ObjectId.isValid(idV1)) return null
        val themeFilter = if (type == V1IdTable.THEME) " AND builtin_code IS NULL" else ""
        return jdbc
            .queryForList(
                "SELECT id FROM `${type.table}` WHERE idv1 = :idv1$themeFilter",
                mapOf("idv1" to idV1.lowercase()),
                Long::class.java,
            ).singleOrNull()
    }

    fun courseIdByLectureId(lectureIdV1: String): Long? {
        if (!ObjectId.isValid(lectureIdV1)) return null
        return jdbc
            .queryForList(
                "SELECT course_id FROM lecture WHERE idv1 = :idv1 AND course_id IS NOT NULL",
                mapOf("idv1" to lectureIdV1.lowercase()),
                Long::class.java,
            ).singleOrNull()
    }

    fun timetableLectureId(
        timetableIdV1: String,
        lectureIdV1: String,
    ): Long {
        if (!ObjectId.isValid(timetableIdV1) || !ObjectId.isValid(lectureIdV1)) {
            throw SnuttException(ErrorType.TIMETABLE_LECTURE_NOT_FOUND)
        }
        return jdbc
            .queryForList(
                "SELECT tl.id FROM timetable_lecture tl JOIN timetable t ON t.id = tl.timetable_id " +
                    "WHERE t.idv1 = :timetable AND tl.idv1 = :lecture",
                mapOf("timetable" to timetableIdV1.lowercase(), "lecture" to lectureIdV1.lowercase()),
                Long::class.java,
            ).singleOrNull() ?: throw SnuttException(ErrorType.TIMETABLE_LECTURE_NOT_FOUND)
    }

    fun v1Ids(
        type: V1IdTable,
        ids: Collection<Long>,
    ): Map<Long, String> {
        if (ids.isEmpty()) return emptyMap()
        return ids
            .distinct()
            .chunked(1000)
            .flatMap { chunk ->
                jdbc.query(
                    "SELECT id, idv1 FROM `${type.table}` WHERE id IN (:ids)",
                    mapOf("ids" to chunk),
                ) { rs, _ -> rs.getLong("id") to rs.getString("idv1") }
            }.toMap()
    }

    fun v1Id(
        type: V1IdTable,
        id: Long,
    ): String = v1Ids(type, listOf(id))[id] ?: throw SnuttException(type.notFound)
}

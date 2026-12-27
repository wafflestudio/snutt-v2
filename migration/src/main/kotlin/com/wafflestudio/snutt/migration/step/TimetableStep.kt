package com.wafflestudio.snutt.migration.step

import com.mongodb.client.model.Filters
import com.mongodb.client.model.Projections
import com.wafflestudio.snutt.core.common.enums.DayOfWeek
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.core.domain.theme.model.ColorSet
import com.wafflestudio.snutt.migration.IdSequence
import com.wafflestudio.snutt.migration.LectureSnapshot
import com.wafflestudio.snutt.migration.MigrationContext
import com.wafflestudio.snutt.migration.MigrationStep
import com.wafflestudio.snutt.migration.MigrationSupport
import com.wafflestudio.snutt.migration.MongoSource
import com.wafflestudio.snutt.migration.bool
import com.wafflestudio.snutt.migration.doc
import com.wafflestudio.snutt.migration.docs
import com.wafflestudio.snutt.migration.id
import com.wafflestudio.snutt.migration.instant
import com.wafflestudio.snutt.migration.int
import com.wafflestudio.snutt.migration.nullIfBlank
import com.wafflestudio.snutt.migration.oid
import com.wafflestudio.snutt.migration.orNow
import com.wafflestudio.snutt.migration.requireInt
import com.wafflestudio.snutt.migration.requireOid
import com.wafflestudio.snutt.migration.requireStr
import com.wafflestudio.snutt.migration.str
import com.wafflestudio.snutt.migration.toSqlTimestamp
import org.bson.Document
import org.bson.types.ObjectId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import java.sql.Timestamp
import java.time.Instant

@Component
class TimetableStep(
    jdbc: JdbcTemplate,
    context: MigrationContext,
    private val mongo: MongoSource,
    private val jsonMapper: JsonMapper,
) : MigrationStep(jdbc, context) {
    override val tables = listOf("timetable_lecture_reminder_schedule", "timetable_lecture_reminder", "timetable_lecture", "timetable")

    override fun run() {
        val timetableIds = IdSequence()
        val lectureIds = IdSequence()
        val takenTitles = HashSet<String>(1_024_000)
        val primaries = primaryTimetableIds()

        writer("timetable", TIMETABLE_COLUMNS).use { timetables ->
            writer("timetable_lecture", TIMETABLE_LECTURE_COLUMNS, parent = timetables).use { lectures ->
                mongo.each("timetables") { doc ->
                    val userId = context.userIds[doc.oid("user_id")]
                    if (userId == null) {
                        context.resolved(MigrationSupport.ResolutionReasons.TIMETABLE_USER_MISSING)
                        context.resolved(MigrationSupport.ResolutionReasons.TIMETABLE_LECTURE_USER_MISSING, doc.docs("lecture_list").size)
                        return@each
                    }
                    val id = timetableIds.next()
                    val externalId = doc.id()
                    context.timetableIds[externalId] = id
                    val year = doc.requireInt("year")
                    val semester = doc.requireInt("semester")
                    val updatedAt = doc.instant("updated_at").orNow().toSqlTimestamp()
                    // v1 시간표 문서에는 생성 시각이 없다. ObjectId에 담긴 생성 시각을 쓴다(구 앱 목록이 이 순서를 따른다).
                    val createdAt = ObjectId(externalId).date.toInstant().toSqlTimestamp()
                    val themeId = resolveThemeId(doc)
                    val userTheme = doc.oid("themeId")?.let(context.themeIds::containsKey) == true
                    val isPrimary = doc.bool("is_primary") && externalId in primaries
                    if (doc.bool("is_primary") && !isPrimary) {
                        context.resolved(MigrationSupport.ResolutionReasons.PRIMARY_TIMETABLE_DUPLICATE)
                    }

                    timetables.add(
                        id,
                        externalId,
                        userId,
                        year,
                        semester,
                        uniqueTitle(userId, year, semester, doc.requireStr("title"), takenTitles),
                        themeId,
                        isPrimary,
                        createdAt,
                        updatedAt,
                    )

                    val entryIds = HashSet<String>()
                    doc.docs("lecture_list").forEach { item ->
                        val entryId = item.id()
                        // v1은 강의 추가 시 중복 확인과 저장 사이에 경합이 있어 같은 항목이 여러 번 들어간 시간표가 있다.
                        // v1의 항목 수정은 같은 ObjectId 중 첫 번째에만 적용되므로 첫 번째를 남긴다.
                        if (!entryIds.add(entryId)) {
                            context.resolved(MigrationSupport.ResolutionReasons.TIMETABLE_LECTURE_DUPLICATE)
                            return@forEach
                        }
                        val lectureId = lectureIds.next()
                        context.timetableLectureIds[externalId to entryId] = lectureId
                        lectures.add(*item.toRow(lectureId, id, updatedAt, context.themePalettes.getValue(themeId), userTheme))
                    }
                }
            }
        }
        log.info("시간표 이관: {}건, 시간표 강의 {}건", timetableIds.peek() - 1, lectureIds.peek() - 1)
        migrateReminders()
    }

    private fun primaryTimetableIds(): Set<String> {
        val latest = HashMap<String, Document>()
        mongo
            .collection("timetables")
            .find(Filters.eq("is_primary", true))
            .projection(Projections.include("user_id", "year", "semester", "updated_at"))
            .forEach { doc ->
                val key = "${doc.oid("user_id")}\u0000${doc.requireInt("year")}\u0000${doc.requireInt("semester")}"
                latest.merge(key, doc) { previous, current -> maxOf(previous, current, PRIMARY_ORDER) }
            }
        return latest.values.mapTo(HashSet()) { it.id() }
    }

    private fun resolveThemeId(doc: Document): Long {
        val externalThemeId = doc.oid("themeId") ?: return doc.requireInt("theme") + 1L
        return context.themeIds[externalThemeId] ?: run {
            context.resolved(MigrationSupport.ResolutionReasons.THEME_MISSING)
            DEFAULT_THEME_ID
        }
    }

    private fun migrateReminders() {
        val ids = IdSequence()
        val scheduleIds = IdSequence()
        writer(
            "timetable_lecture_reminder",
            listOf(
                "id",
                "timetable_lecture_id",
                "offset_minutes",
                "created_at",
                "updated_at",
            ),
        ).use { reminderOut ->
            writer(
                "timetable_lecture_reminder_schedule",
                listOf(
                    "id",
                    "reminder_id",
                    "day",
                    "minute",
                    "recent_notified_at",
                    "created_at",
                    "updated_at",
                ),
                parent = reminderOut,
            ).use { scheduleOut ->
                mongo.each("timetableLectureReminder") { doc ->
                    val timetableLectureId =
                        context.timetableLectureIds[
                            doc.requireOid("timetableId") to
                                doc.requireOid("timetableLectureId"),
                        ]
                    if (timetableLectureId == null) {
                        context.resolved(MigrationSupport.ResolutionReasons.REMINDER_TIMETABLE_LECTURE_MISSING)
                        return@each
                    }
                    val schedules =
                        doc.docs("schedules").map { schedule ->
                            Triple(
                                DayOfWeek.fromValue(schedule.requireInt("day")).value,
                                schedule.requireInt("minute"),
                                schedule.instant("recentNotifiedAt")?.toSqlTimestamp(),
                            )
                        }

                    val now = Instant.now().toSqlTimestamp()
                    val reminderId = ids.next()
                    reminderOut.add(
                        reminderId,
                        timetableLectureId,
                        doc.requireInt("offsetMinutes"),
                        now,
                        now,
                    )
                    schedules.forEach { (day, minute, recentNotifiedAt) ->
                        scheduleOut.add(
                            scheduleIds.next(),
                            reminderId,
                            day,
                            minute,
                            recentNotifiedAt,
                            now,
                            now,
                        )
                    }
                }
            }
        }
        log.info("리마인더 이관: {}건(스케줄 {}건)", ids.peek() - 1, scheduleIds.peek() - 1)
    }

    private fun Document.toRow(
        id: Long,
        timetableId: Long,
        updatedAt: Timestamp,
        palette: List<ColorSet>,
        userTheme: Boolean,
    ): Array<Any?> {
        val lectureId = oid("lecture_id")?.let(context.lectureIds::get)
        val snapshot = lectureId?.let(context.lectureSnapshots::get)
        val places = docs("class_time_json")

        fun <T> override(
            value: T?,
            original: (LectureSnapshot) -> T?,
        ): T? = if (snapshot == null) value else value.takeIf { it != original(snapshot) }

        // 직접 만든 강의는 v1 값을 그대로 옮긴다. 구앱(v1compat)이 ""와 키 없음을 v1처럼 구분해 내려준다.
        fun textOverride(
            value: String?,
            original: (LectureSnapshot) -> String?,
        ): String? =
            if (snapshot == null) {
                value
            } else {
                value.takeIf { it.nullIfBlank() != original(snapshot) }
            }

        val classTimeChanged = snapshot == null || LectureStep.classTimeKey(places) != snapshot.classTimeKey
        val overrides =
            buildMap<String, Any?> {
                override(str("course_title")) { it.courseTitle }?.let { put("courseTitle", it) }
                textOverride(str("instructor")) { it.instructor }?.let { put("instructor", it) }
                override(int("credit")) { it.credit }?.let { put("credit", it) }
                textOverride(str("remark")) { it.remark }?.let { put("remark", it) }
                if (classTimeChanged) {
                    put("classPlaceAndTimes", places.map { it.toClassPlaceAndTime() })
                }
                textOverride(str("academic_year")) { it.academicYear }?.let { put("academicYear", it) }
                textOverride(str("category")) { it.category }?.let { put("category", it) }
                textOverride(str("classification")) { it.classification }?.let { put("classification", it) }
                textOverride(str("categoryPre2025")) { it.categoryPre2025 }?.let { put("categoryPre2025", it) }
            }
        val colorIndex = requireInt("colorIndex")
        val color = if (colorIndex == 0) customColor() else null
        // v1 은 사용자 테마에서 colorIndex 와 color 를 따로 저장하므로 둘 다 보존한다.
        // PC 웹은 colorIndex 만 보내 color 가 {} 로 남는다. color 가 비어도 번호는 남겨야 구 클라이언트가 0(나만의 색)으로 읽지 않는다.
        val legacyColor = if (userTheme && colorIndex in 1..9) customColor() else null
        val matchedIndex =
            color?.let { old ->
                palette.indices
                    .filter {
                        palette[it].backgroundColor.equals(old.backgroundColor, true) &&
                            palette[it].foregroundColor.equals(old.foregroundColor, true)
                    }.singleOrNull()
            }
        val oldIndex = (colorIndex - 1).coerceAtLeast(0)
        val paletteIndex = matchedIndex ?: (oldIndex % palette.size)
        if (matchedIndex == null && oldIndex >= palette.size) {
            context.resolved(MigrationSupport.ResolutionReasons.PALETTE_INDEX_OUT_OF_RANGE)
        }
        // 테마 팔레트 밖 번호는 팔레트 안(1..palette.size)으로 접는다. v2 는 색 바꾸기에서 팔레트 밖 번호를 거부한다.
        val legacyColorIndex = if (userTheme && colorIndex in 1..9) paletteIndex + 1 else null
        return arrayOf(
            id,
            this.id(),
            timetableId,
            lectureId,
            // 번호를 남기면 색도 있어야 한다(ck_timetable_lecture_legacy_color_index). v1compat 이 번호만 받을 때 지금 색을 남기듯 팔레트 색을 채운다.
            (legacyColor ?: legacyColorIndex?.let { palette[paletteIndex] } ?: color?.takeIf { matchedIndex == null })
                ?.let(jsonMapper::writeValueAsString),
            paletteIndex,
            legacyColorIndex,
            if (overrides.isEmpty()) null else jsonMapper.writeValueAsString(overrides),
            updatedAt,
            updatedAt,
        )
    }

    private fun Document.customColor(): ColorSet? {
        val color = doc("color")?.takeIf { it.isNotEmpty() } ?: return null
        val backgroundColor = color.str("bg")
        val foregroundColor = color.str("fg")
        if (backgroundColor == null || foregroundColor == null) {
            context.resolved(MigrationSupport.ResolutionReasons.INVALID_CUSTOM_COLOR)
            return null
        }
        return try {
            ColorSet(backgroundColor, foregroundColor)
        } catch (e: SnuttException) {
            context.resolved(MigrationSupport.ResolutionReasons.INVALID_CUSTOM_COLOR)
            null
        }
    }

    private fun Document.toClassPlaceAndTime(): Map<String, Any?> =
        mapOf(
            "day" to requireInt("day"),
            "place" to requireStr("place"),
            "startMinute" to requireInt("startMinute"),
            "endMinute" to requireInt("endMinute"),
        )

    private fun uniqueTitle(
        userId: Long,
        year: Int,
        semester: Int,
        title: String,
        taken: HashSet<String>,
    ): String {
        fun key(candidate: String) = "$userId\u0000$year\u0000$semester\u0000$candidate"
        // v1은 제목 길이를 제한하지 않았다. v2 컬럼에 들어가지 않는 제목만 앞부분을 남겨 자른다.
        val fitted = title.takeCodePoints(TITLE_COLUMN_LENGTH)
        if (fitted != title) context.resolved(MigrationSupport.ResolutionReasons.TIMETABLE_TITLE_TOO_LONG)
        if (taken.add(key(fitted))) return fitted
        var suffix = 2

        fun candidate() = " ($suffix)".let { "${fitted.takeCodePoints(TITLE_COLUMN_LENGTH - it.length)}$it" }
        while (!taken.add(key(candidate()))) suffix++
        context.resolved(MigrationSupport.ResolutionReasons.TIMETABLE_TITLE_DUPLICATE)
        return candidate()
    }

    private fun String.takeCodePoints(max: Int): String =
        if (codePointCount(0, length) <= max) this else substring(0, offsetByCodePoints(0, max))

    companion object {
        private const val DEFAULT_THEME_ID = 1L
        private const val TITLE_COLUMN_LENGTH = 255
        private val PRIMARY_ORDER = compareBy<Document>({ it.instant("updated_at") ?: Instant.EPOCH }, { it.id() })

        private val TIMETABLE_COLUMNS =
            listOf(
                "id",
                "idv1",
                "user_id",
                "year",
                "semester",
                "title",
                "theme_id",
                "is_primary",
                "created_at",
                "updated_at",
            )
        private val TIMETABLE_LECTURE_COLUMNS =
            listOf(
                "id",
                "idv1",
                "timetable_id",
                "lecture_id",
                "custom_color",
                "palette_index",
                "legacy_color_index",
                "overrides",
                "created_at",
                "updated_at",
            )
    }
}

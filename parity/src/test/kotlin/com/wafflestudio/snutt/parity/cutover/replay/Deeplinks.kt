package com.wafflestudio.snutt.parity.cutover.replay

import com.wafflestudio.snutt.core.common.client.LocalizedMessage
import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.common.push.Deeplink
import com.wafflestudio.snutt.core.common.push.DeeplinkResolver
import com.wafflestudio.snutt.core.common.push.LocalizedPushMessage
import com.wafflestudio.snutt.core.domain.notification.model.NotificationType
import com.wafflestudio.snutt.core.domain.notification.service.PushService
import com.wafflestudio.snutt.core.domain.pushpreference.model.PushPreferenceType
import com.wafflestudio.snutt.parity.cutover.lab.Captures
import com.wafflestudio.snutt.parity.cutover.lab.CutoverLab
import com.wafflestudio.snutt.parity.cutover.lab.LabHttp
import com.wafflestudio.snutt.parity.cutover.lab.LabV2
import com.wafflestudio.snutt.parity.cutover.lab.Persona
import org.springframework.jdbc.core.JdbcTemplate
import java.net.URLDecoder

/**
 * 구 앱이 딥링크를 읽는 방식(Android `DeeplinkParser.kt`, iOS `MainContentViewModel+URLScheme.swift`, 매니페스트 notes)으로
 * 딥링크를 보고, 그 안의 id가 v1 경로로 열리는지 확인한다.
 */
object Deeplinks {
    private val OBJECT_ID = Regex("^[0-9a-f]{24}$")
    private val SEMESTERS = setOf("SPRING", "SUMMER", "AUTUMN", "WINTER")

    fun parse(link: String): Pair<String, Map<String, String>>? {
        if (!link.startsWith("snutt://")) return null
        val rest = link.removePrefix("snutt://")
        val host = rest.substringBefore('?')
        val query =
            rest
                .substringAfter('?', "")
                .split('&')
                .filter { it.isNotEmpty() }
                .associate { part -> part.substringBefore('=') to URLDecoder.decode(part.substringAfter('=', ""), Charsets.UTF_8) }
        return host to query
    }

    fun problems(
        link: String,
        http: LabHttp,
        headers: Map<String, String>,
        client: ClientManifest,
    ): List<String> {
        val (host, query) = parse(link) ?: return listOf("$link: snutt:// 스킴이 아니다")
        val out = mutableListOf<String>()

        fun objectId(name: String): String? {
            val value = query[name]
            if (value == null) {
                out += "$link: $name 없음"
            } else if (!OBJECT_ID.matches(value)) {
                out += "$link: $name=$value 가 v1 ObjectId가 아니다(구 앱은 이 값을 v1 경로에 그대로 넣는다)"
            }
            return value
        }
        when (host) {
            "timetable-lecture" -> {
                val timetableId = objectId("timetableId")
                val lectureId = objectId("lectureId")
                if (timetableId != null) {
                    val table = http.call("GET", "/v1/tables/$timetableId", headers = headers)
                    if (table.status != 200) {
                        out += "$link: GET /v1/tables/$timetableId → ${table.status}"
                    } else if (table.json!!
                            .path("lecture_list")
                            .values()
                            .none { it.path("lecture_id").asString("") == lectureId }
                    ) {
                        out += "$link: 시간표에 lecture_id=$lectureId 강의가 없다(앱은 삭제된 강좌로 보여 준다)"
                    }
                }
            }
            "bookmarks" -> {
                val year = query["year"]
                val semester = query["semester"]
                val lectureId = objectId("lectureId")
                if (year?.toLongOrNull() == null) out += "$link: year가 숫자가 아니다"
                if (semester !in SEMESTERS) out += "$link: semester=$semester (Android는 SPRING|SUMMER|AUTUMN|WINTER만 읽는다)"
                val semesterValue = Semester.entries.firstOrNull { it.name == semester }?.value
                if (year != null && semesterValue != null && lectureId != null) {
                    val bookmarks = http.call("GET", "/v1/bookmarks?year=$year&semester=$semesterValue", headers = headers)
                    if (bookmarks.json
                            ?.path("lectures")
                            ?.values()
                            ?.none { it.path("_id").asString("") == lectureId } != false
                    ) {
                        out += "$link: 북마크 목록에 $lectureId 가 없다(${bookmarks.status})"
                    }
                }
            }
            "diary" -> {
                val lectureId = objectId("lectureId")
                if (query["courseTitle"].isNullOrEmpty()) out += "$link: courseTitle 없음"
                if (lectureId != null) {
                    val questionnaire =
                        http.call(
                            "POST",
                            "/v1/diary/questionnaire",
                            mapOf(
                                "lectureId" to lectureId,
                                "dailyClassTypes" to listOf("수업 진행"),
                            ),
                            headers = headers,
                        )
                    if (questionnaire.status !=
                        200
                    ) {
                        out += "$link: POST /v1/diary/questionnaire → ${questionnaire.status} ${questionnaire.body.take(120)}"
                    }
                }
            }
            "friends", "vacancy", "notifications" -> Unit
            else -> out += "$link: 구 앱이 모르는 host $host"
        }
        return out
    }

    /**
     * v2가 구 앱 사용자에게 만드는 딥링크. 수강편람 동기화(시간표 강의·북마크 변경)와 일기장 알림이 쓰는 [DeeplinkResolver]로 v2 숫자 PK를 넣어
     * 만든 뒤, 알림으로 저장해 구 앱 경로(`GET /v1/notification`)로 읽은 값과 푸시 url_scheme 원문을 함께 돌려준다.
     */
    fun generatedByV2(
        lab: CutoverLab,
        persona: Persona,
    ): List<String> {
        val resolver = LabV2.bean(DeeplinkResolver::class.java)
        val jdbc = LabV2.bean(JdbcTemplate::class.java)

        @Suppress("UNCHECKED_CAST")
        val table = persona.timetables.first { it["primary"] == true && it["year"] == 2026 } as Map<String, Any?>

        fun pk(
            table: String,
            idv1: Any?,
        ): Long =
            jdbc.queryForList("SELECT id FROM `$table` WHERE idv1 = ?", Long::class.java, idv1).singleOrNull()
                ?: error("v2 $table 에 idv1=$idv1 이 없다(있는 예: ${jdbc.queryForList("SELECT idv1 FROM `$table` LIMIT 3", String::class.java)})")
        val timetablePk = pk("timetable", table["id"])
        val lecturePk = pk("lecture", lab.seed.lecture("os"))
        val bookmarkPk = pk("lecture", lab.seed.lecture("online"))
        val links =
            listOf(
                resolver.build(Deeplink.TimetableLecture(timetablePk, lecturePk)),
                resolver.build(Deeplink.Bookmarks(2026, Semester.AUTUMN, bookmarkPk)),
                resolver.build(Deeplink.Diary(lecturePk, "운영체제")),
            )
        val userId = lab.v2UserId(persona)
        // 실제 발송 경로(PushService)로 보내 기기로 나간 푸시를 본다. 구 앱 기기에는 발송 시점에 링크가 바뀔 수 있다.
        val since = Captures.pushes.maxOfOrNull { it.seq } ?: 0
        val pushService = LabV2.bean(PushService::class.java)
        links.forEach { link ->
            pushService.sendPushAndNotification(
                listOf(userId),
                LocalizedPushMessage(LocalizedMessage.same("v2 딥링크"), LocalizedMessage.same(link), urlScheme = link),
                NotificationType.LECTURE_UPDATE,
                PushPreferenceType.NORMAL,
            )
        }
        Thread.sleep(500)
        val pushed =
            Captures.pushes
                .filter { it.seq > since && it.server == "v2" && it.title == "v2 딥링크" }
                .mapNotNull { it.urlScheme }
                .distinct()
        check(pushed.size == links.size) { "v2 딥링크 푸시가 ${links.size}개 잡혀야 하는데 ${pushed.size}개다: $pushed" }
        val readBack =
            LabHttp(lab.frontUrl, emptyMap())
                .call(
                    "GET",
                    "/v1/notification?offset=0&limit=3",
                    headers =
                        ClientManifest
                            .load(
                                "android-3.13.2",
                            ).headersFor(
                                com.wafflestudio.snutt.parity.scenario
                                    .legacyApiKey("android"),
                                persona.token,
                            ),
                ).json!!
                .values()
                .mapNotNull { it.path("deeplink").takeIf { d -> d.isString }?.asString() }
        return pushed.map { "push:$it" } + readBack.map { "notification:$it" }
    }
}

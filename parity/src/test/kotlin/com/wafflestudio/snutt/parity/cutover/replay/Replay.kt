package com.wafflestudio.snutt.parity.cutover.replay

import com.wafflestudio.snutt.parity.cutover.lab.LabHttp
import com.wafflestudio.snutt.parity.cutover.lab.LabResponse
import com.wafflestudio.snutt.parity.cutover.lab.Persona
import com.wafflestudio.snutt.parity.cutover.lab.labJson
import com.wafflestudio.snutt.parity.scenario.legacyApiKey
import tools.jackson.dataformat.yaml.YAMLMapper
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.Path

/** 요청 하나를 만들 때 쓰는 값. 페르소나에 없는 값(EV 숫자 id 등)은 [shared]에 있다. */
class ReplayValues(
    val shared: Map<String, String>,
) {
    /** 앱이 마지막으로 본 시간표: 2026년 가을 대표 시간표, 없으면 첫 시간표. */
    fun lastViewedTimetable(persona: Persona): Map<String, Any?>? =
        persona.timetables.firstOrNull { it["primary"] == true && it["year"] == 2026 && it["semester"] == 3 }
            ?: persona.timetables.firstOrNull()

    @Suppress("UNCHECKED_CAST")
    fun resolve(
        persona: Persona,
        path: String,
        variable: String,
    ): String? {
        val table = lastViewedTimetable(persona)
        val lectures = (table?.get("lectures") as? List<Map<String, Any?>>).orEmpty()
        val ev = path.contains("/ev-service/")
        return when {
            variable == "year" -> "2026"
            variable == "semester" -> "3"
            path.contains("/user/device/") -> persona.fcmRegistrationId ?: "fcm-replay-${persona.name}"
            variable == "timetableLectureId" -> lectures.firstOrNull()?.get("timetableLectureId") as String?
            path.contains("/tables/") && variable in setOf("id", "timetableId") -> table?.get("id") as String?
            variable == "friendId" ->
                persona.ids.entries
                    .firstOrNull { it.key.startsWith("friendId:") }
                    ?.value as String?
            variable == "themeId" -> persona.ids["customThemeId"] as String?
            variable == "tagId" -> shared["ev.tagId"]
            variable == "evaluationId" -> shared["ev.evaluationId"]
            variable == "semesterLectureId" -> shared["ev.semesterLectureId"]
            variable == "courseId" -> shared["ev.lectureId"]
            variable == "lectureId" && ev -> shared["ev.lectureId"]
            variable == "lectureId" -> shared["lecture.os"]
            else -> null
        }
    }
}

/** 매니페스트 엔드포인트 하나를 페르소나로 보낼 요청. */
data class ReplayRequest(
    val client: ClientManifest,
    val endpoint: ManifestEndpoint,
    val persona: Persona,
    val method: String,
    val path: String,
    val body: String?,
    val headers: Map<String, String>,
) {
    val key: String get() = "${client.client}|${persona.name}|${endpoint.name}|${endpoint.method} ${endpoint.path}"

    val label: String get() = "$method $path"

    fun send(http: LabHttp): LabResponse = http.call(method, path, body, null, headers)

    companion object {
        /** 경로 변수를 채울 수 없으면 null(이 페르소나에는 그 화면이 없다). */
        fun build(
            client: ClientManifest,
            endpoint: ManifestEndpoint,
            persona: Persona?,
            values: ReplayValues,
            token: String? = persona?.token,
        ): ReplayRequest? {
            var path = endpoint.path
            Regex("""\{(\w+)}""").findAll(endpoint.path).forEach { match ->
                val value = persona?.let { values.resolve(it, endpoint.path, match.groupValues[1]) } ?: return null
                path = path.replace(match.value, URLEncoder.encode(value, Charsets.UTF_8))
            }
            // 커서는 앞 페이지 응답에서 받는 값이라 매니페스트의 예시 값을 보내면 첫 요청이 아니게 된다. 첫 페이지 요청으로 보낸다.
            val query = endpoint.query.filter { (key, _) -> key != "cursor" }
            if (query.isNotEmpty()) {
                path += "?" + query.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, Charsets.UTF_8)}" }
            }
            val headers = client.headersFor(legacyApiKey(client.apiKeyPlatform), if (endpoint.auth) token else null).toMutableMap()
            val body = endpoint.body?.let { labJson.writeValueAsString(it) }
            if (body != null && headers.keys.none { it.equals("content-type", true) }) headers["Content-Type"] = "application/json"
            return ReplayRequest(client, endpoint, persona ?: error("persona"), endpoint.method, path, body, headers)
        }
    }
}

/** 구 클라이언트가 컷오버 뒤에 겪을 문제 하나. */
data class Finding(
    val check: String,
    val client: String,
    val persona: String,
    val request: String,
    val detail: String,
    val v1: String? = null,
    val v2: String? = null,
) {
    fun line(): String = "[$check] $client/$persona $request: $detail"
}

/**
 * 알려진 v2 결함(cutover-known-failures.yml). 여기에 걸린 [Finding]은 cutoverTest를 실패시키지 않고 리포트에 "알려진 결함"으로 남는다.
 * 같은 결함은 [com.wafflestudio.snutt.core.test.CutoverKnownFailure] 테스트가 목록 없이 재현해 실패한다.
 */
data class KnownFailure(
    val id: String,
    val check: Regex?,
    val client: Regex?,
    val request: Regex?,
    val detail: Regex?,
    val reason: String,
    val ref: String?,
    /** true면 결함이 아니라 의도한 차이다(근거는 [reason]). 재현 테스트를 두지 않는다. */
    val accepted: Boolean,
) {
    fun matches(finding: Finding): Boolean =
        (check?.matches(finding.check) ?: true) &&
            (client?.matches(finding.client) ?: true) &&
            (request?.containsMatchIn(finding.request) ?: true) &&
            (detail?.containsMatchIn(finding.detail) ?: true)

    companion object {
        fun load(): List<KnownFailure> {
            val root = YAMLMapper.builder().build().readTree(ClientManifest.resource("cutover/known-failures.yml"))
            return root.values().map { node ->
                fun regex(key: String) = node.get(key)?.asString()?.let(::Regex)
                KnownFailure(
                    id = node.path("id").asString(),
                    check = regex("check"),
                    client = regex("client"),
                    request = regex("request"),
                    detail = regex("detail"),
                    reason = node.path("reason").asString(),
                    ref = node.get("ref")?.asString(),
                    accepted = node.path("accepted").asBoolean(false),
                )
            }
        }
    }
}

/** 리포트(`cutover/out/replay-<runId>/`). 사람이 읽는 findings.md와 기계가 읽는 findings.json. */
class ReplayReport(
    val dir: Path,
) {
    val findings = mutableListOf<Pair<Finding, KnownFailure?>>()
    val sections = linkedMapOf<String, MutableList<String>>()

    fun note(
        section: String,
        line: String,
    ) {
        val lines = sections.getOrPut(section) { mutableListOf() }
        if (line !in lines) lines += line
    }

    fun write() {
        Files.createDirectories(dir)
        val md =
            buildString {
                appendLine("# cutover replay 리포트")
                appendLine()
                val unexpected = findings.filter { it.second == null }
                appendLine(
                    "- 새 결함: ${unexpected.size}건, 알려진 결함: ${findings.count { it.second?.accepted == false }}건, " +
                        "의도한 차이: ${findings.count { it.second?.accepted == true }}건",
                )
                appendLine()
                appendLine("## 새 결함")
                unexpected.forEach { (finding, _) -> appendLine("- ${finding.line()}") }
                appendLine()
                listOf("알려진 결함" to false, "의도한 차이" to true).forEach { (title, accepted) ->
                    appendLine()
                    appendLine("## $title")
                    findings.filter { it.second?.accepted == accepted }.groupBy { it.second!!.id }.forEach { (id, list) ->
                        appendLine("### $id (${list.size}건)")
                        appendLine(
                            list.first().second!!.reason + (
                                list
                                    .first()
                                    .second!!
                                    .ref
                                    ?.let { " ($it)" } ?: ""
                            ),
                        )
                        list.take(30).forEach { appendLine("- ${it.first.line()}") }
                        if (list.size > 30) appendLine("- … ${list.size - 30}건 더")
                    }
                }
                sections.forEach { (title, lines) ->
                    appendLine()
                    appendLine("## $title")
                    lines.forEach { appendLine(it) }
                }
            }
        Files.writeString(dir.resolve("findings.md"), md)
        Files.writeString(
            dir.resolve("findings.json"),
            labJson.writerWithDefaultPrettyPrinter().writeValueAsString(
                findings.map { (finding, known) -> mapOf("finding" to finding, "knownFailure" to known?.id) },
            ),
        )
    }
}

package com.wafflestudio.snutt.parity.cutover.replay

import com.wafflestudio.snutt.parity.cutover.lab.CutoverLab
import com.wafflestudio.snutt.parity.cutover.lab.LabHttp
import com.wafflestudio.snutt.parity.cutover.lab.LabResponse
import com.wafflestudio.snutt.parity.scenario.legacyApiKey
import tools.jackson.databind.JsonNode

/**
 * 브라우저 E2E가 lab에서 찾은 v1 → v2 차이를 API로 재현하는 요청들. v1 단계에서 [prepareOnV1]로 데이터를 만들고 v1 응답을 남긴 뒤,
 * 컷오버 후 [onV2]가 같은 요청을 보내 [Finding]으로 바꾼다. PC 웹(web-pc) 헤더로 보낸다.
 */
class BrowserCases(
    private val lab: CutoverLab,
) {
    private val front = LabHttp(lab.frontUrl, emptyMap())
    private val web = ClientManifest.load("web-pc")

    private fun headers(token: String?) = web.headersFor(legacyApiKey(web.apiKeyPlatform), token)

    private fun call(
        method: String,
        path: String,
        body: Any? = null,
        token: String? = lab.persona("rich").token,
    ): LabResponse = front.call(method, path, body, headers = headers(token))

    lateinit var colorTimetable: String
    lateinit var v1ColorTable: JsonNode
    lateinit var v1Search: Map<String, JsonNode>
    lateinit var colorLecture: String
    lateinit var v1PutInPalette: LabResponse
    lateinit var v1InPaletteLecture: JsonNode
    lateinit var v1MaskedSend: LabResponse
    lateinit var maskedEmail: String
    lateinit var v1UnverifiedSend: LabResponse

    /**
     * v1 단계. rich의 새 시간표(2026-2학기 "색 실험")에 받은 테마(밥의 공개 테마, 색 2개)를 지정하고 강의 둘을 넣어 팔레트 번호 5와 3을 준다.
     * PC 웹은 테마와 무관하게 기본 팔레트 1~9를 보여 주므로 이런 번호가 실제로 저장된다.
     */
    fun prepareOnV1() {
        val rich = lab.persona("rich")
        val created = call("POST", "/v1/tables", mapOf("year" to 2026, "semester" to 3, "title" to "색 실험")).require2xx("시간표").json!!
        colorTimetable =
            created
                .values()
                .first { it.path("title").asString() == "색 실험" }
                .path("_id")
                .asString()
        call("PUT", "/v1/tables/$colorTimetable/theme", mapOf("themeId" to rich.ids["downloadedThemeId"])).require2xx("테마 지정")
        listOf("ds", "writing").forEach {
            call("POST", "/v1/tables/$colorTimetable/lecture/${lab.seed.lecture(it)}", emptyMap<String, Any>()).require2xx("강의 $it")
        }
        val lectures =
            call("GET", "/v1/tables/$colorTimetable")
                .json!!
                .path("lecture_list")
                .values()
                .map { it.path("_id").asString() }
        lectures.zip(listOf(5, 3)).forEach { (id, index) ->
            call("PUT", "/v1/tables/$colorTimetable/lecture/$id", mapOf("colorIndex" to index)).require2xx("색 $index")
        }
        v1ColorTable = call("GET", "/v1/tables/$colorTimetable").require2xx("시간표").json!!
        // 색 2개인 테마의 팔레트 안 번호 2: v1 응답과 바뀐 강의를 남기고 3번으로 되돌린다.
        colorLecture = lectures[1]
        v1PutInPalette = call("PUT", "/v1/tables/$colorTimetable/lecture/$colorLecture", mapOf("colorIndex" to 2))
        v1InPaletteLecture = lectureIn(call("GET", "/v1/tables/$colorTimetable").require2xx("시간표").json!!, colorLecture)
        call("PUT", "/v1/tables/$colorTimetable/lecture/$colorLecture", mapOf("colorIndex" to 3)).require2xx("색 되돌리기")
        v1Search = SEARCHES.mapValues { (_, title) -> search(title) }
        maskedEmail =
            call("POST", "/v1/auth/password/reset/email/check", mapOf("user_id" to "labfriend"), null).require2xx("마스킹 이메일").text("email")
        v1MaskedSend = call("POST", "/v1/auth/password/reset/email/send", mapOf("user_email" to maskedEmail), null)
        // 인증하지 않은 이메일(unverified). Android E2E 가 찾은 차이: 앱은 v1 의 404 를 보고 오류를 띄운다.
        v1UnverifiedSend =
            call("POST", "/v1/auth/password/reset/email/send", mapOf("user_email" to lab.persona("unverified").email), null)
    }

    private fun lectureIn(
        table: JsonNode,
        id: String,
    ): JsonNode = table.path("lecture_list").values().first { it.path("_id").asString() == id }

    private fun search(title: String): JsonNode =
        call(
            "POST",
            "/v1/search_query",
            mapOf("year" to 2026, "semester" to 3, "title" to title),
        ).require2xx("검색 $title").json!!.values().first()

    fun onV2(): List<Finding> {
        val out = mutableListOf<Finding>()
        // a. 이관된 색
        val v2Table = call("GET", "/v1/tables/$colorTimetable").require2xx("시간표").json!!
        v1ColorTable.path("lecture_list").values().forEach { before ->
            val after = v2Table.path("lecture_list").values().first { it.path("_id").asString() == before.path("_id").asString() }
            val pair = { node: JsonNode -> "colorIndex=${node.path("colorIndex")} color=${node.path("color")}" }
            if (before.path("colorIndex") != after.path("colorIndex") || before.path("color") != after.path("color")) {
                out +=
                    Finding(
                        "color-migrated",
                        "*",
                        "rich",
                        "GET /v1/tables/{색 실험}",
                        "${before.path("course_title").asString()}: v1 ${pair(before)} → v2 ${pair(after)}",
                    )
            }
        }
        // b. 팔레트 밖 번호(색 2개 테마에 9번)는 v2가 400 40002로 막는다. v1은 200이었지만 도메인 불변식 위반이라 막기로 했다(PR #103).
        // 막지 않거나 다른 에러로 막으면 그 결정과 달라진 것이다.
        val overPalette = call("PUT", "/v1/tables/$colorTimetable/lecture/$colorLecture", mapOf("colorIndex" to 9))
        if (overPalette.status != 400 || overPalette.json?.get("errcode")?.asInt() != 40002) {
            out +=
                Finding(
                    "color-put",
                    "web-pc",
                    "rich",
                    "PUT /v1/tables/{id}/lecture/{id} colorIndex=9 (테마 색 2개)",
                    "v2는 400 40002여야 한다: v2 ${overPalette.status} ${overPalette.body.take(120)}",
                )
        }
        // 팔레트 안 번호(2)는 v1처럼 색은 두고 번호만 저장한다.
        val inPalette = call("PUT", "/v1/tables/$colorTimetable/lecture/$colorLecture", mapOf("colorIndex" to 2))
        val after = lectureIn(call("GET", "/v1/tables/$colorTimetable").require2xx("시간표").json!!, colorLecture)
        val color = { node: JsonNode -> "colorIndex=${node.path("colorIndex")} color=${node.path("color")}" }
        if (inPalette.status != v1PutInPalette.status || color(after) != color(v1InPaletteLecture)) {
            out +=
                Finding(
                    "color-put",
                    "web-pc",
                    "rich",
                    "PUT /v1/tables/{id}/lecture/{id} colorIndex=2 (테마 색 2개)",
                    "v1 ${v1PutInPalette.status} ${color(v1InPaletteLecture)} → v2 ${inPalette.status} ${color(after)}",
                )
        }
        // c. 검색 결과의 빈 문자열 필드, snuttEvLecture
        SEARCHES.forEach { (name, title) ->
            val before = v1Search.getValue(name)
            val after = search(title)
            before.properties().forEach { (key, value) ->
                if (after.get(key) ==
                    null
                ) {
                    out += Finding("search-fields", "web-pc", "rich", "POST /v1/search_query ($title)", "$key: v1 $value → v2 없음")
                }
            }
            val v1Ev = before.get("snuttEvLecture")?.takeUnless { it.isNull }
            val v2Ev = after.get("snuttEvLecture")?.takeUnless { it.isNull }
            // v1 EV 시드(ParitySeed.ev)에 없는 강의는 v1이 snuttEvLecture를 비운다. 운영 v1은 snutt-ev가 모든 강의를 동기화해
            // 강의평이 없는 강의에도 {evLectureId, evaluationCount: 0}을 주므로, 그 모양이면 시드 차이로 본다.
            val seedOnly = v1Ev == null && v2Ev != null && v2Ev.path("evaluationCount").asLong(-1) == 0L
            if ((v1Ev == null) != (v2Ev == null) && !seedOnly) {
                out +=
                    Finding(
                        "search-fields",
                        "web-pc",
                        "rich",
                        "POST /v1/search_query ($title)",
                        "snuttEvLecture: v1 ${before.get("snuttEvLecture")} → v2 ${after.get("snuttEvLecture")}",
                    )
            }
        }
        // f. 마스킹된 이메일로 재설정 메일 요청
        val mails = com.wafflestudio.snutt.parity.cutover.lab.Captures.mails.size
        val send = call("POST", "/v1/auth/password/reset/email/send", mapOf("user_email" to maskedEmail), null)
        Thread.sleep(300)
        val sent = com.wafflestudio.snutt.parity.cutover.lab.Captures.mails.size - mails
        if (send.status != v1MaskedSend.status) {
            out +=
                Finding(
                    "reset-masked",
                    "web-pc",
                    "friend",
                    "POST /v1/auth/password/reset/email/send {user_email: $maskedEmail}",
                    "v1 ${v1MaskedSend.status} ${v1MaskedSend.body.take(100)} → v2 ${send.status} ${send.body.take(60)}, 보낸 메일 ${sent}통",
                )
        }
        // g. 인증하지 않은 이메일로 재설정 메일 요청(Android·iOS 의 비밀번호 재설정은 아이디로 찾은 이메일 전체를 보낸다)
        val unverifiedEmail = lab.persona("unverified").email!!
        val beforeUnverified = com.wafflestudio.snutt.parity.cutover.lab.Captures.mails.size
        val unverifiedSend = call("POST", "/v1/auth/password/reset/email/send", mapOf("user_email" to unverifiedEmail), null)
        Thread.sleep(300)
        val unverifiedSent = com.wafflestudio.snutt.parity.cutover.lab.Captures.mails.size - beforeUnverified
        if (unverifiedSend.status != v1UnverifiedSend.status) {
            out +=
                Finding(
                    "reset-unverified",
                    "android-3.13.2",
                    "unverified",
                    "POST /v1/auth/password/reset/email/send {user_email: <unverified>}",
                    "v1 ${v1UnverifiedSend.status} ${v1UnverifiedSend.body.take(100)} → v2 ${unverifiedSend.status} " +
                        "${unverifiedSend.body.take(60)}, 보낸 메일 ${unverifiedSent}통",
                )
        }
        return out
    }

    companion object {
        /** 강사·비고가 빈 문자열인 강의(대학 글쓰기), 강의평이 없는 강의(컴퓨터구조). */
        val SEARCHES = mapOf("writing" to "대학 글쓰기", "arch" to "컴퓨터구조")
    }
}

package com.wafflestudio.snutt.parity.cutover.replay

import com.wafflestudio.snutt.core.test.CutoverTest
import com.wafflestudio.snutt.parity.cutover.lab.Captures
import com.wafflestudio.snutt.parity.cutover.lab.CutoverLab
import com.wafflestudio.snutt.parity.cutover.lab.DownMode
import com.wafflestudio.snutt.parity.cutover.lab.LabHttp
import com.wafflestudio.snutt.parity.cutover.lab.LabResponse
import com.wafflestudio.snutt.parity.cutover.lab.Persona
import com.wafflestudio.snutt.parity.cutover.lab.TrafficSummary
import com.wafflestudio.snutt.parity.cutover.lab.labJson
import com.wafflestudio.snutt.parity.env.ParityEnvironment
import com.wafflestudio.snutt.parity.scenario.legacyApiKey
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.MethodOrderer
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.TestMethodOrder
import org.junit.jupiter.api.fail
import tools.jackson.databind.JsonNode
import java.nio.file.Files
import java.time.Duration

/**
 * 구 클라이언트 요청으로 컷오버를 재현한다. lab을 이 JVM에서 띄우고(앞단 :18180), v1 → down → v2 순서로 같은 요청을 보낸다.
 * 요청은 클라이언트 매니페스트(`cutover/clients/` 아래 YAML)대로 만들고, 그 클라이언트가 보내는 헤더를 그대로 보낸다.
 *
 * 판정: v2 응답이 그 클라이언트를 깨뜨리면 [Finding]이다(인증 에러 8192~8194, 5xx, v1이 받던 요청의 404/405, 디코더 필드 위반,
 * OpenAPI 위반, v1과 다른 id). Finding이 하나라도 있으면 그 테스트는 실패한다. 실패를 어떻게 볼지는 사람이 정한다
 * (대시보드 `cutover/dashboard/test-cases.json`).
 * 리포트는 `cutover-state/replay-<runId>/`, v2 응답 바디는 `cutover-state/responses/<페르소나>/<클라이언트>/`에 남는다.
 */
@CutoverTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
class CutoverReplayTest {
    private lateinit var lab: CutoverLab
    private lateinit var front: LabHttp
    private lateinit var values: ReplayValues
    private lateinit var report: ReplayReport
    private val manifests = ClientManifest.all()
    private val v1Responses = HashMap<String, LabResponse>()
    private lateinit var browser: BrowserCases

    /** 컷오버 전후 비교에 쓰는 페르소나. lab 페르소나 전부(관리자 제외)와 레거시 모양 시드 사용자. */
    private val personas: List<Persona> get() =
        lab.seed.personas.values
            .filter { it.name != "admin" }

    @BeforeAll
    fun startLab() {
        assumeTrue(System.getProperty("cutover.source.mongo-archive") == null, "외부 덤프로는 CutoverSnapshotTest가 돈다")
        lab = CutoverLab()
        lab.start()
        front = LabHttp(lab.frontUrl, emptyMap())
        report = ReplayReport(lab.config.outDir.resolve("replay-${lab.runId}"))
        report.note("lab", "- 시드 경고: ${lab.seed.warnings.ifEmpty { listOf("없음") }}")
        assertEquals(emptyList<String>(), lab.seed.warnings, "lab 시드가 v1 API에서 실패했다")
        values = ReplayValues(sharedValues())
    }

    @AfterAll
    fun stopLab() {
        if (!this::lab.isInitialized) return
        runCatching {
            report.note(
                "트래픽 요약(v2)",
                "```\n" +
                    labJson.writerWithDefaultPrettyPrinter().writeValueAsString(
                        TrafficSummary.summarize(lab.traffic.entries(), "v2"),
                    ) +
                    "\n```",
            )
        }
        report.write()
        lab.stop()
    }

    /** EV 숫자 id와 수강편람 강의 id. 클라이언트가 v1 응답에서 받아 캐시하는 값과 같다. */
    private fun sharedValues(): Map<String, String> {
        val ev = ParityEnvironment.evSource.jdbc
        val rich = lab.persona("rich")
        return mapOf(
            "lecture.os" to lab.seed.lecture("os"),
            "ev.lectureId" to
                ev
                    .queryForObject(
                        "SELECT id FROM lecture WHERE course_number = 'M1522.000800' ORDER BY id LIMIT 1",
                        Long::class.java,
                    )!!
                    .toString(),
            "ev.semesterLectureId" to
                ev
                    .queryForObject(
                        "SELECT sl.id FROM semester_lecture sl JOIN lecture l ON l.id = sl.lecture_id " +
                            "WHERE l.course_number = 'M1522.000800' AND sl.year = 2026 AND sl.semester = 3",
                        Long::class.java,
                    )!!
                    .toString(),
            "ev.evaluationId" to
                ev
                    .queryForObject(
                        "SELECT id FROM lecture_evaluation WHERE user_id = ? ORDER BY id LIMIT 1",
                        Long::class.java,
                        rich.userId,
                    )!!
                    .toString(),
            "ev.tagId" to ev.queryForObject("SELECT id FROM tag ORDER BY id LIMIT 1", Long::class.java)!!.toString(),
        )
    }

    /** 세션 유지 검사 대상: 로그인한 토큰으로 나가는 GET과 앱 기동 때 나가는 호출. */
    private fun replayable(endpoint: ManifestEndpoint): Boolean = endpoint.method == "GET" || endpoint.startup

    private fun requests(client: ClientManifest): List<ReplayRequest> =
        personas.flatMap { persona ->
            client.endpoints.filter(::replayable).mapNotNull { endpoint -> ReplayRequest.build(client, endpoint, persona, values) }
        }

    private fun finding(finding: Finding) {
        synchronized(report) { report.findings += finding }
    }

    // ---- 1. v1 ----

    @Test
    @Order(1)
    fun `v1 단계 - 매니페스트의 요청을 페르소나마다 보내 기준 응답을 남긴다`() {
        lab.traffic.marker("v1", "replay: v1 기준 응답")
        browser = BrowserCases(lab)
        browser.prepareOnV1()
        manifests.forEach { client -> requests(client).forEach { request -> v1Responses[request.key] = request.send(front) } }
        val broken = v1Responses.filter { (_, response) -> response.status >= 500 }
        report.note("v1 기준", "- 요청 ${v1Responses.size}개, v1 5xx ${broken.size}개")
        broken.keys.take(30).forEach { report.note("v1 기준", "  - v1 5xx: $it ${v1Responses[it]!!.body.take(150)}") }
        recordPasswordChangeOnV1()
    }

    /** v1에서 비밀번호를 바꾸면 이전 토큰이 어떻게 되는지(v2와 같은지 볼 기준). */
    private var v1OldTokenAfterPasswordChange: Int? = null

    private fun recordPasswordChangeOnV1() {
        val headers = android().headersFor(legacyApiKey("android"), null)
        val registered =
            front
                .call(
                    "POST",
                    "/v1/auth/register_local",
                    mapOf(
                        "id" to "replaypwv1",
                        "password" to "labpass12",
                        "email" to null,
                    ),
                    headers = headers,
                ).require2xx("가입")
        val oldToken = registered.text("token")
        val changed =
            front
                .call(
                    "PUT",
                    "/v1/user/password",
                    mapOf("old_password" to "labpass12", "new_password" to "labpass34"),
                    headers = android().headersFor(legacyApiKey("android"), oldToken),
                ).require2xx("v1 비밀번호 변경")
        val old = front.call("GET", "/v1/users/me", headers = android().headersFor(legacyApiKey("android"), oldToken))
        val new = front.call("GET", "/v1/users/me", headers = android().headersFor(legacyApiKey("android"), changed.text("token")))
        v1OldTokenAfterPasswordChange = old.json?.get("errcode")?.asInt() ?: old.status
        report.note("v1 기준", "- 비밀번호 변경 뒤 v1: 이전 토큰 HTTP ${old.status} ${old.body.take(80)}, 새 토큰 HTTP ${new.status}")
    }

    // ---- 2. down ----

    @Test
    @Order(2)
    fun `down 단계 - 앱 기동 요청이 받는 응답을 방식별로 남긴다`() {
        val lines = mutableListOf<String>()
        DownMode.entries.forEach { mode ->
            lab.down(mode)
            manifests.forEach { client ->
                val persona = lab.persona("rich")
                client.endpoints.filter { it.startup }.mapNotNull { ReplayRequest.build(client, it, persona, values) }.forEach { request ->
                    val started = System.nanoTime()
                    val outcome =
                        try {
                            val response =
                                front.call(
                                    request.method,
                                    request.path,
                                    request.body,
                                    null,
                                    request.headers,
                                    Duration.ofSeconds(5),
                                )
                            "HTTP ${response.status} ${response.headers["content-type"]?.firstOrNull() ?: ""} `${response.body.take(40)}`"
                        } catch (e: java.io.IOException) {
                            e.javaClass.simpleName + (e.message?.let { ": ${it.take(60)}" } ?: "")
                        }
                    val ms = (System.nanoTime() - started) / 1_000_000
                    lines += "| ${mode.name} | ${client.client} | ${request.endpoint.method} ${request.endpoint.path} | $outcome | $ms |"
                }
            }
        }
        lab.backToV1()
        val table = listOf("| 방식 | 클라이언트 | 요청 | 받은 것 | ms |", "|---|---|---|---|---|") + lines
        Files.createDirectories(report.dir)
        Files.writeString(report.dir.resolve("down-phase.md"), "# down 단계에서 앱 기동 요청이 받는 것\n\n" + table.joinToString("\n") + "\n")
        report.note("down 단계", "- ${lines.size}개 요청, 표는 down-phase.md")
        assertTrue(lines.filter { it.startsWith("| UNAVAILABLE_503") }.all { it.contains("HTTP 503") }, "503 방식은 모두 503이어야 한다")
        assertTrue(lines.filter { it.startsWith("| REFUSED") }.all { it.contains("ConnectException") }, "refused 방식은 연결 거부여야 한다")
        assertTrue(lines.filter { it.startsWith("| RESET") }.none { it.contains("HTTP ") }, "reset 방식은 HTTP 응답이 없어야 한다")
    }

    // ---- 3. 컷오버 ----

    @Test
    @Order(3)
    fun `컷오버 - v1을 내리고 그 순간의 데이터를 이관해 v2를 띄운다`() {
        val migration = lab.cutover()
        report.note("컷오버", "- ${labJson.writeValueAsString(migration)}")
        assertNull(migration.failure, "이관 실패")
        assertEquals("v2", lab.phase)
    }

    // ---- 4. 세션 유지, 디코더, v1 대비 ----

    @TestFactory
    @Order(4)
    fun `v2 - 컷오버 전 토큰으로 모든 페르소나의 앱 요청이 그 클라이언트가 받을 수 있는 응답을 받는다`(): List<DynamicTest> =
        manifests.map { client ->
            DynamicTest.dynamicTest(client.client) {
                val unexpected = mutableListOf<Finding>()
                requests(client).forEach { request ->
                    val response = request.send(front)
                    record(request, response)
                    check(client, request, v1Responses[request.key], response).forEach {
                        finding(it)
                        unexpected += it
                    }
                }
                if (unexpected.isNotEmpty()) {
                    fail(
                        "${client.client}: v1과 다른 곳 ${unexpected.size}건\n" + unexpected.take(40).joinToString("\n") { it.line() },
                    )
                }
            }
        }

    /** 앱이 캐시하는 id가 나오는 엔드포인트(시간표, 친구, 테마, 내 정보, 북마크, 알림, 빈자리 알림). 순서도 앱이 그대로 보여 준다. */
    private val cachedIdEndpoints =
        Regex(
            """^/v1/(tables(/\{[^}]+})?|tables/recent|friends|themes|users/me|user/info|bookmarks|notification|vacancy-notifications/lectures)$""",
        )

    /** 이슈 아님으로 정한 id 차이를 비교 전에 걷어 낸다. */
    private fun withoutAcceptedIdDiffs(
        path: String,
        v1: JsonNode,
        v2: JsonNode,
    ): Pair<JsonNode, JsonNode> =
        when (path) {
            // 친구 순서: v1 순서는 상대 사용자를 _id $in 으로 조회해 ObjectId 오름차순으로 나온 부산물이다. ObjectId는 정리 대상이라
            // 맞추지 않기로 했다(2026-12-14). 순서는 보지 않고 id만 본다.
            "/v1/friends" -> sortedBy(v1, "content", "userId") to sortedBy(v2, "content", "userId")
            // 수강편람에서 사라진 강의(시드 lecture:gone)의 북마크는 v2가 의도적으로 내려주지 않는다.
            "/v1/bookmarks" -> {
                val gone = lab.seed.aliases["lecture:gone"]
                (if (gone == null) v1 else filtered(v1, "lectures") { it.path("_id").asString() != gone }) to v2
            }
            else -> v1 to v2
        }

    private fun sortedBy(
        node: JsonNode,
        field: String,
        key: String,
    ): JsonNode = replaced(node, field) { items -> items.sortedBy { it.path(key).toString() } }

    private fun filtered(
        node: JsonNode,
        field: String,
        keep: (JsonNode) -> Boolean,
    ): JsonNode = replaced(node, field) { items -> items.filter(keep) }

    private fun replaced(
        node: JsonNode,
        field: String,
        change: (List<JsonNode>) -> List<JsonNode>,
    ): JsonNode {
        if (!node.isObject || !node.path(field).isArray) return node
        val copy = node.deepCopy() as tools.jackson.databind.node.ObjectNode
        copy.set(field, labJson.createArrayNode().addAll(change(node.path(field).values().toList())))
        return copy
    }

    private fun normalize(path: String) = path.replace(Regex("""\[\d+]"""), "[*]")

    private fun check(
        client: ClientManifest,
        request: ReplayRequest,
        v1: LabResponse?,
        original: LabResponse,
    ): List<Finding> {
        // v2 정적 페이지는 같은 호스트의 새 경로로 301을 준다. 웹뷰는 따라가므로 따라간 결과로 본다.
        val location =
            original.headers.entries
                .firstOrNull { it.key.equals("location", true) }
                ?.value
                ?.firstOrNull()
        val v2 =
            if (original.status in 300..399 && location != null && location.startsWith("/")) {
                front.call("GET", location, headers = request.headers)
            } else {
                original
            }
        val out = mutableListOf<Finding>()

        fun add(
            check: String,
            detail: String,
        ) {
            out +=
                Finding(
                    check,
                    client.client,
                    request.persona.name,
                    request.label,
                    detail,
                    v1?.let {
                        "${it.status} ${it.body.take(200)}"
                    },
                    "${v2.status} ${v2.body.take(200)}",
                )
        }
        val errcode = v2.json?.get("errcode")?.asInt()
        val v1Errcode = v1?.json?.get("errcode")?.asInt()
        val v1Broken = v1 != null && v1.status >= 500
        if (errcode in setOf(0x2000, 0x2001, 0x2002) &&
            errcode != v1Errcode
        ) {
            add("auth", "errcode $errcode (HTTP ${v2.status}) — 이 앱은 로그아웃되거나 막힌다")
        }
        if (v2.status >= 500) add("5xx", "HTTP ${v2.status}")
        if (v2.status in setOf(404, 405) && v1?.status != v2.status && !v1Broken) add("not-served", "HTTP ${v2.status} (v1 ${v1?.status})")
        if (v1 != null &&
            !v1Broken &&
            (v1.status in 200..299) != (v2.status in 200..299) &&
            v2.status !in setOf(404, 405) &&
            v2.status < 500
        ) {
            add("status", "v1 ${v1.status} → v2 ${v2.status} errcode=$errcode")
        }
        if (v2.status in 200..299) {
            val body = v2.json
            val v1Body = v1?.takeIf { it.status in 200..299 }?.json
            val success = request.endpoint.success
            if (success != null &&
                v2.status !in success &&
                v1?.status != v2.status
            ) {
                add("success-status", "${v2.status}는 앱이 성공으로 받지 않는다(받는 것: $success)")
            }
            val lenient = client.platform == "android"

            // v1 응답도 같은 자리(배열 인덱스까지 같은 경로)에서 같은 규칙을 어기면 v2 문제가 아니라 매니페스트나 클라이언트의
            // 기존 사정이다. 리포트에만 남긴다. 인덱스를 지우면 직접 만든 강의(v1도 instructor 없음)가 같은 시간표의 다른 강의 결함을 가린다.
            fun decoded(
                kind: String,
                violations: (JsonNode) -> List<Violation>,
            ) {
                if (body == null) return
                val before =
                    v1Body
                        ?.let(violations)
                        .orEmpty()
                        .map { it.path + it.problem.substringBefore(':') }
                        .toSet()
                violations(body).forEach { violation ->
                    if (violation.path + violation.problem.substringBefore(':') in before) {
                        synchronized(report) {
                            report.note(
                                "v1도 같은 디코더 위반(v2 문제 아님)",
                                "- ${client.client} ${request.endpoint.method} ${request.endpoint.path} ${normalize(
                                    violation.path,
                                )}: ${violation.problem}",
                            )
                        }
                    } else {
                        add(kind, "${violation.path}: ${violation.problem}")
                    }
                }
            }
            if (request.endpoint.fields.isNotEmpty()) decoded("decode") { FieldChecks.check(it, request.endpoint.fields, lenient) }
            if (client.platform == "ios" && request.endpoint.spec != null && request.endpoint.path.startsWith("/v1")) {
                val spec = OpenApiCheck(ClientManifest.spec(request.endpoint.spec))
                decoded("openapi") { spec.check(request.endpoint.name, v2.status, it) }
            }
            if (v1Body != null && body != null && cachedIdEndpoints.matches(request.endpoint.path)) {
                val (expected, actual) = withoutAcceptedIdDiffs(request.endpoint.path, v1Body, body)
                IdContinuity.compare(expected, actual).forEach { add("id", "${it.path}: ${it.problem}") }
            }
        }
        return out
    }

    /** 기동 직후 호출의 v2 응답 바디를 남긴다. 실제 클라이언트 디코더(Moshi, Swift 생성 타입)에 넣어 보는 별도 작업의 입력이다. */
    private fun record(
        request: ReplayRequest,
        response: LabResponse,
    ) {
        if (!request.endpoint.startup) return
        val dir = lab.config.outDir.resolve("responses/${request.persona.name}/${request.client.client}")
        Files.createDirectories(dir)
        val name = request.endpoint.name.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        Files.writeString(
            dir.resolve("$name.json"),
            labJson.writerWithDefaultPrettyPrinter().writeValueAsString(
                mapOf(
                    "request" to "${request.method} ${request.path}",
                    "status" to response.status,
                    "body" to (response.json ?: response.body),
                ),
            ),
        )
    }

    // ---- 5. 클라이언트별 함정 ----

    private fun android() = manifests.first { it.client == "android-3.13.2" }

    private fun headers(
        client: ClientManifest,
        token: String?,
    ) = client.headersFor(legacyApiKey(client.apiKeyPlatform), token)

    @Test
    @Order(5)
    fun `Android 콜드 스타트 - 모든 페르소나의 마지막 시간표와 최근 시간표가 10초 안에 디코딩 가능한 200이다`() {
        val client = android()
        val endpoints = client.endpoints.filter { it.method == "GET" && (it.path == "/v1/tables/{id}" || it.path == "/v1/tables/recent") }
        val problems =
            personas.flatMap { persona ->
                endpoints.mapNotNull { ReplayRequest.build(client, it, persona, values) }.flatMap { request ->
                    val started = System.nanoTime()
                    val response = request.send(front)
                    val ms = (System.nanoTime() - started) / 1_000_000
                    val issues = mutableListOf<String>()
                    if (response.status != 200) issues += "HTTP ${response.status} ${response.body.take(120)}"
                    if (ms > 10_000) issues += "${ms}ms"
                    response.json?.let { body ->
                        FieldChecks.check(body, request.endpoint.fields, lenientMoshi = true).forEach {
                            issues +=
                                "${it.path}: ${it.problem}"
                        }
                    }
                    issues.map { "${persona.name} ${request.label}: $it" }
                }
            }
        assertEquals(emptyList<String>(), problems, "Android 3.12.4+는 둘 다 실패하면 로그인을 지운다")
    }

    @Test
    @Order(5)
    fun `PC 웹 - 수강편람 목록이 토큰과 함께 200이다(다른 인증 실패는 화면이 스피너에 멈춘다)`() {
        val client = manifests.first { it.client == "web-pc" }
        personas.forEach { persona ->
            val response = front.call("GET", "/v1/course_books", headers = headers(client, persona.token))
            assertEquals(200, response.status, "${persona.name}: ${response.body.take(200)}")
        }
    }

    @Test
    @Order(5)
    fun `테마 마켓 - users me의 id와 테마의 userId가 v1과 같은 표현이다`() {
        val client = manifests.first { it.client == "web-theme-market" }
        val rich = lab.persona("rich")
        val me = front.call("GET", "/v1/users/me", headers = headers(client, rich.token)).require2xx("users/me").json!!
        assertEquals(rich.userId, me.path("id").asString(), "users/me id가 v1 ObjectId가 아니다")
        val mine = front.call("GET", "/v1/themes", headers = headers(client, rich.token)).require2xx("themes").json!!
        val published = mine.values().filter { it.path("isCustom").asBoolean(false) && it.path("status").asString() == "PUBLISHED" }
        assertTrue(published.isNotEmpty(), "rich의 공개 테마가 없다")
        published.forEach {
            assertEquals(me.path("id").asString(), it.path("userId").asString(), "테마 userId와 users/me id가 다르면 테마 마켓이 내 테마를 못 알아본다")
        }
    }

    /**
     * 강의평 웹은 강의·강의평 id를 `Number(...)`로 쓰고 URL에 남기며, 앱은 시간표 강의의 `snuttEvLecture.evLectureId`로 강의평 웹을 연다.
     * 그래서 EV 강의 id, 강의평 id, evLectureId는 숫자이고 v1과 같아야 한다. 태그 id는 이름으로 맞춰 본다(그룹 순서는 parity가 허용한 차이).
     * semester_lecture id는 이관이 새로 매긴다(parity allowed-diffs, 같은 응답 안에서만 쓰인다).
     */
    @Test
    @Order(5)
    fun `강의평 웹 - EV 강의 id, 강의평 id, 태그 id, 시간표 강의의 evLectureId가 숫자이고 v1과 같다`() {
        val problems = mutableListOf<String>()
        v1Responses.filterKeys { it.startsWith("web-ev|rich|") || it.startsWith("android-3.13.2|rich|") }.forEach { (key, v1Response) ->
            val (clientName, personaName, endpointName) = key.split("|")
            val client = manifests.first { it.client == clientName }
            val endpoint = client.endpoints.first { it.name == endpointName }
            if (endpoint.method != "GET" || !(endpoint.path.contains("ev") || endpoint.path.startsWith("/v1/tables"))) return@forEach
            val request = ReplayRequest.build(client, endpoint, lab.persona(personaName), values) ?: return@forEach
            val left = v1Response.json ?: return@forEach
            val right = request.send(front).json ?: return@forEach
            if (endpoint.path.contains("/tags/")) {
                val before = tagIds(left)
                val after = tagIds(right)
                before.forEach { (name, id) -> if (after[name] != id) problems += "${request.label} 태그 $name: v1=$id v2=${after[name]}" }
            } else {
                evIds(left, right, "$").forEach { problems += "${request.label} $it" }
            }
        }
        problems.forEach { finding(Finding("ev-id", "web-ev", "rich", "", it)) }
        assertEquals(emptyList<String>(), report.findings.filter { it.check == "ev-id" }.map { it.detail })
    }

    private fun tagIds(node: JsonNode): Map<String, Long> {
        val out = linkedMapOf<String, Long>()

        fun walk(current: JsonNode) {
            if (current.isObject &&
                current.has("name") &&
                current.path("id").isNumber &&
                !current.has("tags")
            ) {
                out[current.path("name").asString()] = current.path("id").asLong()
            }
            current.values().forEach(::walk)
        }
        walk(node)
        return out
    }

    private val evMainTagsMissingInSeed = setOf("교양")

    private val evIdKeys = setOf("id", "lecture_id", "lectureId", "evLectureId", "evaluation_id")

    private fun evIds(
        v1: JsonNode,
        v2: JsonNode,
        at: String,
    ): List<String> =
        when {
            v1.isObject ->
                v1.properties().flatMap { (key, child) ->
                    val other = v2.get(key)
                    if (key in evIdKeys && child.isNumber && !at.contains("semester_lectures")) {
                        if (other == null ||
                            !other.isNumber ||
                            other.asLong() != child.asLong()
                        ) {
                            listOf("$at.$key: v1=$child v2=$other")
                        } else {
                            emptyList()
                        }
                    } else if (other != null) {
                        evIds(child, other, "$at.$key")
                    } else {
                        emptyList()
                    }
                }
            v1.isArray -> v1.values().mapIndexedNotNull { i, child -> v2.get(i)?.let { evIds(child, it, "$at[$i]") } }.flatten()
            else -> emptyList()
        }

    @Test
    @Order(5)
    fun `브라우저가 찾은 차이 - 이관된 강의 색, 팔레트 밖 색 번호, 검색 결과 빈 필드, 강의평 메인 태그, 내 테마 게시 정보, 마스킹 이메일 재설정`() {
        val found = browser.onV2().toMutableList()
        // d. 강의평 웹 메인 태그
        v1Responses.filterKeys { it.startsWith("web-ev|rich|") && it.endsWith("GET /ev-service/v1/tags/main") }.forEach { (key, v1) ->
            val names = { node: JsonNode? ->
                node
                    ?.path("tags")
                    ?.values()
                    ?.map { it.path("name").asString() }
                    .orEmpty()
            }
            val (clientName, _, endpointName) = key.split("|")
            val client = manifests.first { it.client == clientName }
            val v2 =
                ReplayRequest
                    .build(
                        client,
                        client.endpoints.first { it.name == endpointName },
                        lab.persona("rich"),
                        values,
                    )!!
                    .send(front)
                    .json
            // 교양(main 그룹, id 317, ordering 2)은 dev EV DB(snutt_dev.tag)에 실제로 있고 v2 하드코딩과 같다. lab의 v1 EV 시드(ev-seed/tag.csv)에만 빠져 있다.
            (names(v2) - names(v1.json).toSet() - evMainTagsMissingInSeed).forEach {
                found +=
                    Finding("ev-tag", "web-ev", "rich", "GET /ev-service/v1/tags/main", "v2에만 있는 태그: $it")
            }
        }
        // e. 내 테마 목록의 게시 정보. v1은 내 테마 경로에서 publishInfo를 늘 null로 줬다.
        // 테마마켓 웹은 publishInfo가 있으면 게시한 내 테마 시트 제목을 테마 이름 대신 게시명으로 그리므로 v2도 비워야 한다.
        val v1Themes =
            v1Responses.entries
                .first {
                    it.key.startsWith(
                        "web-theme-market|rich|",
                    ) &&
                        it.key.endsWith("GET /v1/themes")
                }.value.json!!
        val v2Themes =
            front
                .call(
                    "GET",
                    "/v1/themes",
                    headers =
                        headers(
                            manifests.first {
                                it.client == "web-theme-market"
                            },
                            lab.persona("rich").token,
                        ),
                ).json!!
        v2Themes.values().filter { it.has("publishInfo") }.forEach { theme ->
            val before = v1Themes.values().firstOrNull { it.path("id") == theme.path("id") }
            if (before != null && !before.has("publishInfo") && !theme.path("publishInfo").isNull) {
                found +=
                    Finding(
                        "theme-publish-info",
                        "web-theme-market",
                        "rich",
                        "GET /v1/themes",
                        "${theme.path("name").asString()}: v2에만 publishInfo ${theme.path("publishInfo")}",
                    )
            }
        }
        found.forEach(::finding)
        report.note("브라우저가 찾은 차이", found.joinToString("\n") { "- ${it.line()}" })
        val checks = setOf("color-migrated", "color-put", "search-fields", "ev-tag", "reset-masked", "theme-publish-info")
        assertEquals(emptyList<String>(), report.findings.filter { it.check in checks }.map { it.line() })
    }

    // ---- 6. 이어 쓰기: 컷오버 전 데이터를 옛 경로로 고치고 지운다 ----

    @Test
    @Order(6)
    fun `이어 쓰기 - 컷오버 전 시간표, 강의, 테마, 북마크, 빈자리 알림, 친구, 강의평을 옛 경로로 고치고 지운다`() {
        val client = android()
        val rich = lab.persona("rich")
        val h = headers(client, rich.token)

        fun call(
            method: String,
            path: String,
            body: Any? = null,
        ): LabResponse = front.call(method, path, body, headers = h)
        val main = values.lastViewedTimetable(rich)!!["id"] as String
        val failures = mutableListOf<String>()

        fun expect2xx(
            what: String,
            response: LabResponse,
        ) {
            if (response.status !in 200..299) failures += "$what: HTTP ${response.status} ${response.body.take(200)}"
        }
        expect2xx("시간표 이름 바꾸기", call("PUT", "/v1/tables/$main", mapOf("title" to "컷오버 뒤 이름")))
        val table = call("GET", "/v1/tables/$main").json!!
        if (table.path("title").asString() != "컷오버 뒤 이름") failures += "이름이 바뀌지 않았다"
        expect2xx("강의 추가", call("POST", "/v1/tables/$main/lecture/${lab.seed.lecture("online")}", emptyMap<String, Any>()))
        val custom = table.path("lecture_list").values().first { it.path("course_title").asString() == "동아리 회의" }
        expect2xx(
            "직접 만든 강의 수정",
            call(
                "PUT",
                "/v1/tables/$main/lecture/${custom.path("_id").asString()}",
                mapOf(
                    "course_title" to "동아리 회의(수정)",
                ),
            ),
        )
        expect2xx("직접 만든 강의 삭제", call("DELETE", "/v1/tables/$main/lecture/${custom.path("_id").asString()}"))
        val lastYear = rich.timetables.first { it["year"] == 2025 }["id"] as String
        expect2xx("지난 학기 시간표 삭제", call("DELETE", "/v1/tables/$lastYear"))
        expect2xx("받은 테마 삭제", call("DELETE", "/v1/themes/${rich.ids["downloadedThemeId"]}"))
        expect2xx("내 테마 수정", call("PATCH", "/v1/themes/${rich.ids["customThemeId"]}", mapOf("name" to "랩 테마(수정)")))
        expect2xx(
            "북마크 빼기",
            front.call("DELETE", "/v1/bookmarks/lecture", mapOf("lecture_id" to lab.seed.lecture("writing")), headers = h),
        )
        expect2xx("빈자리 알림 끄기", call("DELETE", "/v1/vacancy-notifications/lectures/${rich.ids["vacancyLectureId"]}"))
        expect2xx("친구 표시 이름", call("PATCH", "/v1/friends/${rich.ids["friendId:friend"]}/display-name", mapOf("displayName" to "새이름")))
        expect2xx("친구 시간표", call("GET", "/v1/friends/${rich.ids["friendId:friend"]}/primary-table?semester=3&year=2026"))
        expect2xx("받은 친구 요청 수락", call("POST", "/v1/friends/${rich.ids["pendingFriendId:multi"]}/accept"))
        val evaluationId = values.shared.getValue("ev.evaluationId")
        expect2xx(
            "강의평 수정",
            call(
                "PATCH",
                "/v1/ev-service/v1/evaluations/$evaluationId",
                mapOf(
                    "content" to "컷오버 뒤에 고친 강의평입니다. 충분히 긴 내용입니다.",
                    "grade_satisfaction" to 3.0,
                    "teaching_skill" to 3.0,
                    "gains" to 3.0,
                    "life_balance" to 3.0,
                    "rating" to 3.0,
                ),
            ),
        )
        expect2xx("강의평 삭제", call("DELETE", "/v1/ev-service/v1/evaluations/$evaluationId"))
        assertEquals(emptyList<String>(), failures)
    }

    // ---- 7. 링크 ----

    @Test
    @Order(7)
    fun `링크 - v1이 발급한 친구 초대 링크를 v2가 받는다`() {
        val token =
            lab.seed.links.friendLinkTokens
                .getValue("rich")
        val newbie = lab.persona("newbie")
        val response = front.call("POST", "/v1/friends/accept-link/$token", null, headers = headers(android(), newbie.token))
        if (response.status !in 200..299) {
            val finding =
                Finding(
                    "friend-link",
                    "android-3.13.2",
                    "newbie",
                    "POST /v1/friends/accept-link/{v1 token}",
                    "HTTP ${response.status} ${response.body.take(200)}",
                )
            finding(finding)
            fail(finding.line())
        }
    }

    @Test
    @Order(7)
    fun `링크 - 컷오버 전 알림의 딥링크가 v1과 같고 그 안의 id가 v1 경로로 열린다`() {
        val rich = lab.persona("rich")
        val h = headers(android(), rich.token)
        val v2Links =
            front.call("GET", "/v1/notification?offset=0&limit=50", headers = h).json!!.values().mapNotNull {
                it
                    .path("deeplink")
                    .takeIf { d ->
                        d.isString
                    }?.asString()
            }
        val v1Links =
            lab.seed.links.notificationDeeplinks
                .getValue("rich")
        val problems = mutableListOf<String>()
        if (v1Links.toSet() != v2Links.toSet()) {
            problems += "deeplink가 바뀌었다: v1=${v1Links.sorted()} v2=${v2Links.sorted()}"
        }
        v2Links.forEach { link -> problems += Deeplinks.problems(link, front, h, android()) }
        problems.forEach { finding(Finding("deeplink", "android-3.13.2", "rich", "GET /v1/notification", it)) }
        val unexpected = report.findings.filter { it.check == "deeplink" }
        assertEquals(emptyList<String>(), unexpected.map { it.detail })
    }

    @Test
    @Order(7)
    fun `링크 - v2가 만드는 푸시 url_scheme이 구 앱이 읽는 형식이다`() {
        val rich = lab.persona("rich")
        val h = headers(android(), rich.token)
        val since = Captures.pushes.maxOfOrNull { it.seq } ?: 0
        lab.triggerVacancy("rich")
        lab.triggerFriendRequest("newbie", "rich")
        Thread.sleep(500)
        val pushes = Captures.pushes.filter { it.seq > since && it.server == "v2" }
        report.note("v2 푸시", pushes.joinToString("\n") { "- ${it.registrationId} ${it.title} url_scheme=${it.urlScheme} data=${it.data}" })
        assertTrue(pushes.isNotEmpty(), "v2 푸시가 잡히지 않았다")
        val v1Schemes =
            Captures.pushes
                .filter { it.server == "v1" }
                .mapNotNull { it.urlScheme }
                .toSet()
        val problems =
            pushes.flatMap { push ->
                val scheme = push.urlScheme ?: return@flatMap listOf("${push.title}: url_scheme 없음")
                Deeplinks.problems(scheme, front, h, android())
            }
        problems.forEach { finding(Finding("push", "android-3.13.2", "rich", "push url_scheme", it)) }
        // 서버가 v1과 같은 사건에 같은 url_scheme을 만든다(친구 요청).
        val friend = pushes.firstOrNull { it.urlScheme?.contains("friends") == true }?.urlScheme
        if (friend != null &&
            v1Schemes.none { it == friend }
        ) {
            finding(Finding("push", "android-3.13.2", "rich", "친구 요청 푸시", "v1 $v1Schemes, v2 $friend"))
        }
        assertEquals(emptyList<String>(), report.findings.filter { it.check == "push" }.map { it.detail })
    }

    @Test
    @Order(7)
    fun `링크 - v2가 구 앱에 만드는 시간표 강의, 북마크, 일기장 딥링크의 id와 파라미터가 v1 형식이다`() {
        val rich = lab.persona("rich")
        val h = headers(android(), rich.token)
        val generated = Deeplinks.generatedByV2(lab, rich)
        report.note("v2 딥링크", generated.joinToString("\n") { "- $it" })
        generated.forEach { labeled ->
            Deeplinks.problems(labeled.substringAfter(':'), front, h, android()).forEach {
                finding(Finding("v2-deeplink", "android-3.13.2", "rich", labeled.substringBefore(':'), it))
            }
        }
        assertEquals(
            emptyList<String>(),
            report.findings.filter { it.check == "v2-deeplink" }.map { it.line() },
        )
    }

    @Test
    @Order(7)
    fun `서버가 주는 URL - 약관, 개인정보, 회원 페이지와 설정, 강의계획서 URL이 v1과 같다`() {
        val problems = mutableListOf<String>()
        listOf("/terms_of_service", "/privacy_policy", "/member").forEach { path ->
            var response = front.call("GET", path, headers = headers(android(), null))
            val location =
                response.headers.entries
                    .firstOrNull { it.key.equals("location", true) }
                    ?.value
                    ?.firstOrNull()
            if (response.status in 300..399 && location != null) {
                report.note("서버가 주는 URL", "- $path → HTTP ${response.status} Location: $location (웹뷰가 따라간다)")
                response = front.call("GET", location, headers = headers(android(), null))
            }
            if (response.status != 200 ||
                !response.body.contains("<html", ignoreCase = true)
            ) {
                problems += "$path: HTTP ${response.status} ${response.body.take(80)}"
            }
        }
        val compared =
            v1Responses.filterKeys { key ->
                key.contains("|rich|") &&
                    (key.endsWith("GET /v1/configs") || key.endsWith("GET /v1/popups") || key.contains("course_books/official"))
            }
        compared.forEach { (key, v1) ->
            val (clientName, _, endpointName) = key.split("|")
            val client = manifests.first { it.client == clientName }
            val request = ReplayRequest.build(client, client.endpoints.first { it.name == endpointName }, lab.persona("rich"), values)!!
            val v2 = request.send(front)
            if (v1.json?.toString() != v2.json?.toString()) problems += "$key: v1=${v1.body.take(300)} v2=${v2.status} ${v2.body.take(300)}"
        }
        problems.forEach { finding(Finding("server-url", "*", "rich", "", it)) }
        assertEquals(
            emptyList<String>(),
            report.findings.filter { it.check == "server-url" }.map { it.detail },
        )
    }

    // ---- 8. 컷오버 뒤 새 세션 ----

    @Test
    @Order(8)
    fun `새 세션 - 로컬 로그인, 로그아웃, 가입, 비밀번호 변경, 아이디 찾기, 비밀번호 재설정, 이메일 인증, 소셜 로그인, 탈퇴`() {
        val client = android()
        val anonymous = headers(client, null)
        val problems = mutableListOf<String>()

        fun expect(
            what: String,
            response: LabResponse,
            status: IntRange = 200..299,
        ): LabResponse {
            if (response.status !in status) problems += "$what: HTTP ${response.status} ${response.body.take(200)}"
            return response
        }
        val rich = lab.persona("rich")
        val login =
            expect(
                "로컬 로그인",
                front.call("POST", "/v1/auth/login_local", mapOf("id" to rich.localId, "password" to rich.password), headers = anonymous),
            )
        login.json?.let { body ->
            if (body.path("user_id").asString() != rich.userId) problems += "로그인 user_id가 v1 ObjectId가 아니다: ${body.path("user_id")}"
            val token = body.path("token").asString()
            expect("새 토큰으로 시간표", front.call("GET", "/v1/tables", headers = headers(client, token)))
        }
        expect("로그인 뒤에도 이전 토큰", front.call("GET", "/v1/tables", headers = headers(client, rich.token)))

        val registered =
            expect(
                "가입",
                front.call(
                    "POST",
                    "/v1/auth/register_local",
                    mapOf(
                        "id" to "replaynew",
                        "password" to "labpass12",
                        "email" to "replaynew@snu.ac.kr",
                    ),
                    headers = anonymous,
                ),
            )
        val newToken = registered.json?.path("token")?.asString()
        if (newToken != null) {
            expect("가입 토큰으로 시간표", front.call("GET", "/v1/tables/recent", headers = headers(client, newToken)), 200..404)
            expect(
                "로그아웃",
                front.call(
                    "POST",
                    "/v1/auth/logout",
                    mapOf(
                        "user_id" to registered.json!!.path("user_id").asString(),
                        "registration_id" to "fcm-replay",
                    ),
                    headers = headers(client, newToken),
                ),
            )
            expect("탈퇴", front.call("DELETE", "/v1/user/account", headers = headers(client, newToken)))
            val after = front.call("GET", "/v1/users/me", headers = headers(client, newToken))
            if (after.json?.get("errcode")?.asInt() !=
                0x2002
            ) {
                problems += "탈퇴 뒤 토큰: v1은 errcode 8194, v2 HTTP ${after.status} ${after.body.take(100)}"
            }
        }

        val friend = lab.persona("friend")
        val changed =
            expect(
                "비밀번호 변경",
                front.call(
                    "PUT",
                    "/v1/user/password",
                    mapOf(
                        "old_password" to friend.password,
                        "new_password" to "labpass34",
                    ),
                    headers = headers(client, friend.token),
                ),
            )
        changed.json?.path("token")?.asString()?.let { token ->
            expect("변경 응답 토큰", front.call("GET", "/v1/users/me", headers = headers(client, token)))
        }
        val old = front.call("GET", "/v1/users/me", headers = headers(client, friend.token))
        val v2OldToken = old.json?.get("errcode")?.asInt() ?: old.status
        if (v2OldToken != v1OldTokenAfterPasswordChange) problems += "비밀번호 변경 뒤 이전 토큰: v1 $v1OldTokenAfterPasswordChange, v2 $v2OldToken"
        report.note("새 세션", "- 비밀번호 변경 뒤 이전 토큰: v1 $v1OldTokenAfterPasswordChange, v2 $v2OldToken")

        val mailsBefore = Captures.mails.size
        expect("아이디 찾기", front.call("POST", "/v1/auth/id/find", mapOf("email" to rich.email), headers = anonymous))
        Thread.sleep(300)
        if (Captures.mails.drop(mailsBefore).none { it.to == rich.email && it.html.contains(rich.localId!!) }) {
            problems +=
                "아이디 찾기 메일에 아이디가 없다"
        }

        // 비밀번호 재설정은 v1·v2 모두 인증된 이메일만 받는다. 이메일이 인증된 시드 사용자 alice로 본다.
        val alice = lab.persona("seed-alice")
        val aliceEmail = "alice@snu.ac.kr"
        expect(
            "비밀번호 재설정: 이메일 확인",
            front.call("POST", "/v1/auth/password/reset/email/check", mapOf("user_id" to alice.localId), headers = anonymous),
        )
        val resetSince = Captures.mails.size
        expect(
            "비밀번호 재설정: 메일",
            front.call("POST", "/v1/auth/password/reset/email/send", mapOf("user_email" to aliceEmail), headers = anonymous),
        )
        Thread.sleep(300)
        val candidates =
            Captures.mails
                .drop(resetSince)
                .filter { it.to == aliceEmail }
                .flatMap { Captures.codeCandidates(it.html) }
        val resetCode =
            candidates.firstOrNull { code ->
                front
                    .call(
                        "POST",
                        "/v1/auth/password/reset/verification/code",
                        mapOf("user_id" to alice.localId, "code" to code),
                        headers = anonymous,
                    ).status in
                    200..299
            }
        if (resetCode == null) {
            problems += "비밀번호 재설정 코드가 확인되지 않는다(후보 $candidates)"
        } else {
            expect(
                "비밀번호 재설정",
                front.call(
                    "POST",
                    "/v1/auth/password/reset",
                    mapOf(
                        "user_id" to alice.localId,
                        "password" to "labpass56",
                        "code" to resetCode,
                    ),
                    headers = anonymous,
                ),
            )
            expect(
                "새 비밀번호로 로그인",
                front.call("POST", "/v1/auth/login_local", mapOf("id" to alice.localId, "password" to "labpass56"), headers = anonymous),
            )
        }

        val unverified = lab.persona("unverified")
        val verifySince = Captures.mails.size
        expect(
            "이메일 인증 메일",
            front.call(
                "POST",
                "/v1/user/email/verification",
                mapOf("email" to unverified.email),
                headers = headers(client, unverified.token),
            ),
        )
        val verifyCode = runCatching { lab.seed.waitForCode(unverified.email!!, verifySince) }.getOrNull()
        if (verifyCode == null) {
            problems += "이메일 인증 코드 메일이 없다"
        } else {
            expect(
                "이메일 인증 코드",
                front.call(
                    "POST",
                    "/v1/user/email/verification/code",
                    mapOf("code" to verifyCode),
                    headers = headers(client, unverified.token),
                ),
            )
            val state = expect("이메일 인증 상태", front.call("GET", "/v1/user/email/verification", headers = headers(client, unverified.token)))
            if (state.json?.path("is_email_verified")?.asBoolean() != true) problems += "인증 뒤 상태: ${state.body}"
        }

        listOf("kakao", "google", "facebook", "apple").forEach { provider ->
            val persona = lab.persona(provider)
            val path = if (provider == "apple") "/v1/auth/login/apple" else "/v1/auth/login/$provider"
            val response =
                expect(
                    "$provider 로그인",
                    front.call("POST", path, mapOf("token" to persona.socialLoginTokens.getValue(provider)), headers = anonymous),
                )
            response.json?.let { body ->
                if (body.path("user_id").asString() !=
                    persona.userId
                ) {
                    problems += "$provider 로그인 user_id ${body.path("user_id")} ≠ ${persona.userId}(이관된 사용자가 아니라 새 계정)"
                }
                expect("$provider 로그인 토큰", front.call("GET", "/v1/tables", headers = headers(client, body.path("token").asString())))
            }
        }
        val facebookIdToken = lab.persona("facebook").socialLoginTokens.getValue("facebook-id-token")
        expect(
            "facebook id token 로그인",
            front.call("POST", "/v1/auth/login/facebook", mapOf("token" to facebookIdToken), headers = anonymous),
        )
        val multi = lab.persona("multi")
        val multiKakao =
            expect(
                "multi 카카오 로그인",
                front.call(
                    "POST",
                    "/v1/auth/login/kakao",
                    mapOf(
                        "token" to multi.socialLoginTokens.getValue("kakao"),
                    ),
                    headers = anonymous,
                ),
            )
        if (multiKakao.json?.path("user_id")?.asString() !=
            multi.userId
        ) {
            problems += "multi 카카오 로그인이 다른 계정으로 갔다: ${multiKakao.body.take(200)}"
        }

        problems.forEach { finding(Finding("session", client.client, "*", "", it)) }
        assertEquals(
            emptyList<String>(),
            report.findings.filter { it.check == "session" }.map { it.detail },
        )
    }

    @Test
    @Order(9)
    fun `트래픽 - v2 단계 기록이 남고 요약된다`() {
        val summary = TrafficSummary.summarize(lab.traffic.entries(), "v2")
        assertTrue((summary["total"] as Int) > 0)
    }
}

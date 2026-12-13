package com.wafflestudio.snutt.parity.cutover.replay

import com.wafflestudio.snutt.core.test.CutoverTest
import com.wafflestudio.snutt.parity.cutover.lab.CutoverLab
import com.wafflestudio.snutt.parity.cutover.lab.LabHttp
import com.wafflestudio.snutt.parity.env.ParityContainers
import com.wafflestudio.snutt.parity.env.ParityEnvironment
import com.wafflestudio.snutt.parity.scenario.legacyApiKey
import org.bson.Document
import org.bson.types.ObjectId
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.nio.file.Files

/**
 * 외부 덤프(운영 스냅샷)로 컷오버한 뒤 덤프의 모든 사용자에 대해 앱 기동에 꼭 필요한 응답을 본다. 시간표 하나라도 디코딩에 실패하면
 * 그 사용자는 Android 3.12.4+에서 로그아웃되므로 표본이 아니라 전수로 본다.
 *
 * `./gradlew cutoverTest -Dcutover.source.mongo-archive=… -Dcutover.source.ev-dump=… [-Dcutover.snapshot.max-users=N]`.
 * 덤프를 주지 않으면 건너뛴다. 결과는 `cutover/out/snapshot-<runId>.md`.
 */
@CutoverTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CutoverSnapshotTest {
    private lateinit var lab: CutoverLab

    @BeforeAll
    fun cutover() {
        assumeTrue(System.getProperty("cutover.source.mongo-archive") != null, "외부 덤프가 없다(-Dcutover.source.mongo-archive)")
        lab = CutoverLab()
        lab.start()
        assertNull(lab.cutover().failure)
    }

    @AfterAll
    fun stop() {
        if (this::lab.isInitialized) lab.stop()
    }

    @Test
    fun `덤프의 모든 사용자 - 시간표 목록, 최근 시간표, 각 시간표가 Android와 iOS 디코더를 만족한다`() {
        val front = LabHttp(lab.frontUrl, emptyMap())
        val android = ClientManifest.load("android-3.13.2")
        val ios = ClientManifest.load("ios-4.3.3")
        val ios311 = ClientManifest.load("ios-3.11.0")
        val iosSpec = OpenApiCheck(ClientManifest.spec(ios.spec!!))
        val users = lab.seed.dumpUsers(System.getProperty("cutover.snapshot.max-users", "${Int.MAX_VALUE}").toInt())
        val timetables = ParityEnvironment.mongoClient.getDatabase(ParityContainers.MONGO_DATABASE).getCollection("timetables")
        val problems = mutableListOf<Finding>()
        users.forEach { (userId, token) ->
            val tableIds =
                timetables
                    .find(Document("user_id", ObjectId(userId)))
                    .projection(Document("_id", 1))
                    .map { it.getObjectId("_id").toHexString() }
                    .toList()
            val requests = listOf("/v1/tables/recent") + tableIds.map { "/v1/tables/$it" }
            requests.forEach { path ->
                val response = front.call("GET", path, headers = android.headersFor(legacyApiKey("android"), token))
                if (path == "/v1/tables/recent" && tableIds.isEmpty() && response.status == 404) return@forEach
                if (response.status != 200) {
                    problems += Finding("status", "*", userId, "GET $path", "HTTP ${response.status} ${response.body.take(120)}")
                    return@forEach
                }
                val body = response.json ?: return@forEach
                val endpoint = { client: ClientManifest ->
                    client.endpoints.first {
                        it.method == "GET" &&
                            it.path.matches(Regex(if (path.endsWith("recent")) "/v1/tables/recent" else "/v1/tables/\\{\\w+}"))
                    }
                }
                FieldChecks.check(body, endpoint(android).fields, lenientMoshi = true).forEach {
                    problems += Finding("decode", android.client, userId, "GET $path", "${it.path}: ${it.problem}")
                }
                FieldChecks.check(body, endpoint(ios311).fields).forEach {
                    problems +=
                        Finding("decode", ios311.client, userId, "GET $path", "${it.path}: ${it.problem}")
                }
                iosSpec.check(endpoint(ios).name, response.status, body).forEach {
                    problems +=
                        Finding("openapi", ios.client, userId, "GET $path", "${it.path}: ${it.problem}")
                }
            }
        }
        // 알려진 결함(known-failures.yml)은 실패 대신 리포트에만 남긴다. 덤프에는 v1 응답이 없어 v1도 같은 위반인지는 가리지 않는다.
        val known = KnownFailure.load()
        val (expected, unexpected) = problems.partition { finding -> known.any { it.matches(finding) } }
        val out = lab.config.outDir.resolve("snapshot-${lab.runId}.md")
        Files.createDirectories(out.parent)
        Files.writeString(
            out,
            "# 덤프 전수 검사\n\n- 사용자 ${users.size}명, 새 문제 ${unexpected.size}건, 알려진 결함 ${expected.size}건\n\n## 새 문제\n" +
                unexpected.joinToString("\n") { "- ${it.line()}" } + "\n\n## 알려진 결함\n" + expected.joinToString("\n") { "- ${it.line()}" } +
                "\n",
        )
        assertEquals(emptyList<String>(), unexpected.take(50).map { it.line() }, "새 문제 ${unexpected.size}건, $out")
    }
}

package com.wafflestudio.snutt.parity.cutover.replay

import com.wafflestudio.snutt.core.test.CutoverKnownFailure
import com.wafflestudio.snutt.parity.cutover.lab.CutoverLab
import com.wafflestudio.snutt.parity.cutover.lab.LabHttp
import com.wafflestudio.snutt.parity.scenario.legacyApiKey
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

/**
 * `cutover/known-failures.yml`의 v2 결함(accepted 아닌 항목)을 목록 없이 재현한다. 고쳐지기 전까지 실패한다.
 * lab을 띄워 v1 단계 값을 모은 뒤 컷오버하고, 각 테스트가 결함 하나를 본다. `./gradlew cutoverKnownFailureTest`.
 */
@CutoverKnownFailure
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CutoverKnownFailureTest {
    private lateinit var lab: CutoverLab
    private lateinit var front: LabHttp
    private lateinit var v1Deeplinks: List<String>

    @BeforeAll
    fun cutover() {
        lab = CutoverLab()
        lab.start()
        front = LabHttp(lab.frontUrl, emptyMap())
        v1Deeplinks =
            lab.seed.links.notificationDeeplinks
                .getValue("rich")
        assertNull(lab.cutover().failure)
    }

    @AfterAll
    fun stop() = lab.stop()

    private fun ios311(token: String?) = ClientManifest.load("ios-3.11.0").let { it.headersFor(legacyApiKey(it.apiKeyPlatform), token) }

    private fun android(token: String?) =
        ClientManifest.load("android-3.13.2").let { it.headersFor(legacyApiKey(it.apiKeyPlatform), token) }

    @Test
    fun `ios-3_11-unprefixed-paths - iOS 3_11_0이 v1 접두사 없이 부르는 경로를 v2가 받는다`() {
        val token = lab.persona("rich").token
        val statuses =
            listOf("/course_books", "/notification/count", "/tags/2026/3").associateWith { path ->
                front.call("GET", path, headers = ios311(token)).status
            }
        assertEquals(statuses.mapValues { 200 }, statuses)
    }

    @Test
    fun `ios-3_11-empty-instructor - 강사 미정 강의를 담은 시간표가 iOS 3_11_0 LectureDto를 만족한다`() {
        val friend = lab.persona("friend")
        val table = friend.timetables.first { it["primary"] == true }["id"]
        val body = front.call("GET", "/v1/tables/$table", headers = ios311(friend.token)).require2xx("시간표").json!!
        val missing =
            body
                .path("lecture_list")
                .values()
                .filter { !it.has("instructor") }
                .map { it.path("course_title").asString() }
        assertEquals(emptyList<String>(), missing, "instructor 키가 없는 강의")
    }

    @Test
    fun `notification-deeplink-v2-ids - 컷오버 전 알림의 deeplink가 v1과 같다`() {
        val rich = lab.persona("rich")
        val v2 =
            front
                .call("GET", "/v1/notification?offset=0&limit=50", headers = android(rich.token))
                .json!!
                .values()
                .mapNotNull { it.path("deeplink").takeIf { d -> d.isString }?.asString() }
        assertEquals(v1Deeplinks.filter { "Id=" in it }.sorted(), v2.filter { "Id=" in it }.sorted())
    }

    @Test
    fun `v1-friend-link - v1이 발급한 친구 초대 링크를 v2가 받는다`() {
        val token =
            lab.seed.links.friendLinkTokens
                .getValue("rich")
        val response = front.call("POST", "/v1/friends/accept-link/$token", null, headers = android(lab.persona("newbie").token))
        assertEquals(200, response.status, response.body)
    }
}

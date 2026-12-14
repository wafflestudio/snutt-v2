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
 * cutoverTest와 E2E가 찾은 v1과의 차이 중 서버 동작이 다른 것을 하나씩 떼어 재현한다. v2가 v1과 다르게 동작하는 동안 실패한다.
 * lab을 띄워 v1 단계 값을 모은 뒤 컷오버하고, 각 테스트가 차이 하나를 본다. `./gradlew cutoverKnownFailureTest`.
 */
@CutoverKnownFailure
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CutoverKnownFailureTest {
    private lateinit var lab: CutoverLab
    private lateinit var front: LabHttp
    private lateinit var v1Deeplinks: List<String>
    private lateinit var browser: BrowserCases
    private val browserFindings: List<Finding> by lazy { browser.onV2() }

    @BeforeAll
    fun cutover() {
        lab = CutoverLab()
        lab.start()
        front = LabHttp(lab.frontUrl, emptyMap())
        v1Deeplinks =
            lab.seed.links.notificationDeeplinks
                .getValue("rich")
        // 브라우저 E2E 가 찾은 차이(BrowserCases)는 v1 단계에서 데이터와 기준 응답을 먼저 남겨야 v2 와 비교할 수 있다.
        browser = BrowserCases(lab)
        browser.prepareOnV1()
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

    private fun browser(
        check: String,
        detail: Regex = Regex(""),
    ) = browserFindings.filter { it.check == check && detail.containsMatchIn(it.detail) }.map { it.line() }

    @Test
    fun `custom-theme-color-out-of-range - 색이 적은 사용자 테마 시간표의 강의 색이 이관 뒤에도 v1과 같다`() {
        assertEquals(emptyList<String>(), browser("color-migrated"))
    }

    @Test
    fun `color-index-over-palette - 색이 적은 사용자 테마 시간표에서 colorIndex 9로 색을 바꿀 수 있다`() {
        assertEquals(emptyList<String>(), browser("color-put"))
    }

    @Test
    fun `web-pc-undefined-instructor - 검색 결과의 빈 강사가 v1처럼 빈 문자열로 온다`() {
        assertEquals(emptyList<String>(), browser("search-fields", Regex("^instructor:")))
    }

    @Test
    fun `masked-email-reset-silent - 마스킹된 이메일로 재설정 메일을 요청하면 v1처럼 40021로 막는다`() {
        assertEquals(emptyList<String>(), browser("reset-masked"))
    }

    @Test
    fun `unverified-email-reset-silent - 인증하지 않은 이메일로 재설정 메일을 요청하면 v1처럼 404 16388로 막는다`() {
        assertEquals(emptyList<String>(), browser("reset-unverified"))
    }
}

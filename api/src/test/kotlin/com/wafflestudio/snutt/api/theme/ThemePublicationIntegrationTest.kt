package com.wafflestudio.snutt.api.theme

import com.wafflestudio.snutt.api.AbstractApiIntegrationTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode

class ThemePublicationIntegrationTest : AbstractApiIntegrationTest() {
    private lateinit var authorToken: String
    private lateinit var otherToken: String
    private var themeId: Long = 0L

    @BeforeEach
    fun seed() {
        authorToken = register("themeauthor")
        otherToken = register("themeviewer")
        val created =
            post(
                "/v2/themes",
                """{"name":"게시할테마","colors":[{"backgroundColor":"#ffffff","foregroundColor":"#000000"}]}""",
                authorToken,
            )
        assertEquals(200, created.statusCode.value(), "body=${created.body}")
        themeId = body(created).single { it["name"].asString() == "게시할테마" }["id"].asLong()
    }

    private fun publish(
        name: String,
        anonymous: Boolean,
    ): Long {
        val response = post("/v2/themes/$themeId/publish", """{"name":"$name","authorAnonymous":$anonymous}""", authorToken)
        assertEquals(200, response.statusCode.value(), "body=${response.body}")
        return body(response)["id"].asLong()
    }

    private fun myTheme(): JsonNode = body(get("/v2/themes", authorToken)).single { it["id"].asLong() == themeId }

    @Test
    fun `내 테마 목록은 CUSTOM 테마의 현재 게시물을 보여주고 그 id로 게시 취소할 수 있다`() {
        assertFalse(myTheme().has("publication"))

        val publicationId = publish("공유이름", anonymous = false)
        val theme = myTheme()
        assertFalse(theme.has("publicationId"))
        assertEquals(publicationId, theme["publication"]["id"].asLong())
        assertEquals("공유이름", theme["publication"]["name"].asString())
        assertTrue(theme["publication"]["isMine"].asBoolean())
        assertEquals(publicationId, body(get("/v2/themes/$themeId", authorToken))["publication"]["id"].asLong())

        assertEquals(200, delete("/v2/theme-publications/$publicationId", authorToken).statusCode.value())
        assertFalse(myTheme().has("publication"))
    }

    @Test
    fun `같은 테마를 다시 게시하면 이전 게시물은 게시 취소된다`() {
        val first = publish("첫게시", anonymous = false)
        val second = publish("두번째게시", anonymous = true)

        assertEquals(second, myTheme()["publication"]["id"].asLong())
        val mine = body(get("/v2/theme-publications/me", authorToken))
        assertFalse(mine.single { it["id"].asLong() == first }["listed"].asBoolean())
        assertTrue(mine.single { it["id"].asLong() == second }["listed"].asBoolean())
        val listedIds = body(get("/v2/theme-publications", otherToken))["content"].toList().map { it["id"].asLong() }
        assertEquals(listOf(second), listedIds)
    }

    @Test
    fun `익명 게시물은 authorId 없이 isMine으로 내 게시물을 구분하고 본인은 다운로드할 수 없다`() {
        val publicationId = publish("익명게시", anonymous = true)

        val asAuthor = body(get("/v2/theme-publications/$publicationId", authorToken))
        assertFalse(asAuthor.has("authorId"))
        assertTrue(asAuthor["isMine"].asBoolean())
        val asOther = body(get("/v2/theme-publications", otherToken))["content"].single()
        assertFalse(asOther.has("authorId"))
        assertFalse(asOther["isMine"].asBoolean())

        val ownDownload = post("/v2/theme-publications/$publicationId/download", token = authorToken)
        assertEquals(409, ownDownload.statusCode.value(), "body=${ownDownload.body}")
        assertEquals("/problems/cannot-download-own-theme", body(ownDownload)["type"].asString())

        val download = post("/v2/theme-publications/$publicationId/download", token = otherToken)
        assertEquals(200, download.statusCode.value(), "body=${download.body}")
        val downloaded = body(download).single { it["kind"].asString() == "DOWNLOADED" }
        assertEquals(publicationId, downloaded["publicationId"].asLong())
        assertFalse(downloaded.has("publication"))
    }
}

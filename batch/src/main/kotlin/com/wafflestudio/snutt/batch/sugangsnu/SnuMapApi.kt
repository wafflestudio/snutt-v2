package com.wafflestudio.snutt.batch.sugangsnu

import com.wafflestudio.snutt.batch.sugangsnu.data.SnuMapSearchResult
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper

@Component
class SnuMapApi(
    @Value("\${snutt.snumap.base-url}") baseUrl: String,
    restClientBuilder: RestClient.Builder,
    private val jsonMapper: JsonMapper,
) {
    private val restClient: RestClient =
        restClientBuilder
            .baseUrl(baseUrl)
            .defaultHeader("User-Agent", USER_AGENT)
            .defaultHeader("Referer", REFERER)
            .build()

    fun search(buildingNumber: String): SnuMapSearchResult {
        val body =
            restClient
                .get()
                .uri {
                    it
                        .path("/api/search.action")
                        .query("lang_type=KOR")
                        .queryParam("search_word", buildingNumber)
                        .build()
                }.retrieve()
                .body(String::class.java)
                ?: throw IllegalStateException("서울대 지도 검색 실패: $buildingNumber")
        return jsonMapper.readValue(body, SnuMapSearchResult::class.java)
    }

    companion object {
        private const val USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/86.0.4240.80 Safari/537.36"
        private const val REFERER = "https://map.snu.ac.kr/web/main.action"
    }
}

package com.wafflestudio.snutt.batch.vacancy

import com.wafflestudio.snutt.batch.sugangsnu.SugangSnuLectureApi
import com.wafflestudio.snutt.core.common.enums.Semester
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.util.concurrent.Executors

data class RegistrationStatus(
    val courseNumber: String,
    val lectureNumber: String,
    val registrationCount: Int,
    val wasFull: Boolean,
)

data class RegistrationStatusResult(
    val statuses: List<RegistrationStatus>,
    val hasFailure: Boolean,
)

@Component
class SugangSnuRegistrationStatusCrawler(
    private val sugangSnuLectureApi: SugangSnuLectureApi,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    companion object {
        private const val COUNT_PER_PAGE = 10
    }

    fun getPageCount(
        year: Int,
        semester: Semester,
    ): Int {
        val firstPage = parse(sugangSnuLectureApi.getSearchPageHtml(year, semester, 1))
        val totalCount =
            firstPage
                .select("div.content > div.search-result-con > small > em")
                .text()
                .filter { it.isDigit() }
                .toInt()
        return (totalCount + COUNT_PER_PAGE - 1) / COUNT_PER_PAGE
    }

    fun getRegistrationStatus(
        year: Int,
        semester: Semester,
        pages: List<Int>,
    ): RegistrationStatusResult =
        Executors.newVirtualThreadPerTaskExecutor().use { executor ->
            val results =
                pages
                    .map { page ->
                        executor.submit<Result<List<RegistrationStatus>>> {
                            runCatching {
                                parse(sugangSnuLectureApi.getSearchPageHtml(year, semester, page)).extractRegistrationStatus()
                            }.onFailure { e ->
                                log.warn("수강스누 페이지 파싱/조회 실패: page={}", page, e)
                            }
                        }
                    }.map { it.get() }
            RegistrationStatusResult(
                statuses = results.flatMap { it.getOrDefault(emptyList()) },
                hasFailure = results.any { it.isFailure },
            )
        }

    private fun parse(html: String): Element =
        Jsoup
            .parse(html)
            .select("html > body > form#CC100 > div#wrapper > div#skip-con > div.content")
            .first() ?: throw IllegalStateException("수강스누 검색 페이지 구조가 예상과 다르다")

    private fun Element.extractRegistrationStatus(): List<RegistrationStatus> {
        val items = select("div.content > div.course-list-wrap.pd-r > div.course-info-list > div.course-info-item")
        require(items.isNotEmpty()) { "강의 검색 결과 항목이 없다" }
        return items.map { course ->
            val info = course.select("ul.course-info").first()!!
            val courseNumber = course.select("input[name=sbjtCd]").attr("value").trim()
            val lectureNumber = course.select("input[name=ltNo]").attr("value").trim()
            require(courseNumber.isNotEmpty() && lectureNumber.isNotEmpty()) { "과목·강좌 번호가 없다" }
            val registrationCount =
                info
                    .select("ul.course-info > li:nth-of-type(2) > span:nth-of-type(1) > em")
                    .text()
                    .substringBefore("/")
                    .trim()
                    .toInt()
            val wasFull = info.select("li.state > span[data-dialog-target='remaining-place-dialog']").isNotEmpty()
            RegistrationStatus(
                courseNumber = courseNumber,
                lectureNumber = lectureNumber,
                registrationCount = registrationCount,
                wasFull = wasFull,
            )
        }
    }
}

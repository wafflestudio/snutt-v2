package com.wafflestudio.snutt.batch

import com.wafflestudio.snutt.batch.sugangsnu.SugangSnuLectureApi
import com.wafflestudio.snutt.batch.vacancy.SugangSnuRegistrationStatusCrawler
import com.wafflestudio.snutt.core.common.enums.Semester
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito

class SugangSnuRegistrationStatusCrawlerTest {
    private val api = Mockito.mock(SugangSnuLectureApi::class.java)
    private val crawler = SugangSnuRegistrationStatusCrawler(api)

    @Test
    fun `강의 항목이 없는 페이지는 실패 페이지로 기록한다`() {
        val html =
            """<html><body><form id="CC100"><div id="wrapper"><div id="skip-con"><div class="content">""" +
                """<div class="course-list-wrap pd-r"><div class="course-info-list"></div></div>""" +
                """</div></div></div></form></body></html>"""
        Mockito.`when`(api.getSearchPageHtml(2026, Semester.WINTER, 1)).thenReturn(html)

        val result = crawler.getRegistrationStatus(2026, Semester.WINTER, listOf(1))

        assertTrue(result.statuses.isEmpty())
        assertTrue(result.hasFailure)
    }
}

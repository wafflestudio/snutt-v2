package com.wafflestudio.snutt.batch.sugangsnu

import com.wafflestudio.snutt.core.common.enums.DayOfWeek
import com.wafflestudio.snutt.core.domain.lecture.model.ClassPlaceAndTime
import org.slf4j.LoggerFactory

object SugangSnuClassTimeUtils {
    private val log = LoggerFactory.getLogger(javaClass)
    private val classTimeRegex =
        """^([월화수목금토일])\((\d{1,2}):(\d{2})~(\d{1,2}):(\d{2})\)$""".toRegex()

    fun convertTextToClassTimeObject(
        classTimesTexts: List<String>,
        locationsTexts: List<String>,
    ): List<ClassPlaceAndTime>? =
        try {
            val parsedTimes = classTimesTexts.filter { it.isNotBlank() }.map(::parseClassTime)
            val locations =
                when (locationsTexts.size) {
                    classTimesTexts.size -> locationsTexts.filterIndexed { i, _ -> classTimesTexts[i].isNotBlank() }
                    parsedTimes.size -> locationsTexts
                    1 -> List(parsedTimes.size) { locationsTexts.first() }
                    0 -> List(parsedTimes.size) { "" }
                    else -> throw IllegalArgumentException("시간과 강의실 수가 다르다: $classTimesTexts / $locationsTexts")
                }
            parsedTimes
                .zip(locations)
                .groupBy({ it.first }, { it.second.replace("(무선랜제공)", "").trim() })
                .map { (time, rooms) ->
                    ClassPlaceAndTime(
                        day = time.day,
                        place = rooms.filter { it.isNotEmpty() }.distinct().joinToString("/"),
                        startMinute = time.startMinute,
                        endMinute = time.endMinute,
                    )
                }.sortedWith(compareBy({ it.day.value }, { it.startMinute }))
        } catch (e: IllegalArgumentException) {
            log.warn("강의 시간 변환 실패 (time: {}, location: {})", classTimesTexts, locationsTexts, e)
            null
        }

    private fun parseClassTime(text: String): ParsedClassTime {
        val match = requireNotNull(classTimeRegex.find(text.trim())) { "강의 시간 형식 오류: $text" }
        val (day, startHour, startMinute, endHour, endMinute) = match.destructured
        val start = startHour.toInt() * 60 + startMinute.toInt()
        val end = endHour.toInt() * 60 + endMinute.toInt()
        require(startMinute.toInt() < 60 && endMinute.toInt() < 60 && end in (start + 1)..1440) { "강의 시간 범위 오류: $text" }
        return ParsedClassTime(DayOfWeek.getByKoreanText(day)!!, start, end)
    }

    private data class ParsedClassTime(
        val day: DayOfWeek,
        val startMinute: Int,
        val endMinute: Int,
    )
}

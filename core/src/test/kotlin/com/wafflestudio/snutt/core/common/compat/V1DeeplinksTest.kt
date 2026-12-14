package com.wafflestudio.snutt.core.common.compat

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class V1DeeplinksTest {
    private val timetableOid = "65a1b2c3d4e5f60718293a4b"
    private val lectureOid = "65a1b2c3d4e5f60718293a4c"
    private val timetables = mapOf(10L to timetableOid)
    private val lectures = mapOf(20L to lectureOid)

    @Test
    fun `id가 들어가는 딥링크의 숫자 id만 모은다`() {
        val ids =
            V1Deeplinks.idsOf(
                listOf(
                    "snutt://timetable-lecture?timetableId=10&lectureId=20",
                    "snutt-dev://bookmarks?year=2026&semester=AUTUMN&lectureId=21",
                    "snutt://diary?lectureId=22&courseTitle=%EA%B3%A0",
                    "snutt://timetable-lecture?timetableId=$timetableOid&lectureId=$lectureOid",
                    "snutt://notifications",
                    "https://example.com/?lectureId=99",
                    null,
                ),
            )

        assertEquals(setOf(10L), ids.timetableIds)
        assertEquals(setOf(20L, 21L, 22L), ids.lectureIds)
    }

    @Test
    fun `숫자 id를 ObjectId로 바꾸고 나머지 query는 유지한다`() {
        assertEquals(
            "snutt://timetable-lecture?timetableId=$timetableOid&lectureId=$lectureOid",
            V1Deeplinks.toV1("snutt://timetable-lecture?timetableId=10&lectureId=20", timetables, lectures),
        )
        assertEquals(
            "snutt-dev://bookmarks?year=2026&semester=AUTUMN&lectureId=$lectureOid",
            V1Deeplinks.toV1("snutt-dev://bookmarks?year=2026&semester=AUTUMN&lectureId=20", timetables, lectures),
        )
        assertEquals(
            "snutt://diary?lectureId=$lectureOid&courseTitle=%EA%B3%A0",
            V1Deeplinks.toV1("snutt://diary?lectureId=20&courseTitle=%EA%B3%A0", timetables, lectures),
        )
    }

    @Test
    fun `대상을 찾지 못하면 null로 내린다`() {
        assertNull(V1Deeplinks.toV1("snutt://timetable-lecture?timetableId=11&lectureId=20", timetables, lectures))
        assertNull(V1Deeplinks.toV1("snutt://diary?lectureId=21&courseTitle=x", timetables, lectures))
    }

    @Test
    fun `ObjectId 링크와 id 없는 링크는 그대로 둔다`() {
        listOf(
            "snutt://timetable-lecture?timetableId=$timetableOid&lectureId=$lectureOid",
            "snutt://friends?openDrawer=true",
            "snutt://vacancy",
            "https://wafflestudio.com/?lectureId=20",
        ).forEach { assertEquals(it, V1Deeplinks.toV1(it, timetables, lectures)) }
        assertNull(V1Deeplinks.toV1(null, timetables, lectures))
    }
}

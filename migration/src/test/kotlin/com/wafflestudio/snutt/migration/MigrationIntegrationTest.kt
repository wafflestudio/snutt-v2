package com.wafflestudio.snutt.migration

import com.mongodb.client.MongoClient
import com.mongodb.client.MongoClients
import com.wafflestudio.snutt.core.test.TestImages
import com.wafflestudio.snutt.migration.step.AggregateStep
import com.wafflestudio.snutt.migration.step.CatalogStep
import com.wafflestudio.snutt.migration.step.CourseStep
import com.wafflestudio.snutt.migration.step.EvLectureStep
import com.wafflestudio.snutt.migration.step.EvaluationStep
import com.wafflestudio.snutt.migration.step.LectureStep
import com.wafflestudio.snutt.migration.step.LegacySearchTagStep
import com.wafflestudio.snutt.migration.step.LegacyTokenStep
import com.wafflestudio.snutt.migration.step.NotificationStep
import com.wafflestudio.snutt.migration.step.ThemeStep
import com.wafflestudio.snutt.migration.step.TimetableStep
import com.wafflestudio.snutt.migration.step.UserDataStep
import com.wafflestudio.snutt.migration.step.UserStep
import com.wafflestudio.snutt.migration.step.ValidateStep
import org.bson.Document
import org.bson.types.ObjectId
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.assertThrows
import org.springframework.boot.jdbc.DataSourceBuilder
import org.springframework.jdbc.core.JdbcTemplate
import org.testcontainers.containers.GenericContainer
import org.testcontainers.mysql.MySQLContainer
import tools.jackson.databind.json.JsonMapper
import java.security.MessageDigest
import java.util.Date
import java.util.HexFormat

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MigrationIntegrationTest {
    private lateinit var jdbc: JdbcTemplate
    private lateinit var ev: EvSource
    private lateinit var mongoClient: MongoClient
    private lateinit var context: MigrationContext
    private lateinit var steps: List<MigrationStep>

    private val userWithBoth = ObjectId()
    private val userDupOld = ObjectId()
    private val userDupNew = ObjectId()
    private val userShareA = ObjectId()
    private val userShareB = ObjectId()
    private val userVerificationUnset = ObjectId()
    private val lectureId = ObjectId()
    private val timetableId = ObjectId()
    private val timetableLectureId = ObjectId()
    private val friendId = ObjectId()
    private val duplicateFriendKept = ObjectId()
    private val duplicateFriendPending = ObjectId()
    private val duplicateFriendOlder = ObjectId()
    private val themeOrigin = ObjectId()
    private val themeCopy = ObjectId()
    private val themeTwoColors = ObjectId()
    private val customThemeTimetableId = ObjectId()
    private val themeDownloadOld = ObjectId()
    private val themeDownloadNew = ObjectId()
    private val timetableWithOldDownload = ObjectId()
    private val duplicatedEntryId = ObjectId()
    private val longTitleTimetables = listOf(ObjectId(), ObjectId())

    @BeforeAll
    fun setUp() {
        targetMysql.start()
        evMysql.start()
        mongo.start()

        jdbc = JdbcTemplate(dataSource(targetMysql))
        Flyway
            .configure()
            .dataSource(targetMysql.jdbcUrl, targetMysql.username, targetMysql.password)
            .locations("classpath:db/migration")
            .load()
            .migrate()

        ev = EvSource(evMysql.jdbcUrl, evMysql.username, evMysql.password)
        createEvSchema()
        seedEv()

        mongoClient = MongoClients.create("mongodb://${mongo.host}:${mongo.getMappedPort(27017)}")
        seedMongo()

        context = MigrationContext()
        val mongoSource = MongoSource(mongoClient, "snutt")
        val jsonMapper = JsonMapper.builder().findAndAddModules().build()
        steps =
            listOf(
                CatalogStep(jdbc, context, mongoSource, jsonMapper),
                UserStep(jdbc, context, mongoSource),
                CourseStep(jdbc, context, mongoSource, ev),
                LectureStep(jdbc, context, mongoSource),
                EvLectureStep(jdbc, context, ev),
                ThemeStep(jdbc, context, mongoSource, jsonMapper),
                TimetableStep(jdbc, context, mongoSource, jsonMapper),
                UserDataStep(jdbc, context, mongoSource),
                NotificationStep(jdbc, context, mongoSource),
                EvaluationStep(jdbc, context, ev),
                AggregateStep(jdbc, context),
                LegacyTokenStep(jdbc, context),
                LegacySearchTagStep(jdbc, context, ev),
                ValidateStep(jdbc, context, mongoSource, ev),
            )
        MigrationSupport.requireEmpty(jdbc, MigrationRunner.targetTables(steps))
        steps.forEach { it.run() }
    }

    @Test
    fun `스키마의 모든 테이블은 이관 대상이거나 이관이 다루지 않는 목록에 있다`() {
        val schema =
            jdbc
                .queryForList(
                    "SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() AND TABLE_TYPE = 'BASE TABLE'",
                    String::class.java,
                ).map { requireNotNull(it) }
        val targets = MigrationRunner.targetTables(steps)
        val unmanaged = MigrationRunner.UNMANAGED_TABLES.keys

        assertEquals(emptySet<String>(), targets.toSet() intersect unmanaged, "두 목록에 함께 있는 테이블")
        assertEquals(
            schema.sorted(),
            (targets + unmanaged).sorted(),
            "새 테이블은 단계의 tables·SYNC_STATE_TABLES(재이관 때 비울 것)나 UNMANAGED_TABLES(이유와 함께) 중 한 곳에 넣는다",
        )
    }

    // 이관이 채운 테이블은 이미 차 있으므로, 단계가 쓰지 않는 대상(동기화 상태)만 골라 검사한다. 러너는 같은 targetTables로 truncate한다.
    @Test
    fun `수강편람 동기화 상태가 남아 있으면 비우지 않은 이관을 쓰기 전에 거부한다`() {
        val rows =
            mapOf(
                "sugang_sync_pending_lecture" to
                    "INSERT INTO sugang_sync_pending_lecture (lecture_id, class_times_changed, changed_labels, changed_labels_en, " +
                    "notifiable, created_at) VALUES (1, TRUE, '', '', TRUE, NOW(6))",
                "sugang_sync_pending_timetable" to
                    "INSERT INTO sugang_sync_pending_timetable (pending_lecture_id, timetable_id, notify) VALUES (1, 1, TRUE)",
                "sugang_sync_outbox" to
                    "INSERT INTO sugang_sync_outbox (user_id, title, message, type, created_at) VALUES (1, '제목', '본문', 'LECTURE_UPDATE', NOW(6))",
                "sugang_sync_push_outbox" to "INSERT INTO sugang_sync_push_outbox (user_id, updated, deleted) VALUES (1, 1, 0)",
            )
        assertEquals(MigrationRunner.SYNC_STATE_TABLES.toSet(), rows.keys)
        val written = steps.flatMap { it.tables }.toSet()
        val stateTargets = MigrationRunner.targetTables(steps).filterNot { it in written }
        assertEquals(rows.keys, stateTargets.toSet())

        MigrationSupport.requireEmpty(jdbc, stateTargets)
        rows.forEach { (table, insert) ->
            jdbc.update(insert)
            try {
                val error = assertThrows<IllegalStateException> { MigrationSupport.requireEmpty(jdbc, stateTargets) }
                assertTrue(error.message.orEmpty().startsWith("$table "), error.message)
                // --truncate도 같은 대상 목록으로 비운다.
                MigrationSupport.truncate(jdbc, stateTargets)
                MigrationSupport.requireEmpty(jdbc, stateTargets)
            } finally {
                jdbc.update("DELETE FROM `$table`")
            }
        }
    }

    @Test
    fun `credential 중첩 문서가 평면 컬럼으로 펴진다`() {
        val row =
            jdbc.queryForMap(
                "SELECT idv1, local_id, local_pw, is_admin, last_login_at FROM `user` WHERE id = ?",
                context.userIds[userWithBoth.toHexString()],
            )
        assertEquals(userWithBoth.toHexString(), row["idv1"])
        assertEquals("waffle", row["local_id"])
        assertEquals("encoded-pw", row["local_pw"])
        assertEquals(true, row["is_admin"])
        assertNotNull(row["last_login_at"])

        val social =
            jdbc.queryForMap(
                "SELECT provider, sub, display_name FROM user_social_auth WHERE user_id = ?",
                context.userIds[userWithBoth.toHexString()],
            )
        assertEquals("FACEBOOK", social["provider"])
        assertEquals("fb-1", social["sub"])
        assertEquals("김와플", social["display_name"])
    }

    @Test
    fun `같은 아이디를 쓰는 활성 계정은 최종 로그인이 최신인 쪽만 남는다`() {
        val owners =
            jdbc.queryForList(
                "SELECT id FROM `user` WHERE local_id = 'dup' AND active = TRUE",
                Long::class.java,
            )
        assertEquals(listOf(context.userIds[userDupNew.toHexString()]), owners)
        assertNull(
            jdbc.queryForObject(
                "SELECT local_pw FROM `user` WHERE id = ?",
                String::class.java,
                context.userIds[userDupOld.toHexString()],
            ),
        )
    }

    @Test
    fun `course는 구 ev lecture id를 승계하고 강의가 그것을 참조한다`() {
        assertEquals(
            "Chenglin Fan",
            jdbc.queryForObject("SELECT instructor FROM course WHERE id = ?", String::class.java, EV_LECTURE_ID),
        )
        assertEquals(
            EV_LECTURE_ID,
            jdbc.queryForObject(
                "SELECT course_id FROM lecture WHERE id = ?",
                Long::class.java,
                context.lectureIds[lectureId.toHexString()],
            ),
        )
    }

    @Test
    fun `강의의 Mongo ObjectId를 idv1로 보존한다`() {
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM lecture", Long::class.java))
        assertEquals(lectureId.toHexString(), jdbc.queryForObject("SELECT idv1 FROM lecture", String::class.java))
    }

    @Test
    fun `시간표 강의는 달라진 값만 남기고 같은 값은 강의를 따른다`() {
        val referenced =
            jdbc.queryForMap(
                "SELECT idv1, overrides->>'$.courseTitle' AS courseTitle, overrides->>'$.instructor' AS instructor, " +
                    "overrides->>'$.classPlaceAndTimes' AS classPlaceAndTimes, lecture_id FROM timetable_lecture WHERE idv1 = ?",
                timetableLectureId.toHexString(),
            )
        assertEquals(timetableLectureId.toHexString(), referenced["idv1"])
        assertEquals("내가 바꾼 이름", referenced["courseTitle"])
        assertNull(referenced["instructor"])
        assertNull(referenced["classPlaceAndTimes"])

        val custom =
            jdbc.queryForMap(
                "SELECT overrides->>'$.courseTitle' AS courseTitle, overrides->>'$.classPlaceAndTimes' AS classPlaceAndTimes, " +
                    "overrides->>'$.instructor' AS instructor, JSON_CONTAINS_PATH(overrides, 'one', '$.remark') AS hasRemark " +
                    "FROM timetable_lecture WHERE lecture_id IS NULL AND timetable_id = ?",
                context.timetableIds.getValue(timetableId.toHexString()),
            )
        assertEquals(
            timetableId.toHexString(),
            jdbc.queryForObject(
                "SELECT t.idv1 FROM timetable t JOIN timetable_lecture tl ON tl.timetable_id = t.id " +
                    "WHERE tl.lecture_id IS NULL AND t.title = '나의 시간표'",
                String::class.java,
            ),
        )
        assertEquals("직접 만든 강의", custom["courseTitle"])
        assertNotNull(custom["classPlaceAndTimes"])
        // v1에서 ""였던 값은 ""로, 없던 키는 없는 채로 옮긴다. 구앱(iOS 3.11.0)은 instructor가 있어야 시간표를 읽는다.
        assertEquals("", custom["instructor"])
        assertEquals(0L, (custom["hasRemark"] as Number).toLong())
    }

    @Test
    fun `사용자 테마 시간표 강의의 v1 colorIndex 와 color 를 함께 보존한다`() {
        fun row(title: String) =
            jdbc.queryForMap(
                "SELECT custom_color->>'$.backgroundColor' AS bg, custom_color->>'$.foregroundColor' AS fg, " +
                    "palette_index, legacy_color_index " +
                    "FROM timetable_lecture WHERE timetable_id = ? AND overrides->>'$.courseTitle' = ?",
                context.timetableIds.getValue(customThemeTimetableId.toHexString()),
                title,
            )

        val dataStructure = row("자료구조")
        assertEquals("#222222", dataStructure["bg"])
        assertEquals("#EEEEEE", dataStructure["fg"])
        assertEquals(5, (dataStructure["legacy_color_index"] as Number).toInt())
        assertEquals(0, (dataStructure["palette_index"] as Number).toInt())

        val writing = row("대학 글쓰기")
        assertEquals("#444444", writing["bg"])
        assertEquals("#DDDDDD", writing["fg"])
        assertEquals(3, (writing["legacy_color_index"] as Number).toInt())
        assertEquals(0, (writing["palette_index"] as Number).toInt())

        val colorless = row("색 없는 강의")
        assertNull(colorless["bg"])
        assertNull(colorless["legacy_color_index"])
        assertEquals(1, (colorless["palette_index"] as Number).toInt())
        assertEquals(1L, context.resolutions[MigrationSupport.ResolutionReasons.PALETTE_INDEX_OUT_OF_RANGE])
    }

    // v1 modifyTheme은 색→새 색 맵(toMap)으로 강의 색을 바꿔 같은 색의 마지막 칸을 따랐다. v1compat도 lastOrNull이라 이관도 같게 한다.
    @Test
    fun `팔레트에 같은 색이 여럿이면 직접 지정한 색을 마지막 팔레트 번호로 옮긴다`() {
        val row =
            jdbc.queryForMap(
                "SELECT palette_index, custom_color FROM timetable_lecture WHERE timetable_id = ? AND lecture_id = ?",
                context.timetableIds[timetableId.toHexString()],
                context.lectureIds[lectureId.toHexString()],
            )
        assertEquals(2, (row["palette_index"] as Number).toInt())
        assertNull(row["custom_color"])
    }

    @Test
    fun `친구 관계의 Mongo ObjectId를 idv1로 보존한다`() {
        assertEquals(
            friendId.toHexString(),
            jdbc.queryForObject(
                "SELECT idv1 FROM friend WHERE from_user_id = ?",
                String::class.java,
                context.userIds[userWithBoth.toHexString()],
            ),
        )
    }

    @Test
    fun `같은 두 사용자의 친구 관계가 여럿이면 수락된 것 중 최근 것만 남긴다`() {
        assertEquals(
            listOf(duplicateFriendKept.toHexString()),
            jdbc.queryForList(
                "SELECT idv1 FROM friend WHERE from_user_id = ?",
                String::class.java,
                context.userIds[userDupNew.toHexString()],
            ),
        )
        assertEquals(2L, context.resolutions[MigrationSupport.ResolutionReasons.FRIEND_DUPLICATE])
    }

    @Test
    fun `테마는 색상과 공개 정보와 원본 참조를 유지한다`() {
        val copy =
            jdbc.queryForMap(
                "SELECT t.publication_id, p.colors, p.listed FROM timetable_theme t JOIN published_theme p ON p.id=t.publication_id WHERE t.id = ?",
                context.themeIds[themeCopy.toHexString()],
            )
        assertEquals(
            themeCopy.toHexString(),
            jdbc.queryForObject(
                "SELECT idv1 FROM timetable_theme WHERE publication_id IS NOT NULL AND user_id = ?",
                String::class.java,
                context.userIds[userWithBoth.toHexString()],
            ),
        )
        assertEquals(
            themeOrigin.toHexString(),
            jdbc.queryForObject("SELECT idv1 FROM published_theme WHERE listed=TRUE", String::class.java),
        )
        assertTrue((copy["colors"] as String).contains("backgroundColor"))
        assertNotNull(copy["publication_id"])
        assertEquals(false, copy["listed"])
        assertEquals(
            "공개된 테마",
            jdbc.queryForObject("SELECT name FROM published_theme WHERE listed=TRUE", String::class.java),
        )
    }

    @Test
    fun `같은 공개 테마를 여러 번 다운로드했으면 최근 것만 남기고 시간표를 그 테마로 잇는다`() {
        val userId = context.userIds.getValue(userDupNew.toHexString())
        val keptId = context.themeIds.getValue(themeDownloadNew.toHexString())
        assertEquals(
            listOf(themeDownloadNew.toHexString()),
            jdbc.queryForList("SELECT idv1 FROM timetable_theme WHERE user_id = ?", String::class.java, userId),
        )
        assertEquals(keptId, context.themeIds[themeDownloadOld.toHexString()])
        assertEquals(
            keptId,
            jdbc.queryForObject(
                "SELECT theme_id FROM timetable WHERE idv1 = ?",
                Long::class.java,
                timetableWithOldDownload.toHexString(),
            ),
        )
        assertEquals(
            keptId,
            jdbc.queryForObject("SELECT default_theme_id FROM user_preference WHERE user_id = ?", Long::class.java, userId),
        )
        assertEquals(1L, context.resolutions[MigrationSupport.ResolutionReasons.THEME_DOWNLOAD_DUPLICATE])
        assertNull(context.resolutions[MigrationSupport.ResolutionReasons.THEME_MISSING])
    }

    @Test
    fun `한 시간표 안에 같은 강의 항목이 여러 번 있으면 첫 번째만 남긴다`() {
        val rows =
            jdbc.queryForList(
                "SELECT tl.idv1, tl.overrides->>'$.courseTitle' AS courseTitle FROM timetable_lecture tl " +
                    "JOIN timetable t ON t.id = tl.timetable_id WHERE t.idv1 = ?",
                timetableWithOldDownload.toHexString(),
            )
        assertEquals(1, rows.size)
        assertEquals(duplicatedEntryId.toHexString(), rows[0]["idv1"])
        assertEquals("첫 번째 사본", rows[0]["courseTitle"])
        assertEquals(1L, context.resolutions[MigrationSupport.ResolutionReasons.TIMETABLE_LECTURE_DUPLICATE])
    }

    @Test
    fun `255자를 넘는 시간표 제목은 앞 255자만 남기고 중복 번호도 그 안에 붙인다`() {
        val titles =
            longTitleTimetables.map {
                jdbc.queryForObject("SELECT title FROM timetable WHERE idv1 = ?", String::class.java, it.toHexString())
            }
        assertEquals(listOf("😀".repeat(255), "😀".repeat(251) + " (2)"), titles)
        assertEquals(2L, context.resolutions[MigrationSupport.ResolutionReasons.TIMETABLE_TITLE_TOO_LONG])
    }

    @Test
    fun `알림 종류는 이름으로 저장된다`() {
        assertEquals(
            "snutt://timetable-lecture?timetableId=${context.timetableIds.getValue(timetableId.toHexString())}" +
                "&lectureId=${context.lectureIds.getValue(lectureId.toHexString())}",
            jdbc.queryForObject("SELECT deeplink FROM notification WHERE type = 'LECTURE_UPDATE'", String::class.java),
        )
        assertEquals(
            "snutt-dev://diary?lectureId=${context.lectureIds.getValue(lectureId.toHexString())}" +
                "&courseTitle=%EA%B3%A0%EA%B8%89%ED%95%9C%EA%B5%AD%EC%96%B4",
            jdbc.queryForObject("SELECT deeplink FROM notification WHERE type = 'DIARY'", String::class.java),
        )
        assertEquals(
            listOf("DIARY", "LECTURE_UPDATE"),
            jdbc.queryForList("SELECT type FROM notification ORDER BY type", String::class.java),
        )
    }

    @Test
    fun `강의평은 id를 유지하고 개설이 아니라 과목과 학기에 붙는다`() {
        val row =
            jdbc.queryForMap(
                "SELECT course_id, year, semester, user_id, like_count FROM evaluation WHERE id = ?",
                EV_EVALUATION_ID,
            )
        assertEquals(EV_LECTURE_ID, row["course_id"])
        assertEquals(2026, row["year"])
        assertEquals(3, (row["semester"] as Number).toInt())
        assertEquals(context.userIds[userWithBoth.toHexString()], row["user_id"])
        assertEquals(1L, (row["like_count"] as Number).toLong())
    }

    @Test
    fun `과목 집계가 강의평과 일치한다`() {
        val row = jdbc.queryForMap("SELECT eval_count, avg_rating FROM course WHERE id = ?", EV_LECTURE_ID)
        assertEquals(1L, (row["eval_count"] as Number).toLong())
        assertEquals(4.0, (row["avg_rating"] as Number).toDouble())
    }

    @Test
    fun `구 토큰은 사용자를 특정할 수 있을 때만 옮긴다`() {
        val userId = context.userIds[userWithBoth.toHexString()]
        assertEquals(
            userId,
            jdbc.queryForObject(
                "SELECT user_id FROM legacy_access_token WHERE token_hash = ?",
                Long::class.java,
                sha256Hex("hash-both"),
            ),
        )
        assertEquals(
            0L,
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM legacy_access_token WHERE token_hash = ?",
                Long::class.java,
                sha256Hex("hash-shared"),
            ),
        )
    }

    // v1 User.isEmailVerified는 Boolean?이고, 필드가 없던(null) 계정은 강의평을 쓸 수 있었다(EvService: == false만 막음).
    @Test
    fun `이메일 인증 여부가 없던 사용자는 null로 옮겨 false와 구분한다`() {
        fun verification(id: ObjectId): Any? =
            jdbc.queryForMap("SELECT is_email_verified FROM `user` WHERE id = ?", context.userIds[id.toHexString()])["is_email_verified"]

        assertNull(verification(userVerificationUnset))
        assertEquals(false, verification(userShareA))
    }

    @Test
    fun `검색 태그는 큐레이션 그룹을 뺀 나머지만 옮긴다`() {
        val groups =
            jdbc.queryForList("SELECT DISTINCT group_name FROM legacy_search_tag", String::class.java)
        assertEquals(listOf("학과"), groups)
        assertEquals(
            "컴퓨터공학부",
            jdbc.queryForObject("SELECT string_value FROM legacy_search_tag WHERE id = 30", String::class.java),
        )
    }

    private fun seedMongo() {
        val db = mongoClient.getDatabase("snutt")
        db.getCollection("coursebooks").insertOne(
            Document("_id", ObjectId()).append("year", 2026).append("semester", 3).append("updated_at", Date()),
        )
        db.getCollection("users").insertMany(
            listOf(
                userDocument(userWithBoth, "waffle", "hash-both", localId = "waffle", isAdmin = true),
                userDocument(userDupOld, "dup-old", "hash-dup-old", localId = "dup", lastLogin = 1_000L),
                userDocument(userDupNew, "dup-new", "hash-dup-new", localId = "dup", lastLogin = 2_000L),
                userDocument(userShareA, "share-a", "hash-shared", localId = "share-a"),
                userDocument(userShareB, "share-b", "hash-shared", localId = "share-b"),
                userDocument(userVerificationUnset, "unset", "hash-unset", localId = "unset", isEmailVerified = null),
            ),
        )
        db.getCollection("friend").insertOne(
            Document("_id", friendId)
                .append("fromUserId", userWithBoth)
                .append("toUserId", userDupNew)
                .append("isAccepted", true)
                .append("createdAt", Date())
                .append("updatedAt", Date()),
        )
        db.getCollection("friend").insertMany(
            listOf(
                duplicateFriend(duplicateFriendKept, accepted = true, updatedAt = 2_000L),
                duplicateFriend(duplicateFriendPending, accepted = false, updatedAt = 3_000L),
                duplicateFriend(duplicateFriendOlder, accepted = true, updatedAt = 1_000L),
            ),
        )
        db.getCollection("lectures").insertOne(lectureDocument(lectureId))
        db.getCollection("timetableTheme").insertMany(
            listOf(
                Document("_id", themeOrigin)
                    .append("userId", userWithBoth)
                    .append("name", "원본 테마")
                    .append("status", "PUBLISHED")
                    .append("isCustom", true)
                    // 같은 색이 팔레트에 두 번 있다(1, 2번). v1 앱이 이 색을 고르면 colorIndex 0 + 그 색으로 저장했다.
                    .append(
                        "colors",
                        listOf(
                            Document("bg", "#111111").append("fg", "#FFFFFF"),
                            Document("bg", "#333333").append("fg", "#FFFFFF"),
                            Document("bg", "#333333").append("fg", "#FFFFFF"),
                        ),
                    ).append("publishInfo", Document("publishName", "공개된 테마").append("authorAnonymous", true).append("downloads", 7)),
                Document("_id", themeCopy)
                    .append("userId", userWithBoth)
                    .append("name", "받아온 테마")
                    .append("status", "DOWNLOADED")
                    .append("isCustom", true)
                    .append("colors", listOf(Document("bg", "#222222").append("fg", "#000000")))
                    .append("origin", Document("originId", themeOrigin.toHexString()).append("authorId", userWithBoth.toHexString())),
                Document("_id", themeTwoColors)
                    .append("userId", userWithBoth)
                    .append("name", "두 색 테마")
                    .append("status", "PRIVATE")
                    .append("isCustom", true)
                    .append(
                        "colors",
                        listOf(Document("bg", "#222222").append("fg", "#EEEEEE"), Document("bg", "#444444").append("fg", "#DDDDDD")),
                    ),
                downloadedOrigin(themeDownloadNew, updatedAt = 2_000L),
                downloadedOrigin(themeDownloadOld, updatedAt = 1_000L),
            ),
        )
        db.getCollection("timetables").insertOne(
            Document("_id", customThemeTimetableId)
                .append("user_id", userWithBoth)
                .append("year", 2026)
                .append("semester", 3)
                .append("title", "사용자 테마 시간표")
                .append("theme", 0)
                .append("themeId", themeTwoColors)
                .append("is_primary", false)
                .append("updated_at", Date())
                .append(
                    "lecture_list",
                    listOf(
                        Document("_id", ObjectId())
                            .append("course_title", "자료구조")
                            .append("class_time_json", listOf(classTime(1)))
                            .append("colorIndex", 5)
                            .append("color", Document("bg", "#222222").append("fg", "#EEEEEE")),
                        Document("_id", ObjectId())
                            .append("course_title", "대학 글쓰기")
                            .append("class_time_json", listOf(classTime(3)))
                            .append("colorIndex", 3)
                            .append("color", Document("bg", "#444444").append("fg", "#DDDDDD")),
                        Document("_id", ObjectId())
                            .append("course_title", "색 없는 강의")
                            .append("class_time_json", listOf(classTime(5)))
                            .append("colorIndex", 4),
                    ),
                ),
        )
        db.getCollection("timetables").insertOne(
            Document("_id", timetableId)
                .append("user_id", userWithBoth)
                .append("year", 2026)
                .append("semester", 3)
                .append("title", "나의 시간표")
                .append("theme", 0)
                .append("themeId", themeOrigin.toHexString())
                .append("is_primary", true)
                .append("updated_at", Date())
                .append(
                    "lecture_list",
                    listOf(
                        Document("_id", timetableLectureId)
                            .append("lecture_id", lectureId)
                            .append("course_title", "내가 바꾼 이름")
                            .append("instructor", "Chenglin Fan")
                            .append("class_time_json", listOf(classTime(0), classTime(2)))
                            .append("colorIndex", 0)
                            .append("color", Document("bg", "#333333").append("fg", "#ffffff")),
                        Document("_id", ObjectId())
                            .append("course_title", "직접 만든 강의")
                            .append("instructor", "")
                            .append("class_time_json", listOf(classTime(4)))
                            .append("colorIndex", 1),
                    ),
                ),
        )
        db.getCollection("timetables").insertOne(
            Document("_id", timetableWithOldDownload)
                .append("user_id", userDupNew)
                .append("year", 2026)
                .append("semester", 3)
                .append("title", "예전 다운로드 테마를 쓰는 시간표")
                .append("theme", 0)
                .append("themeId", themeDownloadOld.toHexString())
                .append("is_primary", true)
                .append("updated_at", Date())
                .append(
                    "lecture_list",
                    listOf("첫 번째 사본", "두 번째 사본").map { title ->
                        Document("_id", duplicatedEntryId)
                            .append("lecture_id", lectureId)
                            .append("course_title", title)
                            .append("class_time_json", listOf(classTime(0), classTime(2)))
                            .append("colorIndex", 1)
                    },
                ),
        )
        db.getCollection("timetables").insertMany(
            longTitleTimetables.map { id ->
                Document("_id", id)
                    .append("user_id", userDupNew)
                    .append("year", 2026)
                    .append("semester", 1)
                    .append("title", LONG_TITLE)
                    .append("theme", 0)
                    .append("is_primary", false)
                    .append("updated_at", Date())
                    .append("lecture_list", emptyList<Document>())
            },
        )
        db.getCollection("notifications").insertMany(
            listOf(
                Document("_id", ObjectId())
                    .append("user_id", userWithBoth)
                    .append("deeplink", "snutt://timetable-lecture?timetableId=$timetableId&lectureId=$lectureId")
                    .append("title", "알림")
                    .append("message", "본문")
                    .append("type", 2)
                    .append("created_at", Date()),
                Document("_id", ObjectId())
                    .append("user_id", userWithBoth)
                    .append("deeplink", "snutt-dev://diary?lectureId=$lectureId&courseTitle=%EA%B3%A0%EA%B8%89%ED%95%9C%EA%B5%AD%EC%96%B4")
                    .append("title", "일기장")
                    .append("message", "본문")
                    .append("type", 7)
                    .append("created_at", Date()),
            ),
        )
        db.getCollection("bookmarks").insertOne(
            Document("_id", ObjectId())
                .append("user_id", userWithBoth)
                .append("year", 2026)
                .append("semester", 3)
                .append("lectures", listOf(Document("_id", lectureId))),
        )
    }

    private fun duplicateFriend(
        id: ObjectId,
        accepted: Boolean,
        updatedAt: Long,
    ) = Document("_id", id)
        .append("fromUserId", userDupNew)
        .append("toUserId", userShareA)
        .append("isAccepted", accepted)
        .append("createdAt", Date(0))
        .append("updatedAt", Date(updatedAt))

    private fun downloadedOrigin(
        id: ObjectId,
        updatedAt: Long,
    ) = Document("_id", id)
        .append("userId", userDupNew)
        .append("name", "공개된 테마")
        .append("status", "DOWNLOADED")
        .append("isCustom", true)
        .append("colors", listOf(Document("bg", "#111111").append("fg", "#FFFFFF")))
        .append("origin", Document("originId", themeOrigin.toHexString()).append("authorId", userWithBoth.toHexString()))
        .append("createdAt", Date(updatedAt))
        .append("updatedAt", Date(updatedAt))

    private fun userDocument(
        id: ObjectId,
        nickname: String,
        credentialHash: String,
        localId: String? = null,
        isAdmin: Boolean = false,
        lastLogin: Long = 1_700_000_000_000L,
        isEmailVerified: Boolean? = false,
    ) = Document("_id", id)
        .append("email", "$nickname@snu.ac.kr")
        .append("nickname", "$nickname#0001")
        .apply { isEmailVerified?.let { append("isEmailVerified", it) } }
        .append(
            "credential",
            Document("localId", localId)
                .append("localPw", localId?.let { "encoded-pw" })
                .append("fbId", if (nickname == "waffle") "fb-1" else null)
                .append("fbName", if (nickname == "waffle") "김와플" else null),
        ).append("credentialHash", credentialHash)
        .append("active", true)
        .append("isAdmin", isAdmin)
        .append("regDate", Date())
        .append("lastLoginTimestamp", lastLogin)
        .append("notificationCheckedAt", Date())

    private fun lectureDocument(id: ObjectId) =
        Document("_id", id)
            .append("year", 2026)
            .append("semester", 3)
            .append("course_number", "M1522.004700")
            .append("lecture_number", "001")
            .append("course_title", "계산이론연구 (Theoretical Foundation of AI)")
            .append("instructor", "Chenglin Fan")
            .append("department", "컴퓨터공학부")
            .append("academic_year", "석박사통합")
            .append("classification", "전선")
            .append("credit", 3)
            .append("quota", 10)
            .append("registrationCount", 7)
            .append("remark", "Ⓔ®강의 교수의 지도학생만 수강신청 가능")
            .append("course_title_en", "Studies in Theory of Computation (Theoretical Foundation of AI)")
            .append("department_en", "Department of Computer Science and Engineering")
            .append("academic_year_en", "Combined Masters/Doctorate")
            .append("classification_en", "Elective Subject for Major")
            .append("class_time_json", listOf(classTime(0), classTime(2)))

    private fun classTime(day: Int) = Document("day", day).append("place", "302-107").append("startMinute", 930).append("endMinute", 1005)

    private fun createEvSchema() {
        listOf(
            "CREATE TABLE lecture (id BIGINT PRIMARY KEY, created_at DATETIME(6) NOT NULL, updated_at DATETIME(6) NOT NULL, " +
                "academic_year VARCHAR(255), category VARCHAR(255), classification VARCHAR(255), course_number VARCHAR(255), " +
                "credit INT NOT NULL, department VARCHAR(255), instructor VARCHAR(255), title VARCHAR(255))",
            "CREATE TABLE semester_lecture (id BIGINT PRIMARY KEY, created_at DATETIME(6) NOT NULL, updated_at DATETIME(6) NOT NULL, " +
                "academic_year VARCHAR(255), category VARCHAR(255), classification VARCHAR(255), credit INT NOT NULL, " +
                "extra_info LONGTEXT, semester INT NOT NULL, year INT NOT NULL, lecture_id BIGINT NOT NULL)",
            "CREATE TABLE lecture_evaluation (id BIGINT PRIMARY KEY, created_at DATETIME(6) NOT NULL, updated_at DATETIME(6) NOT NULL, " +
                "content LONGTEXT NOT NULL, gains DOUBLE, grade_satisfaction DOUBLE, is_hidden BIT(1) NOT NULL, " +
                "is_reported BIT(1) NOT NULL, life_balance DOUBLE, like_count BIGINT NOT NULL, rating DOUBLE NOT NULL, " +
                "teaching_skill DOUBLE, user_id VARCHAR(255) NOT NULL, semester_lecture_id BIGINT NOT NULL, from_snuev BIT(1) NOT NULL)",
            "CREATE TABLE evaluation_like (id BIGINT PRIMARY KEY, created_at DATETIME(6) NOT NULL, updated_at DATETIME(6) NOT NULL, " +
                "user_id VARCHAR(255) NOT NULL, lecture_evaluation_id BIGINT NOT NULL)",
            "CREATE TABLE evaluation_report (id BIGINT PRIMARY KEY, created_at DATETIME(6) NOT NULL, updated_at DATETIME(6) NOT NULL, " +
                "content LONGTEXT NOT NULL, is_hidden BIT(1) NOT NULL, user_id VARCHAR(255) NOT NULL, lecture_evaluation_id BIGINT NOT NULL)",
            "CREATE TABLE tag_group (id BIGINT PRIMARY KEY, created_at DATETIME(6) NOT NULL, updated_at DATETIME(6) NOT NULL, " +
                "color VARCHAR(255), name VARCHAR(255) NOT NULL, ordering INT NOT NULL, value_type VARCHAR(255) NOT NULL)",
            "CREATE TABLE tag (id BIGINT PRIMARY KEY, created_at DATETIME(6) NOT NULL, updated_at DATETIME(6) NOT NULL, " +
                "description VARCHAR(255), int_value INT, name VARCHAR(255) NOT NULL, ordering INT NOT NULL, " +
                "string_value VARCHAR(255), tag_group_id BIGINT NOT NULL)",
        ).forEach { ev.jdbc.execute(it) }
    }

    private fun seedEv() {
        ev.jdbc.update(
            "INSERT INTO lecture VALUES (?, NOW(6), NOW(6), '석박사통합', '', '전선', 'M1522.004700', 3, " +
                "'컴퓨터공학부', 'Chenglin Fan', '계산이론연구 (Theoretical Foundation of AI)')",
            EV_LECTURE_ID,
        )
        ev.jdbc.update(
            "INSERT INTO semester_lecture VALUES (?, NOW(6), NOW(6), '석박사통합', '', '전선', 3, NULL, 3, 2026, ?)",
            EV_SEMESTER_LECTURE_ID,
            EV_LECTURE_ID,
        )
        ev.jdbc.update(
            "INSERT INTO lecture_evaluation VALUES (?, NOW(6), NOW(6), '좋은 강의', 4, 4, b'0', b'0', 4, 5, 4.0, 4, ?, ?, b'0')",
            EV_EVALUATION_ID,
            userWithBoth.toHexString(),
            EV_SEMESTER_LECTURE_ID,
        )
        ev.jdbc.update(
            "INSERT INTO evaluation_like VALUES (1, NOW(6), NOW(6), ?, ?)",
            userDupNew.toHexString(),
            EV_EVALUATION_ID,
        )
        ev.jdbc.update(
            "INSERT INTO evaluation_like VALUES (2, NOW(6), NOW(6), ?, ?)",
            "없는-사용자",
            EV_EVALUATION_ID,
        )
        ev.jdbc.update("INSERT INTO tag_group VALUES (1, NOW(6), NOW(6), NULL, 'main', -1, 'LOGIC')")
        ev.jdbc.update("INSERT INTO tag_group VALUES (5, NOW(6), NOW(6), '#1BD0C8', '학과', 4, 'STRING')")
        ev.jdbc.update("INSERT INTO tag VALUES (1, NOW(6), NOW(6), '최근 등록된 강의평', NULL, '최신', 1, NULL, 1)")
        ev.jdbc.update("INSERT INTO tag VALUES (30, NOW(6), NOW(6), NULL, NULL, '컴퓨터공학부', 1, '컴퓨터공학부', 5)")
    }

    private fun dataSource(container: MySQLContainer) =
        DataSourceBuilder
            .create()
            .url(container.jdbcUrl)
            .username(container.username)
            .password(container.password)
            .build()

    private fun sha256Hex(value: String) = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))

    companion object {
        private val LONG_TITLE = "😀".repeat(300)
        private const val EV_LECTURE_ID = 65_000L
        private const val EV_SEMESTER_LECTURE_ID = 216_000L
        private const val EV_EVALUATION_ID = 33_000L

        @JvmStatic
        val targetMysql: MySQLContainer =
            MySQLContainer(TestImages.MYSQL)
                .withDatabaseName("snutt")
                .withUrlParam("rewriteBatchedStatements", "true")

        @JvmStatic
        val evMysql: MySQLContainer = MySQLContainer(TestImages.MYSQL).withDatabaseName("snutt_ev")

        @JvmStatic
        val mongo: GenericContainer<*> = GenericContainer(TestImages.MONGO).withExposedPorts(27017)
    }
}

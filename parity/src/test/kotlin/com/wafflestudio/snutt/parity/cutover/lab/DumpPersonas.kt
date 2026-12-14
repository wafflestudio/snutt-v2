package com.wafflestudio.snutt.parity.cutover.lab

import com.mongodb.client.MongoDatabase
import org.bson.Document
import org.bson.types.ObjectId
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant
import java.time.ZoneOffset
import java.util.Date
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.ln1p

/**
 * 외부 덤프(운영 스냅샷)에서 실제 사용자를 골라 lab 페르소나로 둔다. 덤프는 읽기만 하고 고친 데이터가 없다(토큰은 덤프의 credentialHash).
 *
 * 사용자별 특징은 큰 컬렉션을 사용자별 `$group`으로 먼저 줄인 뒤 합친다. 기준 시각은 덤프 안 최대 활동 시각이라 같은 덤프면 같은 사용자를 고른다.
 * 선정 규칙과 이름 표는 docs/cutover-e2e.md "외부 덤프". 리포트([report])에는 집계값만 쓴다(이메일·닉네임·토큰·제목 없음).
 *
 * [pins]: 페르소나 이름 → users._id. 규칙 대신 그 사용자를 쓴다(`-Dcutover.source.persona-pins`).
 */
class DumpPersonas(
    private val mongo: MongoDatabase,
    private val ev: JdbcTemplate,
    private val pins: Map<String, String> = emptyMap(),
) {
    /** 사용자 한 명의 집계. 개인정보는 담지 않는다(선정이 끝난 사용자만 [Selection.persona]에서 다시 읽는다). */
    class Features(
        val id: String,
    ) {
        var active = false
        var admin = false
        var token: String? = null
        var logins: Set<String> = emptySet()

        /** 이관이 구 토큰을 옮기는 조건(UserStep.legacyTokenHash: 활성, credential 로그인 키 중 문자열 하나 이상, credentialHash). */
        var migratableToken = false
        var hasEmail = false

        /** `true`·`false`, 필드가 없으면 null. */
        var emailVerified: Boolean? = null
        var appleTransfer = false
        var regYear = 0
        var lastLogin = 0L
        var timetableUpdated = 0L
        var deviceUpdated = 0L
        var timetables = 0
        var lectures = 0
        var customLectures = 0
        var bookmarks = 0
        var notifications = 0
        var friends = 0
        var themes = 0
        var devices = 0
        var osTypes: Set<String> = emptySet()
        var vacancies = 0
        var reminders = 0
        var diaries = 0
        var pushPreferences = 0
        var evaluations = 0
        var likes = 0

        /** 같은 credentialHash를 가진 활성 사용자 수(자기 포함). */
        var tokenOwners = 0

        /** 그중 이관이 구 토큰을 옮기려는 사용자 수(LegacyTokenStep이 2 이상이면 LEGACY_TOKEN_AMBIGUOUS로 버린다). */
        var migratableTokenOwners = 0

        /** 같은 credentialHash를 가진 사용자 수(비활성 포함, 자기 포함). */
        var allTokenOwners = 0

        val activity get() = maxOf(lastLogin, timetableUpdated, deviceUpdated)
        val guest get() = logins.isEmpty()

        val vector get() = doubleArrayOf(timetables, lectures, customLectures, bookmarks, notifications, friends)

        val featureCount get() = listOf(vacancies, reminders, diaries, pushPreferences).count { it > 0 }

        fun numbers(refMs: Long) =
            "시간표 ${timetables}개, 강의 ${lectures}개, 직접 만든 강의 $customLectures, 북마크 $bookmarks, 개인 알림 $notifications, " +
                "수락 친구 $friends, 내 테마 $themes, 기기 $devices(${osTypes.sorted().joinToString("+").ifEmpty { "없음" }}), " +
                "마지막 활동 ${(refMs - activity) / DAY_MS}일 전"

        private fun doubleArrayOf(vararg values: Int) = DoubleArray(values.size) { values[it].toDouble() }
    }

    /** 페르소나 하나의 선정 규칙. [population]은 비율의 분모(설명용), [cell]은 그 안의 후보. */
    private class Rule(
        val name: String,
        val what: String,
        val populationName: String,
        val population: (Features) -> Boolean,
        val cell: (Features) -> Boolean,
        val choose: (List<Features>) -> Features? = ::medoid,
        /** [cell]이 비었을 때 쓰는 셀(설명, 조건). 고른 페르소나 설명과 경고에 남긴다. */
        val fallback: Pair<String, (Features) -> Boolean>? = null,
    )

    class Selection(
        val personas: List<Persona>,
        val warnings: List<String>,
        val report: String,
    )

    fun select(): Selection {
        val started = System.nanoTime()
        val users = collect()
        val all = users.values.toList()
        // 미래 시각이나 단위가 틀린 이상값 하나가 90·365일 창을 비우지 않게 현재 시각을 상한으로 둔다(실제 덤프는 늘 과거라 결정성은 그대로다).
        val refMs = minOf(all.maxOf { it.activity }, System.currentTimeMillis())
        val warnings = mutableListOf<String>()

        fun recent(days: Int): (Features) -> Boolean = { it.activity >= refMs - days * DAY_MS }
        val base: (Features) -> Boolean = { it.active && !it.admin && !it.guest && it.migratableToken && it.allTokenOwners == 1 }
        val recent90 = all.filter { base(it) && recent(90)(it) }
        val recent365 = all.filter { base(it) && recent(365)(it) }
        val ttP90 = percentile(recent90.map { it.timetables }, 0.90)
        val lecP90 = percentile(recent90.map { it.lectures }, 0.90)
        val ttP99 = percentile(recent365.map { it.timetables }, 0.99)
        val ttP999 = percentile(recent365.map { it.timetables }, 0.999)
        val ttMax = recent365.maxOfOrNull { it.timetables } ?: 0
        val refYear = Instant.ofEpochMilli(refMs).atZone(ZoneOffset.UTC).year
        val in90: (Features) -> Boolean = { base(it) && recent(90)(it) }
        val in365: (Features) -> Boolean = { base(it) && recent(365)(it) }

        fun single(
            login: String,
            os: String,
        ): (Features) -> Boolean = { it.logins == setOf(login) && it.osTypes == setOf(os) }
        val rules =
            listOf(
                Rule("dump-local-ios", "로컬 로그인만, iOS 기기만", "90일 활동", in90, single("local", "IOS")),
                Rule("dump-local-android", "로컬 로그인만, Android 기기만", "90일 활동", in90, single("local", "ANDROID")),
                Rule("dump-kakao-ios", "카카오 로그인만, iOS 기기만", "90일 활동", in90, single("kakao", "IOS")),
                Rule("dump-kakao-android", "카카오 로그인만, Android 기기만", "90일 활동", in90, single("kakao", "ANDROID")),
                Rule("dump-google-android", "구글 로그인만, Android 기기만", "90일 활동", in90, single("google", "ANDROID")),
                Rule("dump-apple-ios", "애플 로그인만, iOS 기기만", "90일 활동", in90, single("apple", "IOS")),
                Rule(
                    "dump-light",
                    "$refYear 년 가입, 시간표 1개, 친구·테마·북마크 없음",
                    "90일 활동",
                    in90,
                    { it.regYear == refYear && it.timetables == 1 && it.friends == 0 && it.themes == 0 && it.bookmarks == 0 },
                ),
                Rule(
                    "dump-heavy",
                    "시간표 수 p90($ttP90) 이상, 강의 총합 p90($lecP90) 이상, 직접 만든 강의·북마크 있음",
                    "90일 활동",
                    in90,
                    { it.timetables >= ttP90 && it.lectures >= lecP90 && it.customLectures > 0 && it.bookmarks > 0 },
                ),
                Rule("dump-social", "수락 친구 3명 이상, 내 테마 있음", "90일 활동", in90, { it.friends >= 3 && it.themes > 0 }),
                Rule(
                    "dump-multi-auth",
                    "로컬 + 소셜 로그인",
                    "365일 활동",
                    in365,
                    { "local" in it.logins && it.logins.size > 1 },
                ),
                Rule("dump-apple-transfer", "credential.appleTransferSub 있음", "365일 활동", in365, { it.appleTransfer }),
                Rule(
                    "dump-ev-missing",
                    "이메일 있고 isEmailVerified 필드 없음",
                    "365일 활동",
                    in365,
                    { it.hasEmail && it.emailVerified == null },
                ),
                Rule("dump-no-email", "이메일 없음", "365일 활동", in365, { !it.hasEmail }),
                Rule(
                    "dump-unverified",
                    "이메일 있고 isEmailVerified=false",
                    "365일 활동",
                    in365,
                    { it.hasEmail && it.emailVerified == false },
                ),
                Rule("dump-facebook", "페이스북 로그인만", "365일 활동", in365, { it.logins == setOf("facebook") }),
                Rule(
                    "dump-extreme",
                    "시간표 수 p99($ttP99)~p99.9($ttP999) 중 강의 총합 최대",
                    "365일 활동",
                    in365,
                    { it.timetables in ttP99..ttP999 && it.timetables < ttMax },
                    { cell -> cell.sortedWith(compareByDescending<Features> { it.lectures }.thenBy { it.id }).firstOrNull() },
                ),
                Rule(
                    "dump-features",
                    "빈자리 알림·리마인더·일기장·푸시 설정 중 둘 이상",
                    "365일 활동",
                    in365,
                    { it.featureCount >= 2 },
                ),
                Rule(
                    "dump-evaluator",
                    "강의평 작성 + 강의평 공감",
                    "365일 활동",
                    in365,
                    { it.evaluations > 0 && it.likes > 0 },
                ),
                Rule("dump-no-device", "등록된 기기(userDevice, 삭제 안 됨) 없음", "365일 활동", in365, { it.devices == 0 }),
                Rule(
                    "dump-shared-token",
                    "credentialHash를 다른 활성 사용자와 공유(이관 대상 토큰 소유자 2명 이상)",
                    "365일 활동, 공유 토큰 포함",
                    { it.active && !it.admin && !it.guest && it.migratableToken && recent(365)(it) },
                    { it.migratableTokenOwners >= 2 },
                    fallback = "credentialHash를 비활성 사용자와만 공유" to { f: Features -> f.allTokenOwners >= 2 && f.tokenOwners == 1 },
                ),
                Rule(
                    "dump-guest",
                    "guest(로그인 수단 없이 credential.tempSeed만 있는 임시 계정)",
                    "전체 활성",
                    { it.active && !it.admin },
                    { it.guest && !it.migratableToken && it.token != null && it.allTokenOwners == 1 },
                ),
                Rule(
                    "admin",
                    "관리자(isAdmin). lab 트리거가 v1 관리자 API를 부를 때 쓴다. 가장 최근에 활동한 사람",
                    "전체 활성",
                    { it.active },
                    { it.admin && it.migratableToken && it.allTokenOwners == 1 },
                    { cell -> cell.sortedWith(compareByDescending<Features> { it.activity }.thenBy { it.id }).firstOrNull() },
                ),
            )

        pins.keys.filter { name -> rules.none { it.name == name } }.forEach { warnings += "dump 페르소나 고정: 모르는 이름 $it" }
        val taken = pins.values.toMutableSet()
        val chosen = mutableListOf<Triple<Rule, Features, String>>()
        val cellRows = mutableListOf<List<String>>()
        rules.forEach { rule ->
            val population = all.filter(rule.population)
            var what = rule.what
            var cell = population.filter(rule.cell)
            if (cell.isEmpty() && rule.fallback != null && rule.name !in pins) {
                warnings += "${rule.name}: 조건(${rule.what})에 맞는 사용자가 없어 대신 \"${rule.fallback.first}\"에서 고름"
                what = "${rule.fallback.first}(${rule.what}인 사용자는 0명)"
                cell = population.filter(rule.fallback.second)
            }
            val share = "${cell.size}/${population.size}(${percent(cell.size, population.size)})"
            val pinned = pins[rule.name]
            val picked =
                if (pinned != null) {
                    users[pinned] ?: run {
                        warnings += "${rule.name}: 고정한 사용자가 덤프에 없다"
                        null
                    }
                } else {
                    rule.choose(cell.filter { it.id !in taken })
                }
            if (picked == null) {
                if (pinned == null) warnings += "${rule.name}: 조건($what)에 맞는 사용자가 없어 건너뜀"
                cellRows += listOf(rule.name, what, rule.populationName, share + " (고르지 못함)")
                return@forEach
            }
            taken += picked.id
            val how = if (pinned != null) "고정(persona-pins)" else "셀 $what"
            val description = "$how. 셀 $share, 모집단 ${rule.populationName}. ${picked.numbers(refMs)}. ${tokenNote(picked)}"
            chosen += Triple(rule, picked, description)
            cellRows += listOf(rule.name, what, rule.populationName, share)
        }
        val personas = chosen.map { (rule, features, description) -> persona(rule.name, features, description) }
        val elapsed = (System.nanoTime() - started) / 1_000_000
        return Selection(personas, warnings, report(all, refMs, recent90, recent365, cellRows, elapsed))
    }

    private fun tokenNote(user: Features): String =
        when {
            !user.migratableToken ->
                "이관: credential에 로그인 수단이 없어 구 토큰을 옮기지 않는다(v2에서 이 토큰은 인증되지 않는 것이 기대값)"
            user.migratableTokenOwners > 1 ->
                "이관: 같은 토큰의 이관 대상 활성 사용자 ${user.migratableTokenOwners}명이라 LEGACY_TOKEN_AMBIGUOUS로 옮기지 않는다" +
                    "(v2에서 이 토큰은 인증되지 않는 것이 기대값. v1은 그중 한 계정으로 인증한다)"
            user.allTokenOwners > 1 ->
                "이관: 같은 토큰을 가진 다른 사용자 ${user.allTokenOwners - 1}명이 모두 비활성이라(이관은 활성 사용자의 토큰만 본다) " +
                    "이 사용자에게 구 토큰을 옮긴다"
            else -> "이관: 구 토큰을 옮긴다"
        }

    // ---- 집계 ----

    private fun collect(): Map<String, Features> {
        val users = HashMap<String, Features>(300_000)
        mongo
            .getCollection("users")
            .find()
            .projection(
                Document(
                    LOGIN_KEYS.associate { "credential.$it" to 1 } +
                        mapOf(
                            "credential.appleTransferSub" to 1,
                            "active" to 1,
                            "isAdmin" to 1,
                            "credentialHash" to 1,
                            "email" to 1,
                            "isEmailVerified" to 1,
                            "regDate" to 1,
                            "lastLoginTimestamp" to 1,
                        ),
                ),
            ).batchSize(BATCH)
            .forEach { doc ->
                val f = Features(doc.getObjectId("_id").toHexString())
                val credential = doc["credential"] as? Document ?: Document()
                f.active = doc["active"] == true
                f.admin = doc["isAdmin"] == true
                f.token = (doc["credentialHash"] as? String)?.takeIf { it.isNotBlank() }
                f.logins = LOGIN_KEYS.filter { (credential[it] as? String)?.isNotEmpty() == true }.map { LOGIN_NAMES.getValue(it) }.toSet()
                f.migratableToken = f.active && f.token != null && LOGIN_KEYS.any { credential[it] is String }
                f.hasEmail = (doc["email"] as? String)?.isNotBlank() == true
                f.emailVerified = doc["isEmailVerified"] as? Boolean
                f.appleTransfer = (credential["appleTransferSub"] as? String)?.isNotEmpty() == true
                f.regYear = (doc["regDate"] as? Date)?.toInstant()?.atZone(ZoneOffset.UTC)?.year ?: 0
                f.lastLogin = (doc["lastLoginTimestamp"] as? Number)?.toLong() ?: 0L
                users[f.id] = f
            }
        val allOwners =
            users.values
                .filter { it.token != null }
                .groupingBy { it.token }
                .eachCount()
        users.values.forEach { it.allTokenOwners = allOwners[it.token] ?: 0 }
        val active = users.values.filter { it.active && it.token != null }
        val owners = active.groupingBy { it.token }.eachCount()
        val migratableOwners = active.filter { it.migratableToken }.groupingBy { it.token }.eachCount()
        active.forEach {
            it.tokenOwners = owners.getValue(it.token)
            it.migratableTokenOwners = migratableOwners[it.token] ?: 0
        }

        fun each(
            collection: String,
            pipeline: List<Document>,
            block: (Features, Document) -> Unit,
        ) {
            mongo.getCollection(collection).aggregate(pipeline).allowDiskUse(true).batchSize(BATCH).forEach { doc ->
                users[doc["_id"]?.toString()]?.let { block(it, doc) }
            }
        }
        val noLectureId = Document("\$eq", listOf(Document("\$ifNull", listOf("\$\$this.lecture_id", null)), null))
        each(
            "timetables",
            listOf(
                group(
                    "\$user_id",
                    "count" to Document("\$sum", 1),
                    "lectures" to Document("\$sum", Document("\$size", Document("\$ifNull", listOf("\$lecture_list", emptyList<Any>())))),
                    "custom" to
                        Document(
                            "\$sum",
                            Document(
                                "\$size",
                                Document(
                                    "\$filter",
                                    Document(
                                        "input",
                                        Document("\$ifNull", listOf("\$lecture_list", emptyList<Any>())),
                                    ).append("cond", noLectureId),
                                ),
                            ),
                        ),
                    "updated" to Document("\$max", "\$updated_at"),
                ),
            ),
        ) { f, doc ->
            f.timetables = doc.int("count")
            f.lectures = doc.int("lectures")
            f.customLectures = doc.int("custom")
            f.timetableUpdated = (doc["updated"] as? Date)?.time ?: 0L
        }
        each(
            "userDevice",
            listOf(
                Document("\$match", Document("isDeleted", Document("\$ne", true))),
                group(
                    "\$userId",
                    "count" to Document("\$sum", 1),
                    "os" to Document("\$addToSet", "\$osType"),
                    "updated" to Document("\$max", "\$updatedAt"),
                ),
            ),
        ) { f, doc ->
            f.devices = doc.int("count")
            f.osTypes = (doc["os"] as List<*>).mapNotNull { it?.toString()?.uppercase() }.toSet()
            f.deviceUpdated = (doc["updated"] as? Date)?.time ?: 0L
        }
        each("bookmarks", countBy("\$user_id", Document("\$size", Document("\$ifNull", listOf("\$lectures", emptyList<Any>()))))) { f, d ->
            f.bookmarks = d.int("count")
        }
        each("notifications", listOf(Document("\$match", Document("user_id", Document("\$ne", null)))) + countBy("\$user_id")) { f, d ->
            f.notifications = d.int("count")
        }
        listOf("\$fromUserId", "\$toUserId").forEach { side ->
            each(
                "friend",
                listOf(Document("\$match", Document("isAccepted", true))) + countBy(side),
            ) { f, d -> f.friends += d.int("count") }
        }
        each("timetableTheme", listOf(Document("\$match", Document("isCustom", true))) + countBy("\$userId")) { f, d ->
            f.themes = d.int("count")
        }
        each("vacancy_notifications", countBy("\$userId")) { f, d -> f.vacancies = d.int("count") }
        each("diarySubmission", countBy("\$userId")) { f, d -> f.diaries = d.int("count") }
        each(
            "pushPreference",
            countBy("\$userId", Document("\$size", Document("\$ifNull", listOf("\$pushPreferences", emptyList<Any>())))),
        ) { f, d ->
            f.pushPreferences = d.int("count")
        }
        // 리마인더에는 사용자가 없다. 시간표로 사용자를 찾는다(리마인더는 수천 건).
        val reminderTables =
            mongo
                .getCollection("timetableLectureReminder")
                // countBy 는 _id 를 문자열로 바꾸므로 쓰지 않는다. timetables._id 와 맞추려면 원래 타입(ObjectId)이어야 한다.
                .aggregate(listOf(Document("\$group", Document("_id", "\$timetableId").append("count", Document("\$sum", 1)))))
                .associate { it["_id"] to it.int("count") }
                .filterKeys { it is ObjectId }
        reminderTables.keys.chunked(1_000).forEach { chunk ->
            mongo
                .getCollection("timetables")
                .find(Document("_id", Document("\$in", chunk)))
                .projection(Document("user_id", 1))
                .forEach { table -> users[table["user_id"]?.toString()]?.let { it.reminders += reminderTables.getValue(table["_id"]) } }
        }
        ev.query("SELECT user_id, COUNT(*) AS c FROM lecture_evaluation GROUP BY user_id") { rs ->
            users[rs.getString("user_id")]?.evaluations = rs.getInt("c")
        }
        ev.query("SELECT user_id, COUNT(*) AS c FROM evaluation_like GROUP BY user_id") { rs ->
            users[rs.getString("user_id")]?.likes = rs.getInt("c")
        }
        return users
    }

    private fun group(
        id: String,
        vararg fields: Pair<String, Any>,
    ) = Document("\$group", Document("_id", Document("\$toString", id)).apply { fields.forEach { (k, v) -> append(k, v) } })

    private fun countBy(
        id: String,
        value: Any = 1,
    ) = listOf(group(id, "count" to Document("\$sum", value)))

    private fun Document.int(key: String) = (this[key] as Number).toInt()

    // ---- 페르소나 ----

    /** 고른 사용자만 users·timetables에서 다시 읽어 [Persona]로 만든다. 시간표는 최근 학기 순으로 [MAX_TIMETABLES]개(가장 최근에 고친 시간표는 그 밖이어도 더한다). */
    private fun persona(
        name: String,
        features: Features,
        description: String,
    ): Persona {
        val user = mongo.getCollection("users").find(Document("_id", ObjectId(features.id))).first()!!
        val credential = user["credential"] as? Document ?: Document()
        val persona =
            Persona(
                name,
                description,
                features.id,
                user.getString("credentialHash"),
                email = (user["email"] as? String)?.takeIf { it.isNotBlank() },
                emailVerified = user["isEmailVerified"] == true,
                social =
                    SOCIAL_KEYS
                        .filter { (credential[it] as? String)?.isNotEmpty() == true }
                        .associate { LOGIN_NAMES.getValue(it) to "" },
            )
        persona.nickname =
            when (val nickname = user["nickname"]) {
                is Document -> "${nickname["nickname"]}#${nickname["tag"]}"
                else -> nickname?.toString()
            }
        val tables = mongo.getCollection("timetables")
        val owner = Document("user_id", Document("\$in", listOf(ObjectId(features.id), features.id)))
        // 앱은 콜드 스타트에 GET /v1/tables/recent(가장 최근에 고친 시간표)를 연다. 대표 시간표가 학기마다 있어 그것과 다를 수 있으니 표시해 둔다.
        val recent = tables.find(owner).sort(Document("updated_at", -1)).limit(1).first()
        val listed =
            tables
                .find(owner)
                .sort(Document(mapOf("year" to -1, "semester" to -1, "updated_at" to -1)))
                .limit(MAX_TIMETABLES)
                .toList()
        (listed + listOfNotNull(recent?.takeIf { r -> listed.none { it["_id"] == r["_id"] } }))
            .forEach { table ->
                persona.timetables +=
                    linkedMapOf(
                        "id" to table.getObjectId("_id").toHexString(),
                        "year" to table["year"],
                        "semester" to table["semester"],
                        "title" to table["title"],
                        "primary" to (table["is_primary"] == true),
                        "recent" to (table["_id"] == recent?.get("_id")),
                        "themeId" to (table["themeId"] as? ObjectId)?.toHexString(),
                        "lectures" to
                            (table["lecture_list"] as? List<*> ?: emptyList<Any>()).filterIsInstance<Document>().map { lecture ->
                                linkedMapOf(
                                    "timetableLectureId" to (lecture["_id"] as? ObjectId)?.toHexString(),
                                    "lectureId" to (lecture["lecture_id"] as? ObjectId)?.toHexString(),
                                    "courseTitle" to lecture["course_title"],
                                    // 시간 없는 강의(실습 등)는 시간표 격자 밖(상시강의)에 있어 첫 화면에 안 보인다
                                    "timed" to ((lecture["class_time_json"] as? List<*>)?.isNotEmpty() == true),
                                )
                            },
                    )
            }
        persona.ids["timetableCount"] = features.timetables
        persona.ids["legacyTokenMigrated"] = features.migratableToken && features.migratableTokenOwners == 1
        return persona
    }

    // ---- 리포트 ----

    private fun report(
        all: List<Features>,
        refMs: Long,
        recent90: List<Features>,
        recent365: List<Features>,
        cells: List<List<String>>,
        elapsedMs: Long,
    ): String {
        val active = all.filter { it.active }
        val population = recent365
        val out = StringBuilder()
        out.appendLine("# 덤프 페르소나 분포")
        out.appendLine()
        out.appendLine("집계값만 있다(이메일·닉네임·토큰·제목 없음). 기준 시각은 덤프 안 최대 활동 시각 ${Instant.ofEpochMilli(refMs)}.")
        out.appendLine("활동 시각 = max(lastLoginTimestamp, 시간표 updated_at, 삭제 안 된 기기 updatedAt). 집계 ${elapsedMs}ms.")
        out.appendLine()
        out.appendLine("| 구분 | 사용자 |")
        out.appendLine("|---|---|")
        out.appendLine("| 전체 | ${all.size} |")
        out.appendLine("| 활성 | ${active.size} |")
        out.appendLine("| 활성, 토큰을 다른 활성 사용자와 공유 | ${active.count { it.tokenOwners > 1 }} |")
        out.appendLine("| 활성, 토큰을 비활성 사용자와만 공유 | ${active.count { it.tokenOwners == 1 && it.allTokenOwners > 1 }} |")
        out.appendLine("| 활성 guest | ${active.count { it.guest }} |")
        out.appendLine("| 후보(활성, 관리자 아님, 로그인 수단 있음, 토큰 단독) 90일 활동 | ${recent90.size} |")
        out.appendLine("| 후보 365일 활동(아래 분포의 모집단) | ${recent365.size} |")
        out.appendLine()
        out.appendLine("## 페르소나 셀")
        out.appendLine()
        // 고른 사용자 한 명의 정확한 수치는 작은 셀에서 준식별자가 되므로 리포트에 쓰지 않는다(/status 의 description 에만 있다).
        out.appendLine("| 이름 | 셀 | 모집단 | 셀/모집단 |")
        out.appendLine("|---|---|---|---|")
        cells.forEach { out.appendLine("| ${it.joinToString(" | ")} |") }
        out.appendLine()
        out.appendLine("## 분포(후보 365일 활동, n=${population.size})")

        fun table(
            title: String,
            key: (Features) -> String,
        ) {
            out.appendLine()
            out.appendLine("### $title")
            out.appendLine()
            out.appendLine("| 값 | 사용자 | 비율 |")
            out.appendLine("|---|---|---|")
            population
                .groupingBy(key)
                .eachCount()
                .entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .forEach { (value, count) -> out.appendLine("| $value | $count | ${percent(count, population.size)} |") }
        }
        table("로그인 수단") { it.logins.sorted().joinToString("+") }
        table("플랫폼(삭제 안 된 기기 osType)") {
            it.osTypes
                .sorted()
                .joinToString("+")
                .ifEmpty { "기기 없음" }
        }
        table("이메일 상태") {
            when {
                !it.hasEmail -> "이메일 없음"
                it.emailVerified == null -> "이메일, isEmailVerified 없음"
                it.emailVerified == true -> "이메일, 인증"
                else -> "이메일, 미인증"
            }
        }
        table("최근성(마지막 활동)") {
            val days = (refMs - it.activity) / DAY_MS
            (listOf(7, 30, 90, 180, 365).firstOrNull { limit -> days < limit } ?: 365).let { limit -> "$limit 일 안" }
        }
        table("가입 연도") { it.regYear.toString() }
        table("수락 친구") { bucket(it.friends) }
        table("내 테마") { bucket(it.themes) }
        table("빈자리·리마인더·일기장·푸시 설정 중 쓰는 수") { it.featureCount.toString() }
        table("강의평 작성/공감") { "${if (it.evaluations > 0) "작성" else "-"}/${if (it.likes > 0) "공감" else "-"}" }
        out.appendLine()
        out.appendLine("### 분위")
        out.appendLine()
        out.appendLine("| 지표 | p25 | p50 | p75 | p90 | p99 | p99.9 | max |")
        out.appendLine("|---|---|---|---|---|---|---|---|")
        listOf<Pair<String, (Features) -> Int>>(
            "시간표 수" to { it.timetables },
            "시간표 강의 총합" to { it.lectures },
            "직접 만든 강의" to { it.customLectures },
            "북마크 강의" to { it.bookmarks },
            "개인 알림" to { it.notifications },
            "수락 친구" to { it.friends },
        ).forEach { (label, value) ->
            val values = population.map(value)
            val ps = listOf(0.25, 0.5, 0.75, 0.9, 0.99, 0.999).map { percentile(values, it) }
            out.appendLine("| $label | ${ps.joinToString(" | ")} | ${values.maxOrNull() ?: 0} |")
        }
        return out.toString()
    }

    private fun bucket(value: Int) = if (value >= 5) "5+" else value.toString()

    companion object {
        private const val DAY_MS = 86_400_000L
        private const val BATCH = 5_000
        private const val MAX_TIMETABLES = 6
        private val SOCIAL_KEYS = listOf("kakaoSub", "googleSub", "appleSub", "fbId")
        private val LOGIN_KEYS = listOf("localId") + SOCIAL_KEYS
        private val LOGIN_NAMES =
            mapOf("localId" to "local", "kakaoSub" to "kakao", "googleSub" to "google", "appleSub" to "apple", "fbId" to "facebook")

        /** 최근접 순위 백분위수. */
        fun percentile(
            values: List<Int>,
            p: Double,
        ): Int {
            if (values.isEmpty()) return 0
            val sorted = values.sorted()
            return sorted[(ceil(p * sorted.size).toInt() - 1).coerceIn(0, sorted.size - 1)]
        }

        private fun percent(
            part: Int,
            whole: Int,
        ) = if (whole == 0) "-" else "%.1f%%".format(part * 100.0 / whole)

        /**
         * 셀의 전형: 수치 특징(시간표 수, 강의 총합, 직접 만든 강의, 북마크, 개인 알림, 수락 친구)마다 셀 중앙값과의 log1p 차이를 더한 거리가
         * 가장 작은 사용자. 동률은 _id 순.
         */
        fun medoid(cell: List<Features>): Features? {
            if (cell.isEmpty()) return null
            val vectors = cell.map { it.vector }
            val medians =
                DoubleArray(vectors.first().size) { i ->
                    val sorted = vectors.map { it[i] }.sorted()
                    val n = sorted.size
                    if (n % 2 == 1) sorted[n / 2] else (sorted[n / 2 - 1] + sorted[n / 2]) / 2
                }
            return cell
                .zip(vectors)
                .minWithOrNull(
                    compareBy<Pair<Features, DoubleArray>> { (_, v) -> v.indices.sumOf { abs(ln1p(v[it]) - ln1p(medians[it])) } }
                        .thenBy { it.first.id },
                )?.first
        }
    }
}

package com.wafflestudio.snutt.parity.cutover.lab

import com.wafflestudio.snutt.parity.env.ParityContainers
import com.wafflestudio.snutt.parity.env.ParityEnvironment
import com.wafflestudio.snutt.parity.scenario.legacyApiKey
import com.wafflestudio.snutt.parity.seed.SeedDataSource
import org.bson.Document
import org.bson.types.ObjectId
import java.time.Instant
import java.util.Date
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * lab 사용자 한 명. UI 테스트와 replay 테스트가 이 값으로 로그인하거나 저장된 토큰을 쓴다.
 * [token]은 v1이 발급한 `x-access-token`이다(로컬 사용자는 v1 가입·로그인 API 응답, 소셜 전용 사용자는 v1과 같은 방식으로 만든
 * credentialHash). 컷오버 뒤에도 같은 값이 통해야 한다.
 */
class Persona(
    val name: String,
    val description: String,
    val userId: String,
    var token: String,
    val localId: String? = null,
    val password: String? = null,
    val email: String? = null,
    var emailVerified: Boolean = false,
    /** 제공자 → 소셜 id. */
    val social: Map<String, String> = emptyMap(),
    /** 제공자 → v2 stub이 받는 가짜 로그인 토큰([SocialStubs]). v1 단계에서는 통하지 않는다. */
    val socialLoginTokens: MutableMap<String, String> = linkedMapOf(),
    val fcmRegistrationId: String? = null,
) {
    var nickname: String? = null

    /** 시간표: `{id, year, semester, title, primary, lectures: [{timetableLectureId, lectureId, courseTitle}]}`. */
    val timetables = mutableListOf<Map<String, Any?>>()

    /** 그 밖에 앱이 캐시하거나 테스트가 쓰는 id(테마, 북마크한 강의, 친구 관계 등). */
    val ids = linkedMapOf<String, Any?>()

    fun toStatus(): Map<String, Any?> =
        linkedMapOf(
            "name" to name,
            "description" to description,
            "userId" to userId,
            "token" to token,
            "localId" to localId,
            "password" to password,
            "email" to email,
            "emailVerified" to emailVerified,
            "nickname" to nickname,
            "social" to social,
            "socialLoginTokens" to socialLoginTokens,
            "fcmRegistrationId" to fcmRegistrationId,
            "timetables" to timetables,
            "ids" to ids,
        )
}

/** v1 단계에서 만든 링크·딥링크. 컷오버 뒤 replay에 쓴다. */
class LabLinks {
    /** `GET /v1/friends/generate-link`가 준 requestToken. 키는 발급한 사용자. */
    val friendLinkTokens = linkedMapOf<String, String>()

    /** 사용자별 알림 deeplink(v1 `GET /v1/notification` 응답 그대로). 컷오버 직전에 다시 읽는다. */
    val notificationDeeplinks = linkedMapOf<String, List<String>>()
}

/**
 * lab 데이터. parity 시드([SeedDataSource]: 수강편람, 강의평 데이터, 레거시의 이상한 모양 사용자)를 v1 저장소에 넣고,
 * 그 위에 lab 사용자를 v1 API로 만든다(가입, 이메일 인증, 시간표, 강의, 테마, 친구, 강의평 등). API로 만들 수 없는 것
 * (소셜 전용 계정, 관리자, 서버가 만드는 알림, 강의 일기장 질문)은 v1 문서 모양 그대로 Mongo에 넣는다.
 */
class LabSeed(
    private val v1: LabHttp,
    /** iOS E2E 전용 페르소나 묶음(`iosrich`, `iosfriend`, `iosmulti`, `iosnewbie`, `iosunverified`)도 만든다. [LabConfig.iosPersonas] */
    private val iosPersonas: Boolean = false,
) {
    val personas = linkedMapOf<String, Persona>()
    val links = LabLinks()
    val warnings = mutableListOf<String>()

    /** parity 시드의 별칭(`lecture:os`, `theme:bob-published` …) → v1 ObjectId. */
    lateinit var aliases: Map<String, String>

    private val mongo get() = ParityEnvironment.mongoClient.getDatabase(ParityContainers.MONGO_DATABASE)

    fun seed() {
        ParityEnvironment.resetV1()
        val loaded = SeedDataSource.load(ParityEnvironment.legacyStores())
        aliases = loaded.aliases.associate { it.name to it.v1 }
        seedUsers(loaded.users)
        diaryDefinitions()
        admin()
        rich()
        rich("webrich", "labwebrich", withLinks = false)
        friend()
        newbie()
        unverified()
        socialOnly("kakao", "4100000001", "labkakao@kakao.com")
        socialOnly("google", "110000000000000000001", "labgoogle@gmail.com")
        socialOnly("apple", "001234.labapple0001.0001", "labapple@privaterelay.appleid.com")
        socialOnly("facebook", "10200000000000001", null)
        multi()
        friendships()
        if (iosPersonas) {
            // Android 와 iOS 가 한 lab 에서 돌 때 서로의 사용자를 바꾸지 않게 같은 모양의 묶음을 하나 더 만든다(이름 앞에 ios).
            rich("iosrich", "labiosrich", privateTheme = true)
            friend("ios")
            newbie("ios")
            unverified("ios")
            multi("ios", kakao = "4100000098", google = "110000000000000000098")
            friendships("ios")
        }
        refreshNotificationDeeplinks()
    }

    /** 덤프 모드에서 쓴 분포 리포트([DumpPersonas]). */
    var dumpProfile: java.nio.file.Path? = null
        private set

    /**
     * 외부 덤프를 그대로 넣는다. [profile]을 주면 덤프의 실제 사용자를 골라 `dump-*` 페르소나와 `admin`으로 두고([DumpPersonas]) 분포
     * 리포트를 그 경로에 쓴다. 덤프는 고치지 않는다(페르소나는 덤프의 credentialHash를 토큰으로 쓴다).
     * [com.wafflestudio.snutt.parity.env.SnapshotDataSource]는 역할 사용자가 없으면 멈추므로 Mongo·EV 복원만 쓴다.
     */
    fun seedFromDump(
        snapshot: com.wafflestudio.snutt.parity.env.SnapshotDataSource,
        profile: java.nio.file.Path? = null,
        pins: Map<String, String> = emptyMap(),
    ) {
        ParityEnvironment.resetV1()
        snapshot.restore()
        aliases = emptyMap()
        if (profile == null) return
        // 페르소나 선정은 보조 기능이다. 실패해도 덤프 lab(과 CutoverSnapshotTest)은 페르소나 없이 뜬다. 메시지에 원문 값이 섞이지 않게 예외 종류만 남긴다.
        val selection =
            runCatching { DumpPersonas(mongo, ParityEnvironment.legacyStores().ev, pins).select() }
                .getOrElse { e ->
                    warnings += "덤프 페르소나 선정 실패(${e::class.java.simpleName}). 페르소나 없이 뜬다"
                    return
                }
        selection.personas.forEach { personas[it.name] = it }
        warnings += selection.warnings
        java.nio.file.Files
            .createDirectories(profile.parent)
        java.nio.file.Files
            .writeString(profile, selection.report)
        dumpProfile = profile
    }

    /** 덤프의 활성 사용자 중 구 토큰이 하나뿐인 사용자(이관이 토큰을 옮기는 사용자): `(users._id, credentialHash)`. */
    fun dumpUsers(limit: Int): List<Pair<String, String>> {
        val users = mongo.getCollection("users")
        val tokens =
            users
                .find(Document("active", true))
                .projection(Document(mapOf("credentialHash" to 1)))
                .mapNotNull { doc -> doc.getString("credentialHash")?.let { doc.getObjectId("_id").toHexString() to it } }
                .toList()
        val shared =
            tokens
                .groupingBy { it.second }
                .eachCount()
                .filterValues { it > 1 }
                .keys
        return tokens.filter { it.second !in shared }.take(limit)
    }

    private fun step(
        what: String,
        block: () -> Unit,
    ) {
        try {
            block()
        } catch (e: Exception) {
            warnings += "$what: ${e.message}"
        }
    }

    fun lecture(alias: String): String = aliases.getValue("lecture:$alias")

    /**
     * parity 시드의 레거시 모양 사용자 중 활성이고 토큰이 하나뿐인 사용자를 `seed-<별칭>` 페르소나로 둔다(isEmailVerified 없는 계정,
     * 이메일 없는 Apple 계정, 같은 학기 대표 시간표 둘 등). 토큰은 시드의 credentialHash다.
     */
    private fun seedUsers(users: Map<String, com.wafflestudio.snutt.parity.seed.SeedUser>) {
        listOf("alice", "bob", "carol", "dave", "frank-new").mapNotNull { users[it] }.forEach { user ->
            val persona =
                Persona(
                    "seed-${user.alias}",
                    "parity 시드 사용자 ${user.alias}(docs/parity.md \"시드\")",
                    user.id.toHexString(),
                    user.token,
                    user.localId,
                    user.password,
                    fcmRegistrationId = mapOf("alice" to "fcm-alice", "bob" to "fcm-bob")[user.alias],
                )
            personas[persona.name] = persona
            step("${persona.name}: 시간표") { refreshTimetables(persona) }
            step("${persona.name}: 내 정보") { me(persona) }
        }
        users["alice"]?.let { alice -> personas.getValue("seed-alice").ids["friendId:bob"] = aliases["friend:alice-bob"] }
    }

    // ---- Mongo에 직접 넣는 것 ----

    private fun diaryDefinitions() {
        val types = listOf("수업 진행", "과제 공지", "시험 공지").map { ObjectId() to it }
        mongo.getCollection("diaryDailyClassType").insertMany(
            types.map { (id, name) ->
                Document(
                    mapOf(
                        "_id" to id,
                        "name" to name,
                        "active" to true,
                    ),
                )
            },
        )
        mongo.getCollection("diaryQuestion").insertOne(
            Document(
                mapOf(
                    "_id" to ObjectId(),
                    "question" to "오늘 수업은 어땠나요?",
                    "shortQuestion" to "수업 만족도",
                    "answers" to listOf("좋았어요", "보통이에요", "아쉬웠어요"),
                    "shortAnswers" to listOf("좋음", "보통", "아쉬움"),
                    "targetDailyClassTypeIds" to types.map { it.first },
                    "active" to true,
                ),
            ),
        )
    }

    /** v1 `AuthService.generateCredentialHash`와 같은 모양(credential JSON의 HMAC-SHA256 hex). */
    private fun credentialHash(credential: Document): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(ParityContainers.LEGACY_SECRET_KEY.toByteArray(), "HmacSHA256"))
        return mac.doFinal(credential.toJson().toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private fun insertUser(
        credential: Document,
        email: String?,
        nickname: String,
        isAdmin: Boolean = false,
        isEmailVerified: Boolean = false,
    ): Pair<ObjectId, String> {
        val id = ObjectId()
        val token = credentialHash(credential)
        val now = Date.from(Instant.now())
        mongo.getCollection("users").insertOne(
            Document(
                listOfNotNull(
                    "_id" to id,
                    email?.let { "email" to it },
                    "nickname" to nickname,
                    "isEmailVerified" to isEmailVerified,
                    "credential" to credential,
                    "credentialHash" to token,
                    "active" to true,
                    "isAdmin" to isAdmin,
                    "regDate" to now,
                    "lastLoginTimestamp" to now.time,
                    "notificationCheckedAt" to now,
                ).toMap(),
            ),
        )
        return id to token
    }

    private fun admin() {
        val password =
            org.springframework.security.crypto.bcrypt
                .BCryptPasswordEncoder(4)
                .encode("labadmin1")
        val (id, token) =
            insertUser(
                Document(mapOf("localId" to "labadmin", "localPw" to password)),
                "labadmin@snu.ac.kr",
                "관리자#0001",
                isAdmin = true,
            )
        personas["admin"] =
            Persona(
                "admin",
                "관리자(isAdmin). lab 트리거가 v1 관리자 API를 부를 때 쓴다",
                id.toHexString(),
                token,
                "labadmin",
                "labadmin1",
                "labadmin@snu.ac.kr",
            )
    }

    /** 서버가 만든 것과 같은 모양의 알림. deeplink 형식은 v1 `DeeplinkType`(운영은 `snutt://`). */
    fun insertNotification(
        userId: String?,
        title: String,
        message: String,
        type: Int,
        deeplink: String?,
    ): String {
        // 알림 목록은 created_at 순이다. 같은 밀리초에 넣으면 순서가 정해지지 않으므로 겹치지 않게 한다.
        Thread.sleep(3)
        val id = ObjectId()
        mongo.getCollection("notifications").insertOne(
            Document(
                listOfNotNull(
                    "_id" to id,
                    userId?.let { "user_id" to ObjectId(it) },
                    "title" to title,
                    "message" to message,
                    "type" to type,
                    deeplink?.let { "deeplink" to it },
                    "created_at" to Date.from(Instant.now()),
                ).toMap(),
            ),
        )
        return id.toHexString()
    }

    // ---- v1 API로 만드는 것 ----

    private fun register(
        localId: String,
        password: String,
        email: String?,
    ): Pair<String, String> {
        val response =
            v1
                .post(
                    "/v1/auth/register_local",
                    mapOf("id" to localId, "password" to password, "email" to email),
                ).require2xx("가입 $localId")
        return response.text("user_id") to response.text("token")
    }

    private fun me(persona: Persona) {
        val me = v1.get("/v1/users/me", persona.token).require2xx("내 정보").json!!
        val nickname = me.path("nickname")
        persona.nickname =
            if (nickname.isObject) "${nickname.path("nickname").asString()}#${nickname.path("tag").asString()}" else nickname.asString()
    }

    private fun verifyEmail(persona: Persona) {
        val since = Captures.mails.size
        v1.post("/v1/user/email/verification", mapOf("email" to persona.email), persona.token).require2xx("인증 메일 요청")
        val code = waitForCode(persona.email!!, since)
        v1.post("/v1/user/email/verification/code", mapOf("code" to code), persona.token).require2xx("인증 코드 확인")
        persona.emailVerified = true
    }

    fun waitForCode(
        email: String,
        since: Int,
    ): String {
        repeat(100) {
            Captures.mails
                .drop(since)
                .lastOrNull { it.to == email && it.code != null }
                ?.let { return it.code!! }
            Thread.sleep(100)
        }
        error("$email 로 간 메일 코드를 10초 안에 받지 못했다(shim capture 확인)")
    }

    private fun createTimetable(
        persona: Persona,
        year: Int,
        semester: Int,
        title: String,
    ): String {
        v1.post("/v1/tables", mapOf("year" to year, "semester" to semester, "title" to title), persona.token).require2xx("시간표 $title")
        return findTimetable(persona, year, semester, title)
    }

    private fun findTimetable(
        persona: Persona,
        year: Int,
        semester: Int,
        title: String,
    ): String =
        v1
            .get("/v1/tables", persona.token)
            .require2xx("시간표 목록")
            .json!!
            .first { it.path("year").asInt() == year && it.path("semester").asInt() == semester && it.path("title").asString() == title }
            .path("_id")
            .asString()

    private fun addLecture(
        persona: Persona,
        timetableId: String,
        lectureAlias: String,
    ) = step("${persona.name}: 강의 $lectureAlias 추가") {
        v1.post("/v1/tables/$timetableId/lecture/${lecture(lectureAlias)}", null, persona.token).require2xx("강의 추가")
    }

    private fun addCustomLecture(
        persona: Persona,
        timetableId: String,
        title: String,
        day: Int,
        start: Int,
        end: Int,
    ) = step("${persona.name}: 직접 만든 강의 $title") {
        v1
            .post(
                "/v1/tables/$timetableId/lecture",
                mapOf(
                    "course_title" to title,
                    "instructor" to "나",
                    "credit" to 0,
                    "class_time_json" to listOf(mapOf("day" to day, "place" to "학생회관", "startMinute" to start, "endMinute" to end)),
                    "remark" to "lab",
                    "color" to mapOf("fg" to "#FFFFFF", "bg" to "#123456"),
                    "colorIndex" to 0,
                ),
                persona.token,
            ).require2xx("직접 만든 강의")
    }

    /** 페르소나의 시간표 목록과 강의 id를 v1 응답에서 다시 읽는다. */
    fun refreshTimetables(persona: Persona) {
        persona.timetables.clear()
        val briefs = v1.get("/v1/tables", persona.token).require2xx("시간표 목록").json!!
        briefs.forEach { brief ->
            val id = brief.path("_id").asString()
            val table = v1.get("/v1/tables/$id", persona.token).require2xx("시간표 $id").json!!
            persona.timetables +=
                linkedMapOf(
                    "id" to id,
                    "year" to table.path("year").asInt(),
                    "semester" to table.path("semester").asInt(),
                    "title" to table.path("title").asString(),
                    "primary" to (table.path("isPrimary").takeIf { it.isBoolean }?.asBoolean() ?: brief.path("isPrimary").asBoolean(false)),
                    "themeId" to table.path("themeId").takeIf { it.isString }?.asString(),
                    "lectures" to
                        table.path("lecture_list").values().map { lecture ->
                            linkedMapOf(
                                "timetableLectureId" to lecture.path("_id").asString(),
                                "lectureId" to lecture.path("lecture_id").takeIf { it.isString }?.asString(),
                                "courseTitle" to lecture.path("course_title").asString(),
                            )
                        },
                )
        }
    }

    /** 색 셋짜리 내 테마를 v1 API로 만든다. id는 `ids.customThemeId`. */
    private fun customTheme(
        persona: Persona,
        name: String,
    ) {
        val colors =
            listOf("#E54459" to "#FFFFFF", "#F58D3D" to "#FFFFFF", "#7AC73F" to "#FFFFFF").map { (bg, fg) -> mapOf("bg" to bg, "fg" to fg) }
        persona.ids["customThemeId"] =
            v1.post("/v1/themes", mapOf("name" to name, "colors" to colors), persona.token).require2xx("테마 $name").text("id")
    }

    private fun localPersona(
        name: String,
        description: String,
        localId: String,
        password: String,
        email: String?,
        fcm: String?,
    ): Persona {
        val (userId, token) = register(localId, password, email)
        val persona = Persona(name, description, userId, token, localId, password, email, fcmRegistrationId = fcm)
        personas[name] = persona
        if (fcm != null) {
            step("$name: 기기 등록") {
                v1
                    .call(
                        "POST",
                        "/v1/user/device/$fcm",
                        null,
                        persona.token,
                        mapOf("x-os-type" to "android", "x-app-version" to "3.13.2"),
                    ).require2xx("기기 등록")
            }
        }
        step("$name: 내 정보") { me(persona) }
        return persona
    }

    /**
     * 데이터가 많은 로컬 사용자. `rich`는 Android·replay가, 같은 내용의 `webrich`는 웹 E2E가, `iosrich`는 iOS E2E가 쓴다(한 lab에서
     * 클라이언트들이 같은 사용자의 데이터를 서로 바꾸지 않게). 친구 초대 링크는 [withLinks]일 때만, 친구 관계는 [friendships]가 만든다.
     * [privateTheme]이면 공개하지 않은 커스텀 테마 "랩 비공개 테마"(색 2개)를 하나 더 만든다. iOS 4.3.3의 시간표 테마 화면은 비공개 테마만
     * 커스텀 테마로 보여 줘서(ThemeSettingsScene `status == .customPrivate`) 공개한 "랩 테마"를 열 수 없기 때문이다(iOS E2E 전용).
     */
    private fun rich(
        name: String = "rich",
        localId: String = "labrich",
        withLinks: Boolean = true,
        privateTheme: Boolean = false,
    ) {
        val p =
            localPersona(
                name,
                "데이터가 많은 로컬 사용자(이메일 인증, 여러 학기 시간표, 직접 만든 강의, 북마크, 테마, 빈자리 알림, 일기장, 리마인더, 딥링크 알림, 강의평)",
                localId,
                "labpass12",
                "$localId@snu.ac.kr",
                "fcm-lab-$name",
            )
        step("$name: 이메일 인증") { verifyEmail(p) }
        var main: String? = null
        var planB: String? = null
        step("$name: 시간표") {
            main = createTimetable(p, 2026, 3, "가을 메인")
            planB = createTimetable(p, 2026, 3, "가을 플랜B")
            val spring = createTimetable(p, 2026, 1, "봄 학기")
            val lastYear = createTimetable(p, 2025, 3, "작년 가을")
            addLecture(p, main!!, "os")
            addLecture(p, main!!, "ds")
            addCustomLecture(p, main!!, "동아리 회의", 4, 1080, 1200)
            addLecture(p, planB!!, "arch")
            addLecture(p, planB!!, "writing")
            addLecture(p, spring, "os-spring")
            addLecture(p, lastYear, "discrete")
            addCustomLecture(p, lastYear, "스터디", 5, 600, 720)
            v1.post("/v1/tables/$main/primary", null, p.token).require2xx("대표 시간표")
        }
        step("$name: 북마크") {
            listOf("writing", "online").forEach {
                v1.post("/v1/bookmarks/lecture", mapOf("lecture_id" to lecture(it)), p.token).require2xx("북마크 $it")
            }
        }
        step("$name: 테마") {
            val created =
                v1
                    .post(
                        "/v1/themes",
                        mapOf(
                            "name" to "랩 테마",
                            "colors" to listOf(mapOf("bg" to "#1D99E8", "fg" to "#FFFFFF"), mapOf("bg" to "#F58D3D", "fg" to "#FFFFFF")),
                        ),
                        p.token,
                    ).require2xx("테마 만들기")
            val themeId = created.text("id")
            p.ids["customThemeId"] = themeId
            v1.call("PUT", "/v1/tables/$planB/theme", mapOf("themeId" to themeId), p.token).require2xx("시간표 테마 지정")
            v1.post("/v1/themes/$themeId/publish", mapOf("publishName" to "랩 공개 테마", "isAnonymous" to false), p.token).require2xx("테마 공개")
            val downloaded =
                v1
                    .post(
                        "/v1/themes/${aliases.getValue("theme:bob-published")}/download",
                        mapOf("name" to "받은 테마"),
                        p.token,
                    ).require2xx("테마 받기")
            p.ids["downloadedThemeId"] = downloaded.text("id")
            if (privateTheme) {
                p.ids["privateThemeId"] =
                    v1
                        .post(
                            "/v1/themes",
                            mapOf(
                                "name" to "랩 비공개 테마",
                                "colors" to listOf(mapOf("bg" to "#E54459", "fg" to "#FFFFFF"), mapOf("bg" to "#7AC73F", "fg" to "#FFFFFF")),
                            ),
                            p.token,
                        ).require2xx("비공개 테마 만들기")
                        .text("id")
            }
        }
        step("$name: 빈자리 알림") {
            v1.post("/v1/vacancy-notifications/lectures/${lecture("online")}", null, p.token).require2xx("빈자리 알림")
            p.ids["vacancyLectureId"] = lecture("online")
        }
        step("$name: 강의 일기장") {
            val question =
                mongo
                    .getCollection("diaryQuestion")
                    .find()
                    .first()!!
                    .getObjectId("_id")
                    .toHexString()
            v1
                .post(
                    "/v1/diary",
                    mapOf(
                        "lectureId" to lecture("os"),
                        "dailyClassTypes" to listOf("수업 진행"),
                        "questionAnswers" to listOf(mapOf("questionId" to question, "answerIndex" to 0)),
                        "comment" to "랩 일기",
                    ),
                    p.token,
                ).require2xx("일기 쓰기")
        }
        refreshTimetables(p)
        step("$name: 리마인더") {
            val os =
                p.timetables
                    .first { it["id"] == main }
                    .lectures()
                    .first { it["lectureId"] == lecture("os") }
            v1
                .call(
                    "PUT",
                    "/v1/tables/$main/lecture/${os["timetableLectureId"]}/reminder",
                    mapOf("option" to "TEN_MINUTES_BEFORE"),
                    p.token,
                ).require2xx("리마인더")
        }
        step("$name: 딥링크 알림") {
            val os =
                p.timetables
                    .first { it["id"] == main }
                    .lectures()
                    .first { it["lectureId"] == lecture("os") }
            insertNotification(
                p.userId,
                "강의 변경",
                "운영체제 강의실이 바뀌었습니다",
                2,
                "snutt://timetable-lecture?timetableId=$main&lectureId=${os["lectureId"]}",
            )
            insertNotification(p.userId, "빈자리", "인공지능 개론에 빈자리가 생겼습니다", 4, "snutt://vacancy")
            insertNotification(p.userId, "친구", "친구 요청이 왔습니다", 5, "snutt://friends?openDrawer=true")
            insertNotification(
                p.userId,
                "북마크",
                "관심 강좌가 바뀌었습니다",
                2,
                "snutt://bookmarks?year=2026&semester=AUTUMN&lectureId=${lecture("online")}",
            )
            insertNotification(p.userId, "강의 일기장", "오늘 수업은 어땠나요?", 7, "snutt://diary?lectureId=${lecture("os")}&courseTitle=운영체제")
            insertNotification(p.userId, "공지", "딥링크 없는 알림", 0, null)
        }
        step("$name: 강의평") {
            val semesterLectures =
                ParityEnvironment.evSource.jdbc.queryForList(
                    "SELECT sl.id FROM semester_lecture sl JOIN lecture l ON l.id = sl.lecture_id " +
                        "WHERE sl.year = 2026 AND sl.semester = 3 AND l.course_number IN ('M1522.000800', 'L0440.000600') ORDER BY sl.id",
                    Long::class.java,
                )
            semesterLectures.forEach { id ->
                v1
                    .post(
                        "/v1/ev-service/v1/semester-lectures/$id/evaluations",
                        mapOf(
                            "content" to "랩 사용자가 쓴 강의평입니다. 컷오버 뒤에도 그대로 보여야 합니다.",
                            "grade_satisfaction" to 4.0,
                            "teaching_skill" to 4.0,
                            "gains" to 5.0,
                            "life_balance" to 3.0,
                            "rating" to 4.0,
                        ),
                        p.token,
                    ).require2xx("강의평 $id")
            }
            p.ids["evaluatedSemesterLectureIds"] = semesterLectures
        }
        if (withLinks) {
            step("$name: 친구 초대 링크") {
                links.friendLinkTokens[name] = v1.get("/v1/friends/generate-link", p.token).require2xx("초대 링크").text("requestToken")
            }
        }
    }

    private fun friend(prefix: String = "") {
        val name = "${prefix}friend"
        val p =
            localPersona(
                name,
                "${prefix}rich와 친구인 로컬 사용자(이메일 인증, 대표 시간표, 내 테마)",
                "lab$name",
                "labpass12",
                "lab$name@snu.ac.kr",
                "fcm-lab-$name",
            )
        step("$name: 이메일 인증") { verifyEmail(p) }
        step("$name: 테마") { customTheme(p, "친구 테마") }
        step("$name: 시간표") {
            val main = createTimetable(p, 2026, 3, "친구 시간표")
            addLecture(p, main, "os")
            addLecture(p, main, "writing")
            v1.post("/v1/tables/$main/primary", null, p.token).require2xx("대표 시간표")
        }
        refreshTimetables(p)
    }

    private fun newbie(prefix: String = "") {
        val name = "${prefix}newbie"
        val p = localPersona(name, "방금 가입해 아무 데이터도 없는 로컬 사용자", "lab$name", "labpass12", null, null)
        step("$name: 시간표") { refreshTimetables(p) }
    }

    private fun unverified(prefix: String = "") {
        val name = "${prefix}unverified"
        val p = localPersona(name, "이메일을 등록했지만 인증하지 않은 로컬 사용자", "lab$name", "labpass12", "lab$name@snu.ac.kr", null)
        step("$name: 시간표") {
            createTimetable(p, 2026, 3, "미인증 시간표")
            refreshTimetables(p)
        }
    }

    /** 소셜로만 가입한 사용자. v1 소셜 가입이 만드는 문서 모양(credential의 제공자 필드만, email은 제공자 이메일)으로 넣는다. */
    private fun socialOnly(
        provider: String,
        socialId: String,
        email: String?,
    ) {
        val credential =
            when (provider) {
                "kakao" -> Document(mapOf("kakaoSub" to socialId, "kakaoEmail" to email))
                "google" -> Document(mapOf("googleSub" to socialId, "googleEmail" to email))
                "apple" -> Document(mapOf("appleSub" to socialId, "appleEmail" to email))
                "facebook" -> Document(mapOf("fbId" to socialId, "fbName" to "랩 페이스북"))
                else -> error(provider)
            }
        val nickname = "${provider}랩#${(1000..9999).random()}"
        val (id, token) = insertUser(credential, email, nickname)
        val p =
            Persona(
                provider,
                "$provider 로만 가입한 사용자(Mongo에 v1 문서 모양으로 넣음)",
                id.toHexString(),
                token,
                email = email,
                social = mapOf(provider to socialId),
                fcmRegistrationId = "fcm-lab-$provider",
            )
        p.nickname = nickname
        personas[provider] = p
        p.socialLoginTokens[provider] = SocialStubs.register(provider, socialId, email)
        if (provider == "facebook") p.socialLoginTokens["facebook-id-token"] = SocialStubs.facebookIdToken(socialId, email)
        step("$provider: 시간표") {
            val main = createTimetable(p, 2026, 3, "$provider 시간표")
            addLecture(p, main, "ds")
            v1.post("/v1/tables/$main/primary", null, p.token).require2xx("대표 시간표")
            refreshTimetables(p)
        }
    }

    /** 로컬로 가입한 뒤 카카오·구글을 연결한 사용자. 연결은 제공자를 부르므로 v1 attach 결과와 같은 필드를 Mongo에 더한다. */
    private fun multi(
        prefix: String = "",
        kakao: String = "4100000099",
        google: String = "110000000000000000099",
    ) {
        val name = "${prefix}multi"
        val p = localPersona(name, "로컬 + 카카오 + 구글 로그인을 모두 가진 사용자", "lab$name", "labpass12", "lab$name@snu.ac.kr", null)
        mongo.getCollection("users").updateOne(
            Document("_id", ObjectId(p.userId)),
            Document(
                "\$set",
                Document(
                    mapOf(
                        "credential.kakaoSub" to kakao,
                        "credential.kakaoEmail" to "lab$name@kakao.com",
                        "credential.googleSub" to google,
                        "credential.googleEmail" to "lab$name@gmail.com",
                    ),
                ),
            ),
        )
        val withSocial =
            Persona(
                p.name,
                p.description,
                p.userId,
                p.token,
                p.localId,
                p.password,
                p.email,
                social =
                    mapOf(
                        "kakao" to kakao,
                        "google" to google,
                    ),
            )
        withSocial.nickname = p.nickname
        withSocial.socialLoginTokens["kakao"] = SocialStubs.register("kakao", kakao, "lab$name@kakao.com")
        withSocial.socialLoginTokens["google"] = SocialStubs.register("google", google, "lab$name@gmail.com")
        personas[name] = withSocial
        step("$name: 테마") { customTheme(withSocial, "멀티 테마") }
        step("$name: 시간표") {
            createTimetable(withSocial, 2026, 3, "멀티 시간표")
            refreshTimetables(withSocial)
        }
    }

    private fun friendships(prefix: String = "") {
        val rich = personas.getValue("${prefix}rich")
        val friend = personas.getValue("${prefix}friend")
        val multi = personas.getValue("${prefix}multi")
        step("친구: ${rich.name} ↔ ${friend.name}") {
            v1.post("/v1/friends", mapOf("nickname" to friend.nickname), rich.token).require2xx("친구 요청")
            val requested = pendingRequestFrom(friend, rich)
            v1.post("/v1/friends/$requested/accept", null, friend.token).require2xx("친구 수락")
            rich.ids["friendId:friend"] = requested
            friend.ids["friendId:rich"] = requested
        }
        step("친구: ${multi.name} → ${rich.name} 요청(대기)") {
            v1.post("/v1/friends", mapOf("nickname" to rich.nickname), multi.token).require2xx("친구 요청")
            rich.ids["pendingFriendId:multi"] = pendingRequestFrom(rich, multi)
        }
    }

    private fun pendingRequestFrom(
        receiver: Persona,
        sender: Persona,
    ): String {
        val list = v1.get("/v1/friends?state=REQUESTED", receiver.token).require2xx("받은 친구 요청").json!!
        val content = if (list.has("content")) list.path("content") else list
        return content.first { it.path("userId").asString() == sender.userId }.path("id").asString()
    }

    /** 각 페르소나의 알림 deeplink를 v1 API로 다시 읽는다(컷오버 직전에 부른다). */
    fun refreshNotificationDeeplinks() {
        personas.values.forEach { persona ->
            step("${persona.name}: 알림 deeplink") {
                val list = v1.get("/v1/notification?offset=0&limit=50", persona.token).require2xx("알림").json!!
                links.notificationDeeplinks[persona.name] =
                    list.values().mapNotNull { it.path("deeplink").takeIf { d -> d.isString }?.asString() }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.lectures() = this["lectures"] as List<Map<String, Any?>>

    companion object {
        fun apiKeys(): Map<String, String> = listOf("ios", "android", "web").associateWith { legacyApiKey(it) }

        fun v1Client(baseUrl: String) =
            LabHttp(
                baseUrl,
                mapOf(
                    "x-access-apikey" to legacyApiKey("ios"),
                    "x-os-type" to "ios",
                    "x-os-version" to "18.0",
                    "x-app-version" to "4.3.3",
                    "x-app-type" to "release",
                    "x-cutover-client" to "lab-seed",
                ),
            )
    }
}

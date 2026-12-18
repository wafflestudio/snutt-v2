package com.wafflestudio.snutt.parity.cutover.lab

import com.wafflestudio.snutt.core.common.client.LocalizedMessage
import com.wafflestudio.snutt.core.common.enums.Semester
import com.wafflestudio.snutt.core.common.push.Deeplink
import com.wafflestudio.snutt.core.common.push.DeeplinkResolver
import com.wafflestudio.snutt.core.common.push.LocalizedPushMessage
import com.wafflestudio.snutt.core.domain.notification.model.NotificationType
import com.wafflestudio.snutt.core.domain.notification.model.toNotification
import com.wafflestudio.snutt.core.domain.notification.service.PushService
import com.wafflestudio.snutt.core.domain.pushpreference.model.PushPreferenceType
import com.wafflestudio.snutt.core.test.IntegrationContainers
import com.wafflestudio.snutt.parity.env.ParityContainers
import com.wafflestudio.snutt.parity.env.ParityEnvironment
import com.wafflestudio.snutt.parity.env.SnapshotDataSource
import com.wafflestudio.snutt.parity.scenario.legacyApiKey
import org.springframework.jdbc.core.JdbcTemplate
import tools.jackson.core.type.TypeReference
import tools.jackson.dataformat.yaml.YAMLMapper
import java.nio.file.Path
import java.nio.file.Paths
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** lab 설정. 시스템 프로퍼티 `cutover.*`로 바꾼다. */
data class LabConfig(
    val frontHost: String = System.getProperty("cutover.front-host", "0.0.0.0"),
    val frontPort: Int = System.getProperty("cutover.front-port", "18080").toInt(),
    val controlHost: String = System.getProperty("cutover.control-host", "127.0.0.1"),
    val controlPort: Int = System.getProperty("cutover.control-port", "18081").toInt(),
    val outDir: Path = Paths.get(System.getProperty("cutover.out", "cutover-state")).toAbsolutePath(),
    val corsOrigins: List<String> =
        System
            .getProperty(
                "cutover.cors-origins",
                "http://localhost:*,http://127.0.0.1:*",
            ).split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() },
    val downMode: DownMode = DownMode.valueOf(System.getProperty("cutover.down-mode", "UNAVAILABLE_503")),
    /**
     * iOS E2E 전용 페르소나 묶음(`iosrich` 등)을 더 만든다. `:parity:cutoverLab`은 기본으로 켜고(Android 와 iOS 를 한 lab 에서 돌리게),
     * replay 스위트는 끈다(요청 수가 늘지 않게).
     */
    val iosPersonas: Boolean = System.getProperty("cutover.ios-personas", "false").toBoolean(),
    /** 앱이 이 lab에 붙을 때 쓰는 주소(안내용). Android 에뮬레이터는 호스트를 10.0.2.2로 본다. */
    val publicBaseUrls: List<String> =
        System
            .getProperty("cutover.public-base-urls", "http://10.0.2.2:18080,http://localhost:18080")
            .split(',')
            .map { it.trim() },
    /**
     * 외부 덤프(운영 스냅샷)로 띄울 때: `-Dcutover.source.mongo-archive`, `-Dcutover.source.ev-dump`(형식은 docs/parity.md
     * "외부 데이터 형식"). 주면 시드와 lab 페르소나 대신 덤프를 넣는다.
     */
    val snapshot: SnapshotDataSource? =
        System.getProperty("cutover.source.mongo-archive")?.let { archive ->
            SnapshotDataSource(
                mongoArchive = Paths.get(archive),
                evDump = Paths.get(checkNotNull(System.getProperty("cutover.source.ev-dump")) { "cutover.source.ev-dump도 준다" }),
                roles = null,
                mongoDatabase = System.getProperty("cutover.source.mongo-database", ParityContainers.MONGO_DATABASE),
            )
        },
    /** 외부 덤프에서 실제 사용자를 골라 `dump-*` 페르소나로 둔다([DumpPersonas]). `-Dcutover.source.personas=false`로 끈다. */
    val dumpPersonas: Boolean = System.getProperty("cutover.source.personas", "true").toBoolean(),
    /** 덤프 페르소나 고정. YAML `<페르소나 이름>: <users._id>`. */
    val personaPins: Map<String, String> =
        System.getProperty("cutover.source.persona-pins")?.let { file ->
            YAMLMapper.builder().build().readValue(Paths.get(file).toFile(), object : TypeReference<Map<String, String>>() {})
        } ?: emptyMap(),
    /**
     * v2 MySQL(EV 원본 DB도 같은 서버) InnoDB 버퍼 풀. 기동 뒤 `SET GLOBAL`로 바꾼다. 외부 덤프면 기본 2G(이관이 디스크 I/O에 묶이지 않게),
     * 아니면 MySQL 기본값. `-Dcutover.mysql-buffer-pool=4G`처럼 준다.
     */
    val mysqlBufferPool: String? =
        System.getProperty("cutover.mysql-buffer-pool") ?: if (System.getProperty("cutover.source.mongo-archive") != null) "2G" else null,
)

/** 이관 한 번의 결과. */
data class MigrationReport(
    val startedAt: String,
    val stopV1Ms: Long,
    val migrationMs: Long,
    val v2StartMs: Long,
    val totalMs: Long,
    val failure: String?,
    val resolutions: Map<String, Any?>,
)

/**
 * cutover lab. v1(snutt + snutt-ev 컨테이너) → down → v2(같은 JVM의 Spring 앱)를 고정 포트 하나 뒤에서 바꿔 끼운다.
 * 실행: `./gradlew :parity:cutoverLab`. 같은 객체를 replay 테스트가 JVM 안에서 직접 쓴다. 문서: docs/cutover-e2e.md.
 */
class CutoverLab(
    val config: LabConfig = LabConfig(),
) {
    val runId: String = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(LocalDateTime.now(ZoneOffset.UTC))
    val traffic = TrafficLog(config.outDir.resolve("traffic-$runId.jsonl"))
    val proxy = FrontProxy(config.frontHost, config.frontPort, traffic, config.corsOrigins)
    private val captureSink = CaptureSink()

    @Volatile
    var phase: String = "starting"
        private set

    @Volatile
    var busy: String? = null
        private set

    lateinit var seed: LabSeed
        private set

    var migration: MigrationReport? = null
        private set

    val phaseLog = mutableListOf<Map<String, Any?>>()

    val frontUrl: String get() = "http://127.0.0.1:${config.frontPort}"

    /** 컨테이너를 띄우고 시드를 넣은 뒤 v1 단계로 연다. */
    @Synchronized
    fun start() {
        captureSink.start()
        ParityContainers.captureUrl = "http://host.docker.internal:${captureSink.port}/capture"
        System.setProperty("parity.report-dir", config.outDir.resolve("logs").toString())
        proxy.switch(Route.Down(config.downMode))
        config.mysqlBufferPool?.let(::setBufferPool)
        reset()
    }

    private var resets = 0

    private fun setBufferPool(size: String) {
        val units = mapOf('K' to (1L shl 10), 'M' to (1L shl 20), 'G' to (1L shl 30))
        val bytes = units[size.last().uppercaseChar()]?.let { size.dropLast(1).toLong() * it } ?: size.toLong()
        val mysql = IntegrationContainers.mysql
        java.sql.DriverManager.getConnection(mysql.jdbcUrl, "root", mysql.password).use { connection ->
            connection.createStatement().use { it.execute("SET GLOBAL innodb_buffer_pool_size = $bytes") }
        }
    }

    /** 처음 상태로: v2를 내리고 DB를 지운 뒤 v1을 새로 띄워 시드를 넣는다. 두 번째부터는 트래픽 기록도 새 파일로 바꾼다. */
    @Synchronized
    fun reset() {
        busy = "reset"
        try {
            if (resets++ > 0) {
                traffic.marker(phase, "reset")
                traffic.rotate(config.outDir.resolve("traffic-$runId-reset$resets.jsonl"))
                phaseLog.clear()
            }
            proxy.switch(Route.Down(config.downMode))
            phase = "starting"
            LabV2.stop()
            ParityContainers.stopV1Servers()
            ParityContainers.startStores()
            LabV2.recreateDatabase()
            Captures.clear()
            SocialStubs.clear()
            migration = null
            // 덤프 복원(--drop)은 v1이 만든 인덱스를 운영 인덱스로 바꾼다(예: taglists의 year_1_semester_1은 운영에서 유일이 아니다).
            // 그대로 두면 다음 reset에서 v1이 같은 이름의 유일 인덱스를 만들다 IndexKeySpecsConflict로 뜨지 못한다. 처음 기동과 같게 비운다.
            if (config.snapshot != null) ParityEnvironment.mongoClient.getDatabase(ParityContainers.MONGO_DATABASE).drop()
            ParityContainers.startV1Servers()
            seed = LabSeed(LabSeed.v1Client(ParityContainers.v1SnuttUrl), iosPersonas = config.iosPersonas)
            val snapshot = config.snapshot
            if (snapshot == null) {
                seed.seed()
            } else {
                val profile = config.outDir.resolve("dump-profile-$runId${if (resets > 1) "-reset$resets" else ""}.md")
                seed.seedFromDump(snapshot, profile.takeIf { config.dumpPersonas }, config.personaPins)
            }
            proxy.switch(Route.Backend("v1", ParityContainers.v1SnuttUrl))
            enter("v1")
        } finally {
            busy = null
        }
    }

    @Synchronized
    fun down(mode: DownMode = config.downMode) {
        proxy.switch(Route.Down(mode))
        enter("down", mode.name)
    }

    /** down에서 v1으로 돌아간다(v1이 아직 떠 있을 때만). */
    @Synchronized
    fun backToV1() {
        check(ParityContainers.v1Running) { "v1이 이미 내려갔다(이관 후에는 /reset)" }
        proxy.switch(Route.Backend("v1", ParityContainers.v1SnuttUrl))
        enter("v1")
    }

    /**
     * 운영 컷오버 순서: 앞단을 down으로 바꾸고(v1 정지), v1 컨테이너를 내린 뒤, 그 순간의 Mongo·EV 데이터를 실제 migration 단계로
     * v2 DB에 옮기고, v2를 띄워 앞단을 v2로 바꾼다. 이관이 실패하면 down에 머문다.
     */
    @Synchronized
    fun cutover(mode: DownMode = config.downMode): MigrationReport {
        check(phase == "v1" || phase == "down") { "v1 또는 down 단계에서만 컷오버한다(지금 $phase)" }
        busy = "cutover"
        val started = System.nanoTime()
        val startedAt = Instant.now().toString()
        try {
            proxy.switch(Route.Down(mode))
            enter("down", "cutover:${mode.name}")
            runCatching { seed.refreshNotificationDeeplinks() }
            val stopStarted = System.nanoTime()
            ParityContainers.stopV1Servers()
            val stopMs = msSince(stopStarted)

            val migrateStarted = System.nanoTime()
            var failure: String? = null
            var resolutions: Map<String, Any?> = emptyMap()
            try {
                val (jdbc, dataSource) = LabV2.migrationTarget()
                dataSource.use {
                    val context = ParityEnvironment.migrate(jdbc)
                    resolutions =
                        context.resolutions.toMap() + ("users" to context.userIds.size) + ("timetables" to context.timetableIds.size)
                }
            } catch (e: Throwable) {
                failure = e.toString()
            }
            val migrateMs = msSince(migrateStarted)
            if (failure != null) {
                return MigrationReport(startedAt, stopMs, migrateMs, 0, msSince(started), failure, resolutions).also { migration = it }
            }
            val v2Started = System.nanoTime()
            LabV2.start()
            val v2Ms = msSince(v2Started)
            proxy.switch(Route.Backend("v2", LabV2.url))
            enter("v2")
            return MigrationReport(startedAt, stopMs, migrateMs, v2Ms, msSince(started), null, resolutions).also { migration = it }
        } finally {
            busy = null
        }
    }

    // ---- 단계적 컷오버(운영 PR #109, waffle-world-oci #219): freeze → migrate(=verify) → switch → open ----
    // 운영은 Istio VirtualService를 GitOps로 바꾼다. lab은 같은 앞단 프록시에서 [Route.Backend.frozen]과 목적지만 바꾼다.

    /** `snutt-prod.sh freeze`: v1이 조회만 받고 그 밖의 요청은 앞단이 503 JSON으로 답한다. */
    @Synchronized
    fun freeze() {
        check(phase == "v1") { "v1 단계에서만 쓰기를 막는다(지금 $phase)" }
        proxy.switch(Route.Backend("freeze", ParityContainers.v1SnuttUrl, frozen = true))
        enter("freeze")
    }

    /**
     * `snutt-migration.sh run` + `snutt-prod.sh verify`: v1을 쓰기 차단 상태로 계속 띄워 둔 채 Mongo·EV를 v2 DB로 옮기고, v2를 띄운다.
     * 공개 앞단은 그대로 v1(조회만)이다. v2는 `/status`의 `backends.v2`로만 닿는다(운영의 port-forward). 이관이 실패하면 freeze에 머문다.
     */
    @Synchronized
    fun migrateWhileFrozen(): MigrationReport {
        check(phase == "freeze") { "freeze 단계에서만 이관한다(지금 $phase)" }
        busy = "migrate"
        val started = System.nanoTime()
        val startedAt = Instant.now().toString()
        try {
            runCatching { seed.refreshNotificationDeeplinks() }
            val migrateStarted = System.nanoTime()
            var failure: String? = null
            var resolutions: Map<String, Any?> = emptyMap()
            try {
                val (jdbc, dataSource) = LabV2.migrationTarget()
                dataSource.use {
                    val context = ParityEnvironment.migrate(jdbc)
                    resolutions =
                        context.resolutions.toMap() + ("users" to context.userIds.size) + ("timetables" to context.timetableIds.size)
                }
            } catch (e: Throwable) {
                failure = e.toString()
            }
            val migrateMs = msSince(migrateStarted)
            if (failure != null) {
                return MigrationReport(startedAt, 0, migrateMs, 0, msSince(started), failure, resolutions).also { migration = it }
            }
            val v2Started = System.nanoTime()
            LabV2.start()
            val v2Ms = msSince(v2Started)
            enter("verify", "v2 내부 기동, 공개는 v1 freeze")
            return MigrationReport(startedAt, 0, migrateMs, v2Ms, msSince(started), null, resolutions).also { migration = it }
        } finally {
            busy = null
        }
    }

    /** `snutt-prod.sh switch`: 공개 조회를 v2로 보낸다. 쓰기는 계속 503이다. */
    @Synchronized
    fun switchToV2() {
        check(phase == "verify" && LabV2.running) { "verify 단계(이관 뒤 v2 기동)에서만 전환한다(지금 $phase)" }
        proxy.switch(Route.Backend("switch", LabV2.url, frozen = true))
        enter("switch")
    }

    /** `snutt-prod.sh open`: v2에 쓰기를 연다. 이후는 기존 컷오버 뒤와 같은 `v2` 단계다. v1은 내린다(`retire`를 당겨 한다). */
    @Synchronized
    fun openWrites() {
        check(phase == "switch") { "switch 단계에서만 쓰기를 연다(지금 $phase)" }
        proxy.switch(Route.Backend("v2", LabV2.url))
        enter("v2", "open")
        ParityContainers.stopV1Servers()
    }

    /** 서버 이벤트를 만들 백엔드의 세대. 단계적 컷오버 중에는 공개 조회를 받는 쪽이다. */
    private fun serverPhase(): String =
        when (phase) {
            "freeze", "verify" -> "v1"
            "switch" -> "v2"
            else -> phase
        }

    fun stop() {
        proxy.close()
        captureSink.stop()
        LabV2.stop()
        ParityContainers.stopV1Servers()
    }

    private fun enter(
        next: String,
        detail: String? = null,
    ) {
        phase = next
        phaseLog += mapOf("at" to Instant.now().toString(), "phase" to next, "detail" to detail)
        traffic.marker(next, "phase -> $next${detail?.let { " ($it)" } ?: ""}")
    }

    private fun msSince(nanos: Long) = Duration.ofNanos(System.nanoTime() - nanos).toMillis()

    fun persona(name: String): Persona = seed.personas[name] ?: error("모르는 페르소나 $name")

    /** 지금 단계의 백엔드에 직접 붙는 클라이언트(트리거용, 트래픽 기록에 남지 않는다). */
    private fun backend(): LabHttp =
        when (serverPhase()) {
            "v1" -> LabSeed.v1Client(ParityContainers.v1SnuttUrl)
            "v2" -> LabSeed.v1Client(LabV2.url)
            else -> error("$phase 단계에서는 서버 이벤트를 만들 수 없다")
        }

    // ---- 트리거: UI 테스트가 만들 수 없는 서버 이벤트 ----

    /**
     * 알림(+푸시). v1: deeplink가 없으면 관리자 API `POST /v1/admin/insert_noti`(v1 코드가 알림과 푸시를 만든다), deeplink가 있으면
     * 서버가 만든 것과 같은 모양의 알림 문서를 넣는다(v1 관리자 API는 deeplink를 받지 않고, 푸시는 나가지 않는다).
     * v2: 관리자 API와 같은 `PushService.sendPushAndNotification`(push=false면 알림만).
     */
    fun triggerNotification(
        personaName: String,
        title: String,
        message: String,
        deeplink: String?,
        push: Boolean,
        type: Int,
    ): Map<String, Any?> {
        val persona = persona(personaName)
        return when (serverPhase()) {
            "v1" ->
                if (deeplink != null) {
                    mapOf("notificationId" to seed.insertNotification(persona.userId, title, message, type, deeplink), "push" to false)
                } else {
                    val response =
                        backend()
                            .post(
                                "/v1/admin/insert_noti",
                                mapOf("userId" to persona.userId, "title" to title, "body" to message, "insertFcm" to push, "type" to type),
                                persona("admin").token,
                            ).require2xx("insert_noti")
                    mapOf("response" to response.json, "push" to push)
                }
            "v2" -> {
                val userId = v2UserId(persona)
                val localized =
                    LocalizedPushMessage(
                        title = LocalizedMessage.same(title),
                        body = LocalizedMessage.same(message),
                        urlScheme = deeplink,
                    )
                val notificationType = NotificationType.entries.first { it.value == type }
                if (push) {
                    LabV2
                        .bean(
                            PushService::class.java,
                        ).sendPushAndNotification(listOf(userId), localized, notificationType, PushPreferenceType.NORMAL)
                } else {
                    LabV2
                        .bean(com.wafflestudio.snutt.core.domain.notification.service.NotificationService::class.java)
                        .sendNotification(localized.toNotification(userId, notificationType))
                }
                mapOf("userId" to userId, "push" to push)
            }
            else -> error("$phase 단계에서는 알림을 만들 수 없다")
        }
    }

    /**
     * 빈자리 알림. v1은 배치가 보내므로 lab에서는 서버가 남기는 알림 문서(type 4, `snutt://vacancy`)만 넣는다(푸시 없음).
     * v2는 배치 `VacancyNotificationJob`과 같은 메시지 모양(url_scheme vacancy, 안드로이드 긴급)으로 `PushService`를 부른다.
     */
    fun triggerVacancy(personaName: String): Map<String, Any?> {
        val persona = persona(personaName)
        return when (serverPhase()) {
            "v1" ->
                mapOf(
                    "notificationId" to
                        seed.insertNotification(persona.userId, "빈자리 알림", "인공지능 개론(001) 강의에 빈자리가 생겼습니다.", 4, "snutt://vacancy"),
                    "push" to false,
                )
            "v2" -> {
                val resolver = LabV2.bean(DeeplinkResolver::class.java)
                val message =
                    LocalizedPushMessage(
                        title = LocalizedMessage.same("빈자리 알림"),
                        body = LocalizedMessage.same("인공지능 개론(001) 강의에 빈자리가 생겼습니다."),
                        urlScheme = resolver.build(Deeplink.Vacancy),
                        isUrgentOnAndroid = true,
                    )
                LabV2
                    .bean(PushService::class.java)
                    .sendPushAndNotification(
                        listOf(v2UserId(persona)),
                        message,
                        NotificationType.LECTURE_VACANCY,
                        PushPreferenceType.VACANCY_NOTIFICATION,
                    )
                mapOf("push" to true)
            }
            else -> error("$phase 단계에서는 알림을 만들 수 없다")
        }
    }

    /** 친구 요청. 지금 단계의 서버 API(`POST /v1/friends`)로 보낸다. 받는 사람에게 푸시가 간다. */
    fun triggerFriendRequest(
        from: String,
        to: String,
    ): Map<String, Any?> {
        val target = persona(to)
        val response = backend().post("/v1/friends", mapOf("nickname" to target.nickname), persona(from).token)
        return mapOf("status" to response.status, "body" to response.json)
    }

    /** 강의 일기장 알림 배치를 지금 돌린다(v1 관리자 API, v2 `DiaryScheduler`). */
    fun triggerDiary(): Map<String, Any?> =
        when (serverPhase()) {
            "v1" -> {
                val response = backend().post("/v1/admin/diary/notifier/trigger", null, persona("admin").token)
                mapOf("status" to response.status)
            }
            "v2" -> {
                LabV2.bean(com.wafflestudio.snutt.api.scheduler.DiaryScheduler::class.java).sendDiaryNotificationsNow()
                mapOf("status" to 200)
            }
            else -> error("$phase 단계에서는 만들 수 없다")
        }

    /**
     * v2가 실제로 만드는 모양의 딥링크로 알림+푸시를 보낸다(v2 단계만). 딥링크는 v2 빈 `DeeplinkResolver`로 만들고 id는 v2 DB의 숫자 PK다.
     * - `timetable-lecture`: 수강편람 동기화(batch SugangSnuSyncService)의 강의 변경 알림과 같은 `Deeplink.TimetableLecture(시간표, 강의)`.
     *   그 페르소나의 가장 최근 학기 대표 시간표(없으면 가장 최근 시간표)에서 수강편람 강의 하나.
     * - `bookmarks`: 같은 동기화의 관심강좌 알림 `Deeplink.Bookmarks(year, semester, lecture)`. 그 페르소나의 첫 관심강좌.
     * - `diary`: 일기장 배치(DiaryScheduler)와 같은 `Deeplink.Diary(lecture, courseTitle)`. 위 시간표의 강의.
     * batch 모듈은 lab의 v2에 없으므로 메시지 모양(딥링크)만 같게 만들고 `PushService`로 보낸다.
     * `/trigger/diary`가 특정 사용자에게 푸시를 보내지 않는 이유: 배치는 오늘 요일에 수업이 있는 대표 시간표만 고르고
     * 그중 `snutt.diary.push-sample-rate` 비율만 표본으로 뽑는다(DiaryScheduler.diaryPushes). rich의 대표 시간표는 월~목 수업뿐이다.
     */
    fun triggerV2Deeplink(
        personaName: String,
        kind: String,
        push: Boolean,
    ): Map<String, Any?> {
        check(serverPhase() == "v2") { "v2 단계에서만 만든다(지금 $phase)" }
        val persona = persona(personaName)
        val userId = v2UserId(persona)
        val jdbc = v2Jdbc()
        try {
            val timetableLecture =
                jdbc
                    .queryForList(
                        "SELECT t.id AS timetable_id, l.id AS lecture_id, l.course_title FROM timetable t " +
                            "JOIN timetable_lecture tl ON tl.timetable_id = t.id JOIN lecture l ON l.id = tl.lecture_id " +
                            "WHERE t.user_id = ? ORDER BY t.year DESC, t.semester DESC, t.is_primary DESC, t.id, tl.id LIMIT 1",
                        userId,
                    ).firstOrNull()
            val deeplink =
                when (kind) {
                    "timetable-lecture" -> {
                        val row = timetableLecture ?: error("${persona.name}의 시간표에 수강편람 강의가 없다")
                        Deeplink.TimetableLecture((row["timetable_id"] as Number).toLong(), (row["lecture_id"] as Number).toLong())
                    }
                    "bookmarks" -> {
                        val row =
                            jdbc
                                .queryForList(
                                    "SELECT l.id, l.year, l.semester FROM bookmark_lecture b JOIN lecture l ON l.id = b.lecture_id " +
                                        "WHERE b.user_id = ? ORDER BY b.id LIMIT 1",
                                    userId,
                                ).firstOrNull() ?: error("${persona.name}에게 관심강좌가 없다")
                        Deeplink.Bookmarks(
                            (row["year"] as Number).toInt(),
                            Semester.entries.first { it.value == (row["semester"] as Number).toInt() },
                            (row["id"] as Number).toLong(),
                        )
                    }
                    "diary" -> {
                        val row = timetableLecture ?: error("${persona.name}의 시간표에 수강편람 강의가 없다")
                        Deeplink.Diary((row["lecture_id"] as Number).toLong(), row["course_title"] as String)
                    }
                    else -> throw IllegalArgumentException("kind는 timetable-lecture | bookmarks | diary")
                }
            val urlScheme = LabV2.bean(DeeplinkResolver::class.java).build(deeplink)
            val (type, preference) =
                when (kind) {
                    "diary" -> NotificationType.DIARY to PushPreferenceType.DIARY
                    else -> NotificationType.LECTURE_UPDATE to PushPreferenceType.LECTURE_UPDATE
                }
            val message =
                LocalizedPushMessage(
                    title = LocalizedMessage.same("lab $kind"),
                    body = LocalizedMessage.same("v2가 만든 $kind 딥링크"),
                    urlScheme = urlScheme,
                )
            if (push) {
                LabV2.bean(PushService::class.java).sendPushAndNotification(listOf(userId), message, type, preference)
            } else {
                LabV2
                    .bean(com.wafflestudio.snutt.core.domain.notification.service.NotificationService::class.java)
                    .sendNotification(message.toNotification(userId, type))
            }
            return mapOf("userId" to userId, "urlScheme" to urlScheme, "push" to push)
        } finally {
            (jdbc.dataSource as com.zaxxer.hikari.HikariDataSource).close()
        }
    }

    private fun v2Jdbc(): JdbcTemplate =
        JdbcTemplate(
            com.zaxxer.hikari.HikariDataSource().apply {
                jdbcUrl = IntegrationContainers.mysql.jdbcUrl
                username = IntegrationContainers.mysql.username
                password = IntegrationContainers.mysql.password
                maximumPoolSize = 1
            },
        )

    fun v2UserId(persona: Persona): Long =
        JdbcTemplate(
            com.zaxxer.hikari.HikariDataSource().apply {
                jdbcUrl = IntegrationContainers.mysql.jdbcUrl
                username = IntegrationContainers.mysql.username
                password = IntegrationContainers.mysql.password
                maximumPoolSize = 1
            },
        ).let { jdbc ->
            try {
                jdbc.queryForObject("SELECT id FROM `user` WHERE idv1 = ?", Long::class.java, persona.userId)!!
            } finally {
                (jdbc.dataSource as com.zaxxer.hikari.HikariDataSource).close()
            }
        }

    fun status(): Map<String, Any?> =
        linkedMapOf(
            "phase" to phase,
            "busy" to busy,
            "runId" to runId,
            "frontPort" to config.frontPort,
            "baseUrls" to config.publicBaseUrls,
            "downMode" to config.downMode.name,
            "corsOrigins" to config.corsOrigins,
            "apiKeys" to apiKeys(),
            "headers" to
                mapOf(
                    "apiKey" to "x-access-apikey",
                    "token" to "x-access-token",
                    "clientLabelOverride" to "x-cutover-client",
                ),
            "backends" to
                mapOf(
                    "v1" to if (ParityContainers.v1Running) ParityContainers.v1SnuttUrl else null,
                    "v2" to if (LabV2.running) LabV2.url else null,
                ),
            "personas" to if (this::seed.isInitialized) seed.personas.values.map { it.toStatus() } else emptyList<Any>(),
            "links" to
                if (this::seed.isInitialized) {
                    mapOf(
                        "friendLinkTokens" to seed.links.friendLinkTokens,
                        "notificationDeeplinks" to seed.links.notificationDeeplinks,
                        "pushUrlSchemes" to
                            Captures.pushes.mapNotNull { push ->
                                push.urlScheme?.let {
                                    mapOf(
                                        "server" to push.server,
                                        "seq" to push.seq,
                                        "urlScheme" to it,
                                    )
                                }
                            },
                    )
                } else {
                    emptyMap()
                },
            "seedWarnings" to if (this::seed.isInitialized) seed.warnings else emptyList<String>(),
            "dumpProfile" to if (this::seed.isInitialized) seed.dumpProfile?.toString() else null,
            "migration" to migration,
            "phaseLog" to phaseLog,
            "trafficLog" to traffic.file.toString(),
        )

    companion object {
        /** 앱 플랫폼별 레거시 apikey. lab의 v1·v2가 같은 테스트 비밀키로 검증한다(운영 apikey는 통하지 않는다). */
        fun apiKeys(): Map<String, String> = listOf("ios", "android", "web").associateWith { legacyApiKey(it) }
    }
}

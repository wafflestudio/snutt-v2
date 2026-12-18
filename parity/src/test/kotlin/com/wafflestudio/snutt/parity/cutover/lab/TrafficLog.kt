package com.wafflestudio.snutt.parity.cutover.lab

import tools.jackson.databind.JsonNode
import java.io.BufferedWriter
import java.io.ByteArrayInputStream
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import java.util.zip.GZIPInputStream

/** 프록시를 지난 요청 하나. JSONL 한 줄이 된다. */
data class TrafficEntry(
    /** 요청을 받은 시각. 줄은 응답을 끝낸 순서로 쓰이므로 줄 순서와 다를 수 있다. */
    val ts: String,
    val phase: String,
    val client: String,
    val method: String,
    val path: String,
    val template: String,
    val query: String?,
    val requestHeaders: Map<String, String>,
    val requestBody: String?,
    val requestBodyEncoding: String?,
    val status: Int,
    val responseHeaders: Map<String, String>,
    val responseBody: String?,
    /** `text`(UTF-8, gzip이면 푼 것) | `base64`(바이너리) | null(바디 없음). */
    val responseBodyEncoding: String?,
    val responseBytes: Int,
    /** JSON 바디의 `errcode`. 없으면 null. */
    val errcode: Int?,
    val durationMs: Long,
    /** 백엔드에 닿지 못한 이유(down 단계의 응답 방식, 연결 실패). 정상 전달이면 null. */
    val note: String?,
    /** 이 lab 프로세스 안에서 기록 순서대로 1씩 늘어나는 번호. [TrafficLog.append]가 채운다. */
    val seq: Long = 0,
)

/**
 * 프록시 요청·응답 기록(JSONL). UI 테스트의 통과 기준이라 요청마다 한 줄을 바로 쓰고 flush한다(동시 요청은 줄 단위로 직렬화).
 * 바디는 gzip이면 풀고, UTF-8이 아니면 base64로 남긴다. 토큰은 원문 대신 안정된 해시(`sha256:` 앞 12자)로 남긴다.
 */
class TrafficLog(
    file: Path,
) {
    /** 지금 쓰는 파일. `POST /reset`이 [rotate]로 새 파일로 바꾼다. */
    @Volatile
    var file: Path = file
        private set

    private var writer: BufferedWriter = open(file)
    private var seq = 0L

    private fun open(path: Path): BufferedWriter {
        Files.createDirectories(path.parent)
        return Files.newBufferedWriter(path, StandardOpenOption.CREATE, StandardOpenOption.APPEND)
    }

    @Synchronized
    fun append(entry: TrafficEntry) {
        writer.write(labJson.writeValueAsString(entry.copy(seq = ++seq)))
        writer.newLine()
        writer.flush()
    }

    /** 다음 기록부터 [next]에 쓴다. 번호(seq)는 이어진다. */
    @Synchronized
    fun rotate(next: Path) {
        writer.close()
        file = next
        writer = open(next)
    }

    @Synchronized
    fun marker(
        phase: String,
        label: String,
    ) = append(
        TrafficEntry(
            Instant.now().toString(),
            phase,
            "lab",
            "MARK",
            "/",
            "/",
            null,
            emptyMap(),
            label,
            "text",
            0,
            emptyMap(),
            null,
            null,
            0,
            null,
            0,
            "marker",
        ),
    )

    fun entries(): List<JsonNode> =
        synchronized(this) {
            writer.flush()
            file
        }.let { current ->
            Files.newBufferedReader(current).useLines { lines ->
                lines.filter { it.isNotBlank() }.map { labJson.readTree(it) }.toList()
            }
        }

    companion object {
        private val SECRET_HEADERS = setOf("x-access-token", "authorization", "cookie")

        fun redactHeaders(headers: Map<String, List<String>>): Map<String, String> =
            headers.entries
                .filter { it.key.isNotBlank() }
                .associate { (name, values) ->
                    val lower = name.lowercase()
                    val value = values.joinToString(",")
                    lower to if (lower in SECRET_HEADERS) tokenHash(value) else value
                }

        /** 같은 토큰은 같은 값이 된다. 빈 토큰은 `<empty>`. */
        fun tokenHash(token: String): String {
            if (token.isEmpty()) return "<empty>"
            val digest = MessageDigest.getInstance("SHA-256").digest(token.toByteArray())
            return "sha256:" + digest.joinToString("") { "%02x".format(it) }.take(12)
        }

        /** 바디를 사람이 읽을 형태로. gzip이면 풀고, UTF-8로 읽히면 text, 아니면 base64. */
        fun body(
            bytes: ByteArray,
            contentEncoding: String?,
        ): Pair<String?, String?> {
            if (bytes.isEmpty()) return null to null
            val plain =
                if (contentEncoding?.contains("gzip", ignoreCase = true) == true) {
                    runCatching { GZIPInputStream(ByteArrayInputStream(bytes)).readAllBytes() }.getOrElse { bytes }
                } else {
                    bytes
                }
            val decoder =
                StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
            return try {
                decoder.decode(java.nio.ByteBuffer.wrap(plain)).toString() to "text"
            } catch (_: CharacterCodingException) {
                Base64.getEncoder().encodeToString(plain) to "base64"
            }
        }

        fun errcode(body: String?): Int? {
            if (body == null || !body.trimStart().startsWith("{")) return null
            val node = runCatching { labJson.readTree(body) }.getOrNull() ?: return null
            val value = node.get("errcode") ?: return null
            return if (value.isNumber) value.asInt() else value.asString().toIntOrNull()
        }

        private val OBJECT_ID = Regex("^[0-9a-fA-F]{24}$")
        private val NUMBER = Regex("^-?[0-9]+$")

        // 숫자가 하나는 있어야 한다: `vacancy-notifications` 같은 긴 경로 이름을 토큰으로 접지 않는다.
        private val OPAQUE = Regex("^(?=.*[0-9])[A-Za-z0-9_\\-.=%:]{20,}$")

        /** 바로 뒤 세그먼트가 길이와 상관없이 비밀값인 경로: FCM 등록 토큰(`/user/device/{id}`), v1 친구 초대 토큰(11자). */
        private val SECRET_AFTER = setOf("device", "accept-link")

        /**
         * 경로 템플릿: ObjectId → `{oid}`, 숫자 → `{n}`, 긴 불투명 값(토큰, JWT, FCM 등록 토큰) → `{token}`,
         * [SECRET_AFTER] 다음 세그먼트 → `{token}`. 요약·리포트에는 템플릿만 쓰므로 원래 토큰이 남지 않는다.
         */
        fun template(path: String): String {
            val segments = path.split('/')
            return segments
                .mapIndexed { index, segment ->
                    when {
                        segment.isEmpty() -> segment
                        index > 0 && segments[index - 1] in SECRET_AFTER -> "{token}"
                        OBJECT_ID.matches(segment) -> "{oid}"
                        NUMBER.matches(segment) -> "{n}"
                        OPAQUE.matches(segment) -> "{token}"
                        else -> segment
                    }
                }.joinToString("/")
        }

        /**
         * 요청을 보낸 클라이언트 이름. `x-cutover-client` 헤더가 있으면 그 값, 없으면 `x-os-type`/`x-app-version`,
         * 그것도 없으면 Origin(웹)이나 User-Agent로 정한다.
         */
        fun clientLabel(headers: Map<String, List<String>>): String {
            fun header(name: String) =
                headers.entries
                    .firstOrNull { it.key.equals(name, true) }
                    ?.value
                    ?.firstOrNull()
                    ?.takeIf { it.isNotBlank() }
            header("x-cutover-client")?.let { return it }
            val os = header("x-os-type")
            val version = header("x-app-version")
            if (os != null) return "${os.lowercase()}/${version ?: "?"}"
            header("origin")?.let { return "web:$it" }
            val agent = header("user-agent") ?: return "unknown"
            return when {
                agent.contains("okhttp", true) -> "android?/${agent.take(40)}"
                agent.contains("CFNetwork", true) || agent.contains("Darwin", true) -> "ios?/${agent.take(40)}"
                agent.contains("Mozilla", true) -> "browser"
                else -> "ua:${agent.take(40)}"
            }
        }
    }
}

/** 트래픽 기록을 단계·클라이언트별로 묶은 판정 입력. */
object TrafficSummary {
    private val AUTH_ERRCODES = setOf(0x2000, 0x2001, 0x2002)

    /**
     * 기록을 한 실행으로 좁힌다. [sinceMark]: 그 이름의 마지막 표시 줄(`POST /traffic/mark`)을 넣은 뒤에 받은 요청,
     * [afterSeq]: 그 번호 뒤에 쓰인 줄, [afterTs]: 그 시각(ISO-8601) 뒤에 받은 요청.
     */
    fun window(
        entries: List<JsonNode>,
        sinceMark: String? = null,
        afterSeq: Long? = null,
        afterTs: String? = null,
    ): List<JsonNode> {
        var out = entries
        if (sinceMark != null) {
            // 줄은 응답을 끝낸 순서로 쓰이므로, 표시보다 먼저 받았지만 늦게 끝난 요청이 뒤에 올 수 있다. 받은 시각(ts)으로 자른다.
            val mark = out.lastOrNull { it.path("method").asString() == "MARK" && it.path("requestBody").asString() == sinceMark }
            require(mark != null) { "표시 줄 '$sinceMark'이 없다" }
            val from = java.time.Instant.parse(mark.path("ts").asString())
            out =
                out.filter {
                    it !== mark &&
                        !java.time.Instant
                            .parse(it.path("ts").asString())
                            .isBefore(from) &&
                        it.path("seq").asLong() != mark.path("seq").asLong()
                }
        }
        if (afterSeq != null) out = out.filter { it.path("seq").asLong() > afterSeq }
        if (afterTs != null) {
            val from = java.time.Instant.parse(afterTs)
            out =
                out.filter {
                    java.time.Instant
                        .parse(it.path("ts").asString())
                        .isAfter(from)
                }
        }
        return out
    }

    fun summarize(
        entries: List<JsonNode>,
        phase: String? = null,
        client: String? = null,
    ): Map<String, Any?> {
        val requests =
            entries.filter { it.path("method").asString() != "MARK" }.filter { entry ->
                (phase == null || entry.path("phase").asString() == phase) &&
                    (client == null || entry.path("client").asString() == client)
            }
        val groups = requests.groupBy { it.path("phase").asString() to it.path("client").asString() }
        return mapOf(
            "total" to requests.size,
            "firstSeq" to requests.firstOrNull()?.path("seq")?.asLong(),
            "lastSeq" to requests.lastOrNull()?.path("seq")?.asLong(),
            "groups" to
                groups.map { (key, list) ->
                    val (groupPhase, groupClient) = key

                    fun line(it: JsonNode) =
                        "${it.path("method").asString()} ${it.path("template").asString()} -> ${it.path("status").asInt()}" +
                            (it.path("errcode").takeIf { e -> e.isNumber }?.let { e -> " errcode=${e.asInt()}" } ?: "") +
                            (it.path("note").takeIf { n -> n.isString }?.let { n -> " (${n.asString()})" } ?: "")

                    fun counted(items: List<JsonNode>) =
                        items.groupingBy(::line).eachCount().entries.sortedByDescending { it.value }.map {
                            mapOf(
                                "what" to it.key,
                                "count" to it.value,
                            )
                        }
                    val status = { it: JsonNode -> it.path("status").asInt() }
                    val frozen = { it: JsonNode -> it.path("note").let { n -> n.isString && n.asString() == Freeze.NOTE } }
                    val errcode = { it: JsonNode -> it.path("errcode").takeIf { e -> e.isNumber }?.asInt() }
                    mapOf(
                        "phase" to groupPhase,
                        "client" to groupClient,
                        "requests" to list.size,
                        // 단계적 컷오버의 쓰기 차단(앞단이 답한 503)은 기대한 응답이라 serverErrors 와 따로 센다.
                        "serverErrors" to counted(list.filter { status(it) >= 500 && !frozen(it) }),
                        "frozenWrites" to counted(list.filter(frozen)),
                        "notServed" to counted(list.filter { status(it) == 404 || status(it) == 405 }),
                        "authErrors" to counted(list.filter { errcode(it) in AUTH_ERRCODES }),
                        "otherClientErrors" to
                            counted(
                                list.filter {
                                    status(it) in 400..499 && status(it) != 404 && status(it) != 405 && errcode(it) !in AUTH_ERRCODES
                                },
                            ),
                        "endpoints" to list.map { "${it.path("method").asString()} ${it.path("template").asString()}" }.toSortedSet(),
                    )
                },
        )
    }
}

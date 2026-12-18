package com.wafflestudio.snutt.parity.cutover.lab

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Executors

/** down 단계에서 클라이언트가 받는 것. */
enum class DownMode(
    val description: String,
) {
    /** Istio ingress gateway가 엔드포인트 없는 서비스로 보낼 때(Envoy `no healthy upstream`). 기본값. */
    UNAVAILABLE_503("HTTP 503 text/plain `no healthy upstream`"),

    /** 포트가 닫혀 있다(TCP RST on SYN). 서버 프로세스를 직접 노출하던 경우. */
    REFUSED("connection refused"),

    /** 연결은 받지만 요청을 읽기 전에 RST로 끊는다. */
    RESET("connection reset"),
}

/** 지금 프록시가 보내는 곳. */
sealed interface Route {
    val phase: String

    /** [frozen]이면 운영 `freeze.yaml`(waffle-world-oci #219)처럼 조회만 넘기고 나머지는 앞단이 503 JSON으로 답한다. */
    data class Backend(
        override val phase: String,
        val baseUrl: String,
        val frozen: Boolean = false,
    ) : Route

    data class Down(
        val mode: DownMode,
    ) : Route {
        override val phase = "down"
    }
}

/**
 * 고정 포트의 앞단 프록시. 앱은 이 주소 하나만 본다. 모든 요청을 지금 [Route]의 백엔드로 넘기고 [TrafficLog]에 남긴다.
 * CORS는 운영 Istio처럼 프록시가 답한다(모든 단계에서 같다). 백엔드가 준 CORS 헤더는 버리고 프록시의 것으로 바꾼다.
 */
class FrontProxy(
    private val host: String,
    val port: Int,
    private val log: TrafficLog,
    private val corsOrigins: List<String>,
) {
    @Volatile
    var route: Route = Route.Down(DownMode.UNAVAILABLE_503)
        private set

    private var server: HttpServer? = null
    private var resetSocket: ServerSocket? = null

    private val client: HttpClient =
        HttpClient
            .newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(3))
            .executor(Executors.newVirtualThreadPerTaskExecutor())
            .build()

    @Synchronized
    fun switch(next: Route) {
        val listening = !(next is Route.Down && next.mode != DownMode.UNAVAILABLE_503)
        route = next
        if (listening) {
            closeReset()
            if (server == null) server = startHttp()
        } else {
            server?.stop(0)
            server = null
            closeReset()
            if (next is Route.Down && next.mode == DownMode.RESET) startReset()
        }
    }

    @Synchronized
    fun close() {
        server?.stop(0)
        server = null
        closeReset()
    }

    private fun startHttp(): HttpServer {
        val created = bindWithRetry { HttpServer.create(InetSocketAddress(host, port), 512) }
        created.executor = Executors.newVirtualThreadPerTaskExecutor()
        created.createContext("/") { exchange -> handle(exchange) }
        created.start()
        return created
    }

    private fun startReset() {
        val socket = bindWithRetry { ServerSocket().apply { reuseAddress = true }.also { it.bind(InetSocketAddress(host, port), 512) } }
        resetSocket = socket
        Thread.ofVirtual().start {
            while (!socket.isClosed) {
                val accepted: Socket = runCatching { socket.accept() }.getOrNull() ?: break
                runCatching {
                    accepted.setSoLinger(true, 0)
                    accepted.close()
                }
                log.append(
                    TrafficEntry(
                        Instant.now().toString(),
                        "down",
                        "unknown",
                        "?",
                        "?",
                        "?",
                        null,
                        emptyMap(),
                        null,
                        null,
                        0,
                        emptyMap(),
                        null,
                        null,
                        0,
                        null,
                        0,
                        "connection reset (요청을 읽지 않음)",
                    ),
                )
            }
        }
    }

    private fun closeReset() {
        resetSocket?.close()
        resetSocket = null
    }

    private fun <T> bindWithRetry(bind: () -> T): T {
        var last: Exception? = null
        repeat(50) {
            try {
                return bind()
            } catch (e: java.net.BindException) {
                last = e
                Thread.sleep(100)
            }
        }
        throw IllegalStateException("$host:$port 에 바인드하지 못했다", last)
    }

    private fun handle(exchange: HttpExchange) {
        val started = System.nanoTime()
        val startedAt = Instant.now()
        val current = route
        val requestHeaders = exchange.requestHeaders.toMap()
        val origin = exchange.requestHeaders.getFirst("Origin")
        val requestBody = exchange.requestBody.readAllBytes()
        val method = exchange.requestMethod
        val uri = exchange.requestURI
        var status = 0
        var responseHeaders: Map<String, List<String>> = emptyMap()
        var responseBody = ByteArray(0)
        var note: String? = null
        try {
            if (method == "OPTIONS" && origin != null && exchange.requestHeaders.containsKey("Access-Control-Request-Method")) {
                status = 204
                note = "CORS preflight (프록시가 답함)"
                cors(exchange, origin, preflight = true)
                exchange.sendResponseHeaders(204, -1)
            } else {
                when (current) {
                    is Route.Down -> {
                        status = 503
                        note = "down: ${current.mode.description}"
                        responseBody = "no healthy upstream".toByteArray()
                        responseHeaders = mapOf("content-type" to listOf("text/plain"))
                    }
                    is Route.Backend if current.frozen && !Freeze.allows(method, uri.rawPath) -> {
                        status = 503
                        note = Freeze.NOTE
                        responseBody = Freeze.BODY.toByteArray()
                        responseHeaders = Freeze.HEADERS
                    }
                    is Route.Backend -> {
                        val forwarded = forward(current.baseUrl, method, uri, requestHeaders, requestBody)
                        if (forwarded == null) {
                            status = 502
                            note = "백엔드 연결 실패"
                            responseBody = "lab proxy: backend unavailable".toByteArray()
                            responseHeaders = mapOf("content-type" to listOf("text/plain"))
                        } else {
                            status = forwarded.statusCode()
                            responseHeaders = forwarded.headers().map()
                            responseBody = forwarded.body()
                        }
                    }
                }
                responseHeaders.forEach { (name, values) ->
                    if (name.lowercase() !in DROP_RESPONSE_HEADERS && !name.lowercase().startsWith("access-control-")) {
                        values.forEach { exchange.responseHeaders.add(name, it) }
                    }
                }
                if (origin != null) cors(exchange, origin, preflight = false)
                val noBody = status == 204 || status == 304 || method == "HEAD" || responseBody.isEmpty()
                exchange.sendResponseHeaders(status, if (noBody) -1 else responseBody.size.toLong())
                if (!noBody) exchange.responseBody.use { it.write(responseBody) }
            }
        } catch (e: Exception) {
            note = (note?.let { "$it; " } ?: "") + "프록시 오류: $e"
        } finally {
            exchange.close()
            record(current.phase, method, uri, requestHeaders, requestBody, status, responseHeaders, responseBody, started, startedAt, note)
        }
    }

    private fun forward(
        baseUrl: String,
        method: String,
        uri: URI,
        headers: Map<String, List<String>>,
        body: ByteArray,
    ): HttpResponse<ByteArray>? {
        val builder =
            HttpRequest
                .newBuilder(URI.create(baseUrl + uri.rawPath + (uri.rawQuery?.let { "?$it" } ?: "")))
                .timeout(Duration.ofSeconds(60))
                .method(method, if (body.isEmpty()) HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofByteArray(body))
        headers.forEach { (name, values) ->
            if (name.lowercase() !in DROP_REQUEST_HEADERS) values.forEach { builder.header(name, it) }
        }
        return try {
            client.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray())
        } catch (_: java.io.IOException) {
            null
        }
    }

    private fun cors(
        exchange: HttpExchange,
        origin: String,
        preflight: Boolean,
    ) {
        if (corsOrigins.none { originMatches(it, origin) }) return
        val headers = exchange.responseHeaders
        headers.set("Access-Control-Allow-Origin", origin)
        headers.set("Access-Control-Allow-Credentials", "true")
        headers.add("Vary", "Origin")
        if (preflight) {
            headers.set("Access-Control-Allow-Methods", "GET, POST, PUT, PATCH, DELETE, OPTIONS")
            headers.set(
                "Access-Control-Allow-Headers",
                exchange.requestHeaders.getFirst("Access-Control-Request-Headers") ?: "*",
            )
            headers.set("Access-Control-Max-Age", "600")
        } else {
            headers.set("Access-Control-Expose-Headers", "*")
        }
    }

    private fun record(
        phase: String,
        method: String,
        uri: URI,
        requestHeaders: Map<String, List<String>>,
        requestBody: ByteArray,
        status: Int,
        responseHeaders: Map<String, List<String>>,
        responseBody: ByteArray,
        started: Long,
        startedAt: Instant,
        note: String?,
    ) {
        val lowerResponse = responseHeaders.mapKeys { it.key.lowercase() }
        val (requestText, requestEncoding) =
            TrafficLog.body(
                requestBody,
                requestHeaders.entries
                    .firstOrNull {
                        it.key.equals("content-encoding", true)
                    }?.value
                    ?.firstOrNull(),
            )
        val (responseText, responseEncoding) = TrafficLog.body(responseBody, lowerResponse["content-encoding"]?.firstOrNull())
        log.append(
            TrafficEntry(
                ts = startedAt.toString(),
                phase = phase,
                client = TrafficLog.clientLabel(requestHeaders),
                method = method,
                path = uri.rawPath,
                template = TrafficLog.template(uri.rawPath),
                query = uri.rawQuery,
                requestHeaders = TrafficLog.redactHeaders(requestHeaders),
                requestBody = requestText,
                requestBodyEncoding = requestEncoding,
                status = status,
                responseHeaders = lowerResponse.filterKeys { it in LOGGED_RESPONSE_HEADERS }.mapValues { it.value.joinToString(",") },
                responseBody = responseText,
                responseBodyEncoding = responseEncoding,
                responseBytes = responseBody.size,
                errcode = if (responseEncoding == "text") TrafficLog.errcode(responseText) else null,
                durationMs = (System.nanoTime() - started) / 1_000_000,
                note = note,
            ),
        )
    }

    companion object {
        private val DROP_REQUEST_HEADERS =
            setOf(
                "host",
                "connection",
                "content-length",
                "expect",
                "upgrade",
                "transfer-encoding",
                "keep-alive",
                "te",
                "trailer",
                "proxy-connection",
            )
        private val DROP_RESPONSE_HEADERS = setOf("connection", "content-length", "transfer-encoding", "keep-alive", "date")
        private val LOGGED_RESPONSE_HEADERS = setOf("content-type", "content-encoding", "location", "www-authenticate")

        /** `http://localhost:*`처럼 `*` 하나를 아무 문자열로 본다. */
        fun originMatches(
            pattern: String,
            origin: String,
        ): Boolean = Regex(pattern.split("*").joinToString(".*") { Regex.escape(it) }).matches(origin)
    }
}

/**
 * 운영 쓰기 차단(waffle-world-oci `argocd/snutt-prod/snutt-timetable/freeze.yaml`)을 옮긴 것. Istio VirtualService의 첫 route에
 * 메서드·경로 match를 붙이고, 맞지 않는 요청은 마지막 route `snutt-maintenance`의 directResponse 503으로 보낸다.
 */
object Freeze {
    private val READ_METHODS = Regex("GET|HEAD|OPTIONS")
    private val SEARCH_POST = Regex("^/((v1/)?(search_query|themes/search)|v2/lectures/search)$")

    const val NOTE = "freeze: 쓰기 차단(snutt-maintenance)"

    const val BODY =
        """{"errcode":0,"title":"서버 점검 안내","displayTitle":"서버 점검 안내","message":"서버 점검 중입니다.",""" +
            """"displayMessage":"점검이 끝난 뒤 다시 시도해 주세요."}"""

    val HEADERS = mapOf("content-type" to listOf("application/json"), "cache-control" to listOf("no-store"))

    fun allows(
        method: String,
        rawPath: String,
    ): Boolean = READ_METHODS.matches(method) || (method == "POST" && SEARCH_POST.matches(rawPath))
}

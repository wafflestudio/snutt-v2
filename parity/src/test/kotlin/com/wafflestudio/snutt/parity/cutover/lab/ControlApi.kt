package com.wafflestudio.snutt.parity.cutover.lab

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.concurrent.Executors

/**
 * v1 컨테이너의 shim이 stub 호출(메일·푸시)을 보내는 곳. 컨테이너가 `host.docker.internal`로 닿아야 하므로 모든 주소에 바인드한다.
 */
class CaptureSink {
    private var server: HttpServer? = null

    val port: Int get() = checkNotNull(server).address.port

    fun start() {
        if (server != null) return
        server =
            HttpServer.create(InetSocketAddress("0.0.0.0", 0), 64).apply {
                executor = Executors.newVirtualThreadPerTaskExecutor()
                createContext("/capture") { exchange ->
                    exchange.use {
                        runCatching { Captures.fromV1(labJson.readTree(it.requestBody.readAllBytes())) }
                            .onFailure { e -> System.err.println("capture 해석 실패: $e") }
                        it.sendResponseHeaders(204, -1)
                    }
                }
                start()
            }
    }

    fun stop() {
        server?.stop(0)
        server = null
    }
}

/** lab 제어 API. 응답은 모두 JSON이다. 경로 목록은 docs/cutover-e2e.md "제어 API". */
class ControlApi(
    private val lab: CutoverLab,
) {
    private var server: HttpServer? = null

    fun start() {
        server =
            HttpServer.create(InetSocketAddress(lab.config.controlHost, lab.config.controlPort), 64).apply {
                executor = Executors.newVirtualThreadPerTaskExecutor()
                createContext("/") { exchange -> exchange.use { handle(it) } }
                start()
            }
    }

    fun stop() {
        server?.stop(0)
    }

    private fun handle(exchange: HttpExchange) {
        val method = exchange.requestMethod
        val path =
            exchange.requestURI.path
                .trimEnd('/')
                .ifEmpty { "/" }
        val query = query(exchange.requestURI.rawQuery)
        val body = exchange.requestBody.readAllBytes().let { if (it.isEmpty()) null else labJson.readTree(it) }

        fun param(name: String): String? = query[name] ?: body?.get(name)?.takeUnless { it.isNull }?.asString()
        val (status, payload) =
            try {
                200 to
                    when ("$method $path") {
                        "GET /", "GET /status" -> lab.status()
                        "POST /phase/down" -> {
                            lab.down(param("mode")?.let(::downMode) ?: lab.config.downMode)
                            lab.status()
                        }
                        "POST /phase/v1" -> {
                            lab.backToV1()
                            lab.status()
                        }
                        "POST /phase/v2" -> lab.cutover(param("mode")?.let(::downMode) ?: lab.config.downMode)
                        "POST /phase/freeze" -> {
                            lab.freeze()
                            lab.status()
                        }
                        "POST /phase/migrate" -> lab.migrateWhileFrozen()
                        "POST /phase/switch" -> {
                            lab.switchToV2()
                            lab.status()
                        }
                        "POST /phase/open" -> {
                            lab.openWrites()
                            lab.status()
                        }
                        "POST /reset" -> {
                            lab.reset()
                            lab.status()
                        }
                        "GET /mail" ->
                            Captures.mails.filter { mail ->
                                (param("to") == null || mail.to == param("to")) && mail.seq > (param("after")?.toLong() ?: 0)
                            }
                        "GET /mail/latest-code" ->
                            Captures.mails.lastOrNull { it.code != null && (param("to") == null || it.to == param("to")) }?.let {
                                mapOf("to" to it.to, "code" to it.code, "seq" to it.seq, "server" to it.server, "subject" to it.subject)
                            } ?: throw NoSuchElementException("코드가 든 메일이 없다")
                        "GET /push" -> {
                            val registration = param("persona")?.let { lab.persona(it).fcmRegistrationId }
                            Captures.pushes.filter { push ->
                                (param("persona") == null || push.registrationId == registration) &&
                                    (param("server") == null || push.server == param("server")) &&
                                    push.seq > (param("after")?.toLong() ?: 0)
                            }
                        }
                        "GET /links" -> lab.status()["links"]
                        "POST /trigger/notification" ->
                            lab.triggerNotification(
                                personaName = param("persona") ?: "rich",
                                title = param("title") ?: "lab 알림",
                                message = param("message") ?: "lab이 만든 알림입니다",
                                deeplink = param("deeplink"),
                                push = param("push")?.toBoolean() ?: true,
                                type = param("type")?.toInt() ?: 0,
                            )
                        "POST /trigger/vacancy" -> lab.triggerVacancy(param("persona") ?: "rich")
                        "POST /trigger/friend-request" -> lab.triggerFriendRequest(param("from") ?: "newbie", param("to") ?: "rich")
                        "POST /trigger/diary" -> lab.triggerDiary()
                        "POST /trigger/deeplink" ->
                            lab.triggerV2Deeplink(
                                personaName = param("persona") ?: "rich",
                                kind = param("kind") ?: throw IllegalArgumentException("kind가 필요하다"),
                                push = param("push")?.toBoolean() ?: true,
                            )
                        "POST /traffic/mark" -> {
                            lab.traffic.marker(lab.phase, param("label") ?: "mark")
                            mapOf(
                                "ok" to true,
                                "file" to lab.traffic.file.toString(),
                                "seq" to
                                    lab.traffic
                                        .entries()
                                        .lastOrNull()
                                        ?.path("seq")
                                        ?.asLong(),
                            )
                        }
                        "GET /traffic/summary" ->
                            TrafficSummary.summarize(
                                TrafficSummary.window(lab.traffic.entries(), param("since"), param("after")?.toLong(), param("afterTs")),
                                param("phase"),
                                param("client"),
                            )
                        "GET /feedback" -> SocialStubs.feedbackIssues()
                        else -> throw NoSuchElementException("없는 경로: $method $path")
                    }
            } catch (e: NoSuchElementException) {
                404 to mapOf("error" to e.message)
            } catch (e: IllegalArgumentException) {
                400 to mapOf("error" to e.message)
            } catch (e: Exception) {
                500 to mapOf("error" to e.toString())
            }
        val bytes = labJson.writerWithDefaultPrettyPrinter().writeValueAsBytes(payload)
        exchange.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.write(bytes)
    }

    private fun downMode(value: String): DownMode =
        when (value.lowercase()) {
            "503", "unavailable", "unavailable_503" -> DownMode.UNAVAILABLE_503
            "refused" -> DownMode.REFUSED
            "reset" -> DownMode.RESET
            else -> throw IllegalArgumentException("mode는 503 | refused | reset")
        }

    private fun query(raw: String?): Map<String, String> =
        raw
            ?.split('&')
            ?.filter { it.isNotEmpty() }
            ?.associate { part ->
                val (key, value) = part.split('=', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                URLDecoder.decode(key, Charsets.UTF_8) to URLDecoder.decode(value, Charsets.UTF_8)
            } ?: emptyMap()
}

/** `./gradlew :parity:cutoverLab`의 진입점. Ctrl+C로 끄면 컨테이너도 내린다. */
object CutoverLabMain {
    @JvmStatic
    fun main(args: Array<String>) {
        val lab = CutoverLab()
        val control = ControlApi(lab)
        Runtime.getRuntime().addShutdownHook(
            Thread {
                control.stop()
                lab.stop()
            },
        )
        control.start()
        println("cutover lab: 제어 API http://${lab.config.controlHost}:${lab.config.controlPort}/status (기동 중)")
        lab.start()
        val warnings = lab.seed.warnings
        println(
            """
            |cutover lab 준비됨
            |  앞단(앱이 붙는 주소): http://${lab.config.frontHost}:${lab.config.frontPort}  (${lab.config.publicBaseUrls.joinToString()})
            |  제어 API: http://${lab.config.controlHost}:${lab.config.controlPort}/status
            |  트래픽 기록: ${lab.traffic.file}
            |  시드 경고 ${warnings.size}건${if (warnings.isEmpty()) "" else ":\n    " + warnings.joinToString("\n    ")}
            """.trimMargin(),
        )
        Thread.currentThread().join()
    }
}

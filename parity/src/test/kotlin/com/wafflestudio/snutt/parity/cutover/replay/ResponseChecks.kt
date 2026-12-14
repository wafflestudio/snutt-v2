package com.wafflestudio.snutt.parity.cutover.replay

import tools.jackson.databind.JsonNode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime

/** 클라이언트 디코더가 이 응답을 받지 못하는 이유 하나. */
data class Violation(
    val path: String,
    val problem: String,
)

/** 매니페스트의 `response.fields` 규칙으로 응답 바디를 본다. 규칙의 뜻은 clients/README.md. */
object FieldChecks {
    /**
     * @param lenientMoshi Android(Moshi)는 문자열 필드에 숫자가 와도 읽고(`JsonReader.nextString`), 정수 필드에 숫자 문자열이 와도 읽는다.
     */
    fun check(
        body: JsonNode,
        rules: List<FieldRule>,
        lenientMoshi: Boolean = false,
    ): List<Violation> = rules.flatMap { check(body, it, lenientMoshi) }

    private fun tokens(path: String): List<String> {
        require(path.startsWith("$")) { "경로는 \$로 시작한다: $path" }
        return Regex("""\.([A-Za-z0-9_\-]+)|\[\*]""").findAll(path.removePrefix("$")).map { it.value }.toList()
    }

    fun check(
        body: JsonNode,
        rule: FieldRule,
        lenientMoshi: Boolean = false,
    ): List<Violation> {
        val steps = tokens(rule.path)
        if (steps.isEmpty()) return listOfNotNull(checkValue(body, "$", rule, lenientMoshi))
        var current = listOf(body to "$")
        steps.dropLast(1).forEach { step ->
            current = current.flatMap { (node, at) -> children(node, at, step) }.filter { (node, _) -> !node.isNull && !node.isMissingNode }
        }
        val last = steps.last()
        return current.flatMap { (parent, at) ->
            if (last == "[*]") {
                if (!parent.isArray) return@flatMap emptyList()
                children(parent, at, last).mapNotNull { (node, childAt) ->
                    if (node.isNull) {
                        (
                            if (rule.required) {
                                Violation(
                                    childAt,
                                    "null",
                                )
                            } else {
                                null
                            }
                        )
                    } else {
                        checkValue(node, childAt, rule, lenientMoshi)
                    }
                }
            } else {
                if (!parent.isObject) return@flatMap listOf(Violation(at, "객체가 아니다(${parent.nodeType})"))
                val key = last.removePrefix(".")
                val node = parent.get(key)
                val childAt = "$at.$key"
                when {
                    node == null -> listOfNotNull(if (rule.required) Violation(childAt, "없음") else null)
                    node.isNull -> listOfNotNull(if (rule.required) Violation(childAt, "null") else null)
                    else -> listOfNotNull(checkValue(node, childAt, rule, lenientMoshi))
                }
            }
        }
    }

    private fun children(
        node: JsonNode,
        at: String,
        step: String,
    ): List<Pair<JsonNode, String>> =
        if (step == "[*]") {
            if (node.isArray) node.values().mapIndexed { index, child -> child to "$at[$index]" } else emptyList()
        } else {
            val key = step.removePrefix(".")
            listOf(node.path(key) to "$at.$key")
        }

    private fun checkValue(
        node: JsonNode,
        at: String,
        rule: FieldRule,
        lenientMoshi: Boolean,
    ): Violation? {
        val typeOk =
            when (rule.type) {
                "string" -> node.isString || (lenientMoshi && node.isNumber)
                "int" ->
                    node.isIntegralNumber ||
                        (node.isNumber && node.asDouble() % 1.0 == 0.0) ||
                        (lenientMoshi && node.isString && node.asString().toLongOrNull() != null)
                "number" -> node.isNumber
                "boolean" -> node.isBoolean
                "object" -> node.isObject
                "array" -> node.isArray
                else -> true
            }
        if (!typeOk) return Violation(at, "${rule.type}가 아니다: ${node.toString().take(80)}")
        if (rule.enum != null) {
            val value: Any? = if (node.isNumber) node.asLong() else node.asString()
            val allowed = rule.enum.map { if (it is Number) it.toLong() else it.toString() }
            if (value !in allowed) return Violation(at, "enum 밖의 값 $value (허용 ${rule.enum})")
        }
        if (rule.format != null && node.isString) {
            val text = node.asString()
            if (!DateFormats.accepts(rule.format, text)) return Violation(at, "${rule.format} 형식이 아니다: $text")
        }
        return null
    }
}

object DateFormats {
    private val ISO_NO_FRACTION = Regex("""^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(Z|[+-]\d{2}:?\d{2})$""")
    private val ISO_FRACTION = Regex("""^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d+)?(Z|[+-]\d{2}:?\d{2})$""")
    private val ISO_FRACTION_NO_ZONE = Regex("""^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d+$""")

    fun accepts(
        format: String,
        text: String,
    ): Boolean =
        when (format) {
            // java.time.Instant.parse/OffsetDateTime.parse: Z나 오프셋이 있어야 한다.
            "instant", "offset-date-time" -> runCatching { OffsetDateTime.parse(text) }.isSuccess
            "local-date-time" -> runCatching { LocalDateTime.parse(text) }.isSuccess
            "local-date" -> runCatching { LocalDate.parse(text) }.isSuccess
            "iso8601" -> ISO_NO_FRACTION.matches(text)
            "iso8601-fractional" -> ISO_FRACTION.matches(text)
            // iOS 4.x APIClientProvider.LenientDateTranscoder: 소수 초 있는/없는 ISO8601, 또는 시간대 없이 소수 초가 있는 값.
            "ios-lenient" -> ISO_FRACTION.matches(text) || ISO_FRACTION_NO_ZONE.matches(text)
            else -> true
        }
}

/**
 * iOS 4.x가 응답을 디코딩하는 OpenAPI 문서(swift-openapi-generator)로 응답을 본다. 생성된 타입은 `required` 필드가 없거나 null이면,
 * 있는 필드의 타입·enum이 틀리면 디코딩에 실패한다. 문서에 없는 상태 코드는 `undocumented`로 처리돼 성공으로 보지 않는다.
 * 날짜(`format: date-time`)는 앱의 LenientDateTranscoder 규칙으로 본다.
 */
class OpenApiCheck(
    private val spec: JsonNode,
) {
    /** operationId → (method, path, operation). */
    private val operations: Map<String, Triple<String, String, JsonNode>> =
        buildMap {
            spec.path("paths").properties().forEach { (path, item) ->
                item.properties().forEach { (method, operation) ->
                    operation.get("operationId")?.asString()?.let { put(it, Triple(method.uppercase(), path, operation)) }
                }
            }
        }

    fun documentedStatuses(operationId: String): List<String> =
        operations[operationId]
            ?.third
            ?.path("responses")
            ?.properties()
            ?.map { it.key }
            .orEmpty()

    fun check(
        operationId: String,
        status: Int,
        body: JsonNode?,
    ): List<Violation> {
        val operation = operations[operationId]?.third ?: return listOf(Violation("$", "문서에 operationId $operationId 없음"))
        val responses = operation.path("responses")
        val response =
            responses.get(status.toString())
                ?: return listOf(Violation("status", "문서에 없는 상태 $status (문서: ${documentedStatuses(operationId)})"))
        val schema =
            response
                .path("content")
                .path("application/json")
                .path("schema")
                .takeUnless { it.isMissingNode } ?: return emptyList()
        if (body == null) return listOf(Violation("$", "JSON 바디가 아니다"))
        return validate(schema, body, "$", 0)
    }

    private fun resolve(schema: JsonNode): JsonNode {
        var current = schema
        repeat(10) {
            val ref = current.get("\$ref")?.asString() ?: return current
            current = spec.at(ref.removePrefix("#"))
        }
        return current
    }

    private fun types(schema: JsonNode): Set<String> {
        val type = schema.get("type") ?: return emptySet()
        return if (type.isArray) type.values().map { it.asString() }.toSet() else setOf(type.asString())
    }

    private fun validate(
        rawSchema: JsonNode,
        node: JsonNode,
        at: String,
        depth: Int,
    ): List<Violation> {
        if (depth > 40) return emptyList()
        val schema = resolve(rawSchema)
        schema.get("allOf")?.let { all -> return all.values().flatMap { validate(it, node, at, depth + 1) } }
        (schema.get("oneOf") ?: schema.get("anyOf"))?.let { options ->
            val results = options.values().map { validate(it, node, at, depth + 1) }
            return if (results.any { it.isEmpty() }) emptyList() else results.minBy { it.size }
        }
        val types = types(schema)
        if (node.isNull) {
            return if ("null" in types || schema.path("nullable").asBoolean(false)) emptyList() else listOf(Violation(at, "null"))
        }
        val actual =
            when {
                node.isString -> "string"
                node.isIntegralNumber -> "integer"
                node.isNumber -> "number"
                node.isBoolean -> "boolean"
                node.isArray -> "array"
                node.isObject -> "object"
                else -> "?"
            }
        val typeOk = types.isEmpty() || actual in types || (actual == "integer" && "number" in types)
        if (!typeOk) return listOf(Violation(at, "${types.joinToString("|")}가 아니다: ${node.toString().take(80)}"))
        schema.get("enum")?.let { values ->
            val allowed = values.values().map { it.asString() }
            if (node.asString() !in allowed) return listOf(Violation(at, "enum 밖의 값 ${node.asString()} (허용 $allowed)"))
        }
        if (actual == "string" &&
            schema.path("format").asString("") == "date-time" &&
            !DateFormats.accepts("ios-lenient", node.asString())
        ) {
            return listOf(Violation(at, "date-time 형식이 아니다: ${node.asString()}"))
        }
        val out = mutableListOf<Violation>()
        if (actual == "array") {
            schema.get("items")?.let { items ->
                node.values().forEachIndexed { i, child ->
                    out +=
                        validate(items, child, "$at[$i]", depth + 1)
                }
            }
        }
        if (actual == "object") {
            val properties = schema.path("properties")
            schema.path("required").values().map { it.asString() }.forEach { key ->
                val value = node.get(key)
                val propertySchema = properties.get(key)?.let(::resolve)
                val nullable =
                    propertySchema != null && ("null" in types(propertySchema) || propertySchema.path("nullable").asBoolean(false))
                if (value == null) {
                    out += Violation("$at.$key", "required 필드 없음")
                } else if (value.isNull && !nullable) {
                    out += Violation("$at.$key", "required 필드가 null")
                }
            }
            properties.properties().forEach { (key, propertySchema) ->
                val value = node.get(key) ?: return@forEach
                if (value.isNull && key !in schema.path("required").values().map { it.asString() }) return@forEach
                out += validate(propertySchema, value, "$at.$key", depth + 1)
            }
            schema.get("additionalProperties")?.takeIf { it.isObject }?.let { extra ->
                node.properties().filter { (key, _) -> !properties.has(key) }.forEach { (key, value) ->
                    out +=
                        validate(extra, value, "$at.$key", depth + 1)
                }
            }
        }
        return out
    }
}

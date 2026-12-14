package com.wafflestudio.snutt.parity.cutover.replay

import tools.jackson.databind.JsonNode

/**
 * 같은 요청에 대한 v1 응답과 v2 응답에서 id 자리의 값을 비교한다. 앱은 id를 캐시하고(마지막 본 시간표, 친구, 테마) 목록을 받은 순서대로
 * 보여 주므로, 같은 경로(배열 인덱스 포함)의 id가 다르면 id가 바뀌었거나 순서가 바뀐 것이다. 타입(문자열 ↔ 숫자)도 본다.
 */
object IdContinuity {
    private val ID_KEY = Regex("""^(_id|id|.*_id|.*Id|.*Ids|.*_ids)$""")

    fun compare(
        v1: JsonNode,
        v2: JsonNode,
        at: String = "$",
    ): List<Violation> {
        val out = mutableListOf<Violation>()
        walk(v1, v2, at, null, out)
        return out
    }

    private fun walk(
        v1: JsonNode,
        v2: JsonNode?,
        at: String,
        key: String?,
        out: MutableList<Violation>,
    ) {
        when {
            v1.isObject ->
                v1.properties().forEach { (childKey, child) ->
                    val other = v2?.takeIf { it.isObject }?.get(childKey)
                    walk(child, other, "$at.$childKey", childKey, out)
                }
            v1.isArray -> {
                if (v2 != null && v2.isArray && key != null && ID_KEY.matches(key)) {
                    val left = v1.values().map { it.toString() }
                    val right = v2.values().map { it.toString() }
                    if (left != right) out += Violation(at, "id 목록이 다르다: v1=${left.take(5)} v2=${right.take(5)}")
                    return
                }
                v1.values().forEachIndexed { index, child ->
                    walk(child, v2?.takeIf { it.isArray }?.get(index), "$at[$index]", key, out)
                }
            }
            key != null && ID_KEY.matches(key) && (v1.isString || v1.isNumber) -> {
                when {
                    v2 == null || v2.isMissingNode -> out += Violation(at, "v2에 없다(v1=$v1)")
                    v1.isNumber != v2.isNumber -> out += Violation(at, "타입이 다르다: v1=$v1 v2=$v2")
                    v1.toString() != v2.toString() -> out += Violation(at, "값이 다르다: v1=$v1 v2=$v2")
                }
            }
        }
    }
}

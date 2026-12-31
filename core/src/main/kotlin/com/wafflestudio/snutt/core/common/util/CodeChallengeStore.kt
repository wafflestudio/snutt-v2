package com.wafflestudio.snutt.core.common.util

import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import org.springframework.data.redis.core.StringRedisTemplate
import tools.jackson.databind.json.JsonMapper
import java.time.Duration

class CodeChallengeStore(
    private val redisTemplate: StringRedisTemplate,
    private val jsonMapper: JsonMapper,
    namespace: String,
    private val ttl: Duration = Duration.ofMinutes(3),
    private val maxSendsPerHour: Int = 5,
) {
    private val codePrefix = "$namespace:code:"
    private val attemptPrefix = "$namespace:attempt:"
    private val sendMinutePrefix = "$namespace:send-minute:"
    private val sendHourPrefix = "$namespace:send-hour:"
    private val window = Duration.ofHours(1)

    private data class Stored(
        val payload: String,
        val code: String,
    )

    fun throttleSend(key: Any) {
        val firstInMinute =
            redisTemplate.opsForValue().setIfAbsent(sendMinutePrefix + key, "1", Duration.ofMinutes(1)) ?: false
        if (!firstInMinute) throw SnuttException(ErrorType.TOO_MANY_VERIFICATION_CODE_REQUESTS)

        val hourKey = sendHourPrefix + key
        val sendsThisHour = redisTemplate.opsForValue().increment(hourKey) ?: 1L
        if (sendsThisHour == 1L) {
            redisTemplate.expire(hourKey, window)
        }
        if (sendsThisHour > maxSendsPerHour) throw SnuttException(ErrorType.TOO_MANY_VERIFICATION_CODE_REQUESTS)
    }

    fun store(
        key: Any,
        code: String,
        payload: String = "",
    ) {
        throttleSend(key)
        redisTemplate.delete(attemptPrefix + key)
        val stored = Stored(payload = payload, code = code)
        redisTemplate.opsForValue().set(codePrefix + key, jsonMapper.writeValueAsString(stored), ttl)
    }

    fun verify(
        key: Any,
        code: String,
    ): String {
        val attemptKey = attemptPrefix + key
        val attempts = redisTemplate.opsForValue().increment(attemptKey) ?: 1L
        redisTemplate.expire(attemptKey, window)
        if (attempts > VerificationCode.MAX_ATTEMPTS) throw SnuttException(ErrorType.INVALID_VERIFICATION_CODE)
        val stored =
            read(key)?.takeIf { it.code == code } ?: throw SnuttException(ErrorType.INVALID_VERIFICATION_CODE)
        redisTemplate.opsForValue().decrement(attemptKey)
        return stored.payload
    }

    fun extend(
        key: Any,
        ttl: Duration,
    ) {
        redisTemplate.expire(codePrefix + key, ttl)
    }

    fun clear(key: Any) {
        redisTemplate.delete(codePrefix + key)
        redisTemplate.delete(attemptPrefix + key)
    }

    private fun read(key: Any): Stored? =
        redisTemplate
            .opsForValue()
            .get(codePrefix + key)
            ?.let { jsonMapper.readValue(it, Stored::class.java) }
}

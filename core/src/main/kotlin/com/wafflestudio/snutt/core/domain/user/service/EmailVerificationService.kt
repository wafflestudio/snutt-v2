package com.wafflestudio.snutt.core.domain.user.service

import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.core.common.mail.UserMailType
import com.wafflestudio.snutt.core.common.util.CodeChallengeStore
import com.wafflestudio.snutt.core.common.util.VerificationCode
import com.wafflestudio.snutt.core.common.util.normalizeEmail
import com.wafflestudio.snutt.core.domain.auth.service.AuthService
import com.wafflestudio.snutt.core.domain.maillog.service.MailLogService
import com.wafflestudio.snutt.core.domain.user.model.User
import com.wafflestudio.snutt.core.domain.user.repository.UserRepository
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper

@Service
class EmailVerificationService(
    redisTemplate: StringRedisTemplate,
    jsonMapper: JsonMapper,
    private val userRepository: UserRepository,
    private val mailLogService: MailLogService,
    private val authService: AuthService,
) {
    private val store = CodeChallengeStore(redisTemplate, jsonMapper, "verification")

    companion object {
        private val snuMailRegex = Regex("^[a-zA-Z0-9._%+-]+@snu\\.ac\\.kr$", RegexOption.IGNORE_CASE)
        private const val MAX_EMAIL_LENGTH = 255
    }

    fun sendVerificationCode(
        userId: Long,
        email: String,
    ) {
        val user = getUser(userId)
        val normalized = normalizeEmail(email)
        if (user.isEmailVerified) throw SnuttException(ErrorType.EMAIL_ALREADY_VERIFIED)
        if (normalized.length > MAX_EMAIL_LENGTH || !snuMailRegex.matches(normalized)) throw SnuttException(ErrorType.INVALID_EMAIL)
        userRepository.findByEmailAndIsEmailVerifiedTrueAndActiveTrue(normalized)?.let { throw authService.duplicateEmailOf(it) }
        val code = VerificationCode.generateEmailVerificationCode()
        mailLogService.send(UserMailType.VERIFICATION, normalized, listOf(userId)) {
            store.store(userId, code, payload = normalized)
            mapOf("code" to code)
        }
    }

    @Transactional
    fun verifyEmail(
        userId: Long,
        code: String,
    ) {
        val user = getUser(userId)
        val email = normalizeEmail(store.verify(userId, code))
        userRepository
            .findByEmailAndIsEmailVerifiedTrueAndActiveTrue(email)
            ?.takeIf { it.id != userId }
            ?.let { throw authService.duplicateEmailOf(it) }
        user.email = email
        user.isEmailVerified = true
        try {
            userRepository.saveAndFlush(user)
        } catch (e: DataIntegrityViolationException) {
            throw authService.duplicateEmailAfterConflict(email, userId)
        }
        store.clear(userId)
    }

    @Transactional
    fun resetEmailVerification(userId: Long) {
        val user = getUser(userId)
        user.isEmailVerified = false
        userRepository.save(user)
    }

    private fun getUser(userId: Long): User = userRepository.findByIdAndActiveTrue(userId) ?: throw SnuttException(ErrorType.USER_NOT_FOUND)
}

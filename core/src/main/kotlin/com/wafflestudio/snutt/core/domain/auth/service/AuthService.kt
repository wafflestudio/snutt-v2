package com.wafflestudio.snutt.core.domain.auth.service

import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.core.common.error.conflictAs
import com.wafflestudio.snutt.core.common.util.PasswordPolicy
import com.wafflestudio.snutt.core.common.util.normalizeEmail
import com.wafflestudio.snutt.core.domain.auth.AuthProvider
import com.wafflestudio.snutt.core.domain.auth.OAuth2Client
import com.wafflestudio.snutt.core.domain.auth.OAuth2UserResponse
import com.wafflestudio.snutt.core.domain.auth.authProvidersOf
import com.wafflestudio.snutt.core.domain.auth.duplicateEmailException
import com.wafflestudio.snutt.core.domain.auth.model.RefreshToken
import com.wafflestudio.snutt.core.domain.auth.repository.RefreshTokenRepository
import com.wafflestudio.snutt.core.domain.device.service.DeviceService
import com.wafflestudio.snutt.core.domain.user.event.UserCredentialChangedEvent
import com.wafflestudio.snutt.core.domain.user.event.UserRegisteredEvent
import com.wafflestudio.snutt.core.domain.user.model.User
import com.wafflestudio.snutt.core.domain.user.model.UserSocialAuth
import com.wafflestudio.snutt.core.domain.user.repository.UserRepository
import com.wafflestudio.snutt.core.domain.user.repository.UserSocialAuthRepository
import com.wafflestudio.snutt.core.domain.user.service.UserNicknameService
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.ApplicationEventPublisher
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.util.Base64

data class TokenPair(
    val accessToken: String,
    val refreshToken: String,
)

@Service
class AuthService(
    private val userRepository: UserRepository,
    private val userSocialAuthRepository: UserSocialAuthRepository,
    private val refreshTokenRepository: RefreshTokenRepository,
    private val deviceService: DeviceService,
    private val accessTokenService: AccessTokenService,
    private val userNicknameService: UserNicknameService,
    private val passwordEncoder: PasswordEncoder,
    private val eventPublisher: ApplicationEventPublisher,
    oauth2Clients: Map<String, OAuth2Client>,
    @param:Value("\${snutt.auth.refresh-token-ttl}") private val refreshTokenTtl: Duration,
) {
    private val oauth2Clients = oauth2Clients.mapKeys { AuthProvider.valueOf(it.key) }
    private val secureRandom = SecureRandom()

    companion object {
        private val emailRegex = """^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}$""".toRegex()
    }

    @Transactional
    fun registerLocal(
        localId: String,
        password: String,
        email: String,
    ): User {
        if (!localId.matches(PasswordPolicy.localIdRegex)) throw SnuttException(ErrorType.INVALID_LOCAL_ID)
        if (!PasswordPolicy.isValidPassword(password)) throw SnuttException(ErrorType.INVALID_PASSWORD)
        val normalizedEmail = normalizeEmail(email)
        if (!normalizedEmail.matches(emailRegex)) throw SnuttException(ErrorType.INVALID_EMAIL)
        if (userRepository.existsByLocalIdAndActiveTrue(localId)) throw SnuttException(ErrorType.DUPLICATE_LOCAL_ID)
        userRepository.findByEmailAndIsEmailVerifiedTrueAndActiveTrue(normalizedEmail)?.let { throw duplicateEmailOf(it) }

        val nickname = userNicknameService.generateUniqueRandomNickname()
        val user =
            User(
                email = normalizedEmail,
                nickname = nickname.name,
                nicknameTag = nickname.tag,
                localId = localId,
                localPw = passwordEncoder.encode(password),
            )
        conflictAs(ErrorType.DUPLICATE_LOCAL_ID) { userRepository.saveAndFlush(user) }
        eventPublisher.publishEvent(UserRegisteredEvent(user.id!!))
        return user
    }

    @Transactional
    fun loginLocal(
        localId: String,
        password: String,
    ): User {
        val user = userRepository.findByLocalIdAndActiveTrue(localId) ?: throw SnuttException(ErrorType.UNREGISTERED_LOCAL_ID)
        if (!passwordEncoder.matches(password, user.localPw)) throw SnuttException(ErrorType.PASSWORD_MISMATCH)
        user.lastLoginAt = Instant.now()
        return user
    }

    @Transactional
    fun loginSocial(
        provider: AuthProvider,
        token: String,
    ): User {
        val response = fetchSocialUser(provider, token)
        val user = findBySocialResponse(provider, response) ?: createSocialUser(provider, response)
        user.lastLoginAt = Instant.now()
        return user
    }

    @Transactional
    fun refresh(refreshToken: String): Pair<User, TokenPair> {
        val presentedTokenHash = sha256Hex(refreshToken)
        val refreshTokenRecord =
            refreshTokenRepository.findByTokenHash(presentedTokenHash)
                ?: throw SnuttException(ErrorType.INVALID_REFRESH_TOKEN)
        val user = refreshTokenRecord.user
        if (!user.active) throw SnuttException(ErrorType.INVALID_REFRESH_TOKEN)

        val newRefreshToken = generateRefreshToken()
        val now = Instant.now()
        val rotatedCount =
            refreshTokenRepository.rotate(
                presentedTokenHash = presentedTokenHash,
                newTokenHash = sha256Hex(newRefreshToken),
                newExpiresAt = now + refreshTokenTtl,
                now = now,
            )
        if (rotatedCount == 0) throw SnuttException(ErrorType.INVALID_REFRESH_TOKEN)

        val accessToken = accessTokenService.issue(AccessTokenPayload(userId = user.id!!, tokenVersion = user.tokenVersion))
        return user to TokenPair(accessToken = accessToken, refreshToken = newRefreshToken)
    }

    /** 갱신으로 받은 access token이 쓰였으므로 함께 나간 refresh token을 확정한다. 이미 확정됐거나 지난 세대면 아무 일도 하지 않는다. */
    @Transactional
    fun confirmRefresh(receipt: RefreshReceipt) {
        val refreshTokenRecord = refreshTokenRepository.findForUpdateById(receipt.refreshTokenId) ?: return
        if (refreshTokenRecord.generation + 1 == receipt.generation) refreshTokenRecord.confirmPending()
    }

    @Transactional
    fun issueTokens(user: User): TokenPair {
        val refreshToken = generateRefreshToken()
        refreshTokenRepository.save(
            RefreshToken(
                user = user,
                tokenHash = sha256Hex(refreshToken),
                expiresAt = Instant.now() + refreshTokenTtl,
            ),
        )
        val accessToken = accessTokenService.issue(AccessTokenPayload(userId = user.id!!, tokenVersion = user.tokenVersion))
        return TokenPair(accessToken = accessToken, refreshToken = refreshToken)
    }

    @Transactional
    fun logout(
        refreshToken: String,
        fcmRegistrationId: String?,
    ) {
        val refreshTokenRecord = refreshTokenRepository.findByTokenHash(sha256Hex(refreshToken)) ?: return
        val userId = refreshTokenRecord.user.id!!
        refreshTokenRepository.delete(refreshTokenRecord)
        if (fcmRegistrationId == null) return
        deviceService.removeRegistrationId(userId, fcmRegistrationId)
    }

    @Transactional
    fun attachLocal(
        userId: Long,
        localId: String,
        password: String,
    ): User {
        val user = getActiveUserForUpdate(userId)
        if (user.localId != null) throw SnuttException(ErrorType.ALREADY_LOCAL_ACCOUNT)
        if (!localId.matches(PasswordPolicy.localIdRegex)) throw SnuttException(ErrorType.INVALID_LOCAL_ID)
        if (!PasswordPolicy.isValidPassword(password)) throw SnuttException(ErrorType.INVALID_PASSWORD)
        if (userRepository.existsByLocalIdAndActiveTrue(localId)) throw SnuttException(ErrorType.DUPLICATE_LOCAL_ID)
        user.localId = localId
        user.localPw = passwordEncoder.encode(password)
        conflictAs(ErrorType.DUPLICATE_LOCAL_ID) { userRepository.saveAndFlush(user) }
        revokeSessions(user)
        return user
    }

    @Transactional
    fun attachSocial(
        userId: Long,
        provider: AuthProvider,
        token: String,
    ): User {
        val response = fetchSocialUser(provider, token)
        val user = getActiveUserForUpdate(userId)
        if (response.email != null) {
            val presentUser = userRepository.findByEmailAndIsEmailVerifiedTrueAndActiveTrue(response.email)
            if (presentUser != null && presentUser.id != userId) throw duplicateEmailOf(presentUser)
        }
        if (userSocialAuthRepository.findByUserIdAndProvider(userId, provider) != null) {
            throw SnuttException(ErrorType.ALREADY_SOCIAL_ACCOUNT)
        }
        if (userSocialAuthRepository.existsByProviderAndSub(provider, response.socialId)) {
            throw SnuttException(ErrorType.DUPLICATE_SOCIAL_ACCOUNT)
        }
        insertSocialAuth(userId, provider, response)
        revokeSessions(user)
        return user
    }

    @Transactional
    fun detachSocial(
        userId: Long,
        provider: AuthProvider,
    ): User {
        val user = getActiveUserForUpdate(userId)
        val socialProviders = userSocialAuthRepository.findByUserId(userId).map { it.provider }
        if (provider !in socialProviders) throw SnuttException(ErrorType.SOCIAL_PROVIDER_NOT_ATTACHED)
        if (socialProviders.size + (if (user.localId != null) 1 else 0) == 1) {
            throw SnuttException(ErrorType.CANNOT_REMOVE_LAST_AUTH_PROVIDER)
        }
        userSocialAuthRepository.deleteByUserIdAndProvider(userId, provider)
        revokeSessions(user)
        return user
    }

    /** [existing]이 이미 쓰는 이메일이라는 DUPLICATE_EMAIL 예외. 메시지는 [existing]의 로그인 수단을 안내한다. */
    fun duplicateEmailOf(existing: User): SnuttException =
        duplicateEmailException(authProvidersOf(existing, userSocialAuthRepository.findByUserId(existing.id!!).map { it.provider }))

    /** 제약 위반으로 깨진 영속성 컨텍스트를 피해 새 트랜잭션에서 이메일을 선점한 사용자를 다시 찾는다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    fun duplicateEmailAfterConflict(
        email: String,
        userId: Long,
    ): SnuttException {
        val present = userRepository.findByEmailAndIsEmailVerifiedTrueAndActiveTrue(normalizeEmail(email))?.takeIf { it.id != userId }
        return duplicateEmailOf(present ?: getActiveUser(userId))
    }

    @Transactional(readOnly = true)
    fun getAuthProviders(userId: Long): List<AuthProvider> =
        authProvidersOf(getActiveUser(userId), userSocialAuthRepository.findByUserId(userId).map { it.provider })

    @Transactional
    fun changePassword(
        userId: Long,
        currentPassword: String,
        newPassword: String,
    ): User {
        val user = getActiveUserForUpdate(userId)
        if (user.localPw == null) throw SnuttException(ErrorType.INVALID_LOCAL_ID)
        if (!passwordEncoder.matches(currentPassword, user.localPw)) throw SnuttException(ErrorType.PASSWORD_MISMATCH)
        if (!PasswordPolicy.isValidPassword(newPassword)) throw SnuttException(ErrorType.INVALID_PASSWORD)
        user.localPw = passwordEncoder.encode(newPassword)
        revokeSessions(user)
        return user
    }

    @Transactional
    fun revokeSessions(user: User) {
        user.tokenVersion += 1
        refreshTokenRepository.deleteAllByUserId(user.id!!)
        eventPublisher.publishEvent(UserCredentialChangedEvent(user.id!!))
    }

    private fun getActiveUser(userId: Long): User =
        userRepository.findByIdAndActiveTrue(userId) ?: throw SnuttException(ErrorType.USER_NOT_FOUND)

    private fun getActiveUserForUpdate(userId: Long): User =
        userRepository.findForUpdateByIdAndActiveTrue(userId) ?: throw SnuttException(ErrorType.USER_NOT_FOUND)

    private fun fetchSocialUser(
        provider: AuthProvider,
        token: String,
    ): OAuth2UserResponse {
        val oauth2Client = checkNotNull(oauth2Clients[provider]) { "unsupported provider: $provider" }
        val response = oauth2Client.getMe(token) ?: throw SnuttException(ErrorType.SOCIAL_LOGIN_FAILED)
        return response.copy(email = response.email?.let(::normalizeEmail))
    }

    private fun findBySocialResponse(
        provider: AuthProvider,
        response: OAuth2UserResponse,
    ): User? {
        userSocialAuthRepository.findActiveUserByProviderAndSub(provider, response.socialId)?.let { return it }
        if (provider != AuthProvider.APPLE) return null
        val transferSub = response.transferInfo ?: return null
        val auth = userSocialAuthRepository.findActiveByProviderAndTransferSub(provider, transferSub) ?: return null
        val user = userRepository.findForUpdateByIdAndActiveTrue(auth.userId) ?: return null
        auth.sub = response.socialId
        auth.email = response.email
        userSocialAuthRepository.save(auth)
        revokeSessions(user)
        return user
    }

    private fun createSocialUser(
        provider: AuthProvider,
        response: OAuth2UserResponse,
    ): User {
        if (response.email != null) {
            val present = userRepository.findByEmailAndIsEmailVerifiedTrueAndActiveTrue(response.email)
            if (present != null) throw duplicateEmailOf(present)
        }
        val nickname = userNicknameService.generateUniqueRandomNickname()
        val user =
            User(
                email = response.email,
                isEmailVerified = false,
                nickname = nickname.name,
                nicknameTag = nickname.tag,
            )
        conflictAs(ErrorType.DUPLICATE_SOCIAL_ACCOUNT) { userRepository.saveAndFlush(user) }
        insertSocialAuth(user.id!!, provider, response)
        eventPublisher.publishEvent(UserRegisteredEvent(user.id!!))
        return user
    }

    private fun insertSocialAuth(
        userId: Long,
        provider: AuthProvider,
        response: OAuth2UserResponse,
    ): UserSocialAuth =
        conflictAs(ErrorType.DUPLICATE_SOCIAL_ACCOUNT) {
            userSocialAuthRepository.save(
                UserSocialAuth(
                    userId = userId,
                    provider = provider,
                    sub = response.socialId,
                    email = response.email,
                    displayName = response.name,
                    transferSub = response.transferInfo,
                ),
            )
        }

    private fun generateRefreshToken(): String {
        val bytes = ByteArray(32)
        secureRandom.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun sha256Hex(value: String): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }
}

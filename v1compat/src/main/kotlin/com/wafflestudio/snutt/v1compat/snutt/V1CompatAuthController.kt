package com.wafflestudio.snutt.v1compat.snutt

import com.fasterxml.jackson.annotation.JsonAlias
import com.fasterxml.jackson.annotation.JsonProperty
import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.core.common.util.EmailMask
import com.wafflestudio.snutt.core.common.util.normalizeEmail
import com.wafflestudio.snutt.core.domain.auth.AuthProvider
import com.wafflestudio.snutt.core.domain.auth.service.AuthService
import com.wafflestudio.snutt.core.domain.device.service.DeviceService
import com.wafflestudio.snutt.core.domain.user.model.User
import com.wafflestudio.snutt.core.domain.user.repository.UserRepository
import com.wafflestudio.snutt.core.domain.user.service.PasswordResetService
import com.wafflestudio.snutt.v1compat.auth.LegacyTokenService
import com.wafflestudio.snutt.v1compat.auth.V1CurrentUser
import com.wafflestudio.snutt.v1compat.auth.V1Public
import com.wafflestudio.snutt.v1compat.snutt.dto.LegacyLoginResponse
import com.wafflestudio.snutt.v1compat.snutt.dto.LegacyOkResponse
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

data class LegacyLocalRegisterRequest(
    val id: String,
    val password: String,
    val email: String,
)

data class LegacyLocalLoginRequest(
    @param:JsonAlias("user_id")
    val id: String,
    val password: String,
)

data class LegacySocialLoginRequest(
    @param:JsonAlias("fb_token", "apple_token")
    val token: String,
)

data class LegacyLogoutRequest(
    @param:JsonProperty("registration_id")
    val registrationId: String? = null,
)

data class LegacySendEmailRequest(
    @param:JsonAlias("user_email")
    val email: String,
    @param:JsonProperty("user_id")
    val localId: String? = null,
)

data class LegacyVerifyResetCodeRequest(
    @param:JsonProperty("user_id")
    val localId: String? = null,
    val code: String,
)

data class LegacyResetPasswordRequest(
    @param:JsonProperty("user_id")
    val userId: String,
    val password: String,
    val code: String,
)

data class LegacyMaskedEmailRequest(
    @param:JsonProperty("user_id")
    val userId: String,
)

data class LegacyMaskedEmailResponse(
    val email: String,
)

@RestController
@RequestMapping("/v1/auth", "/auth")
class V1CompatAuthController(
    private val authService: AuthService,
    private val legacyTokenService: LegacyTokenService,
    private val deviceService: DeviceService,
    private val passwordResetService: PasswordResetService,
    private val userRepository: UserRepository,
) {
    @V1Public
    @PostMapping("/register_local")
    fun registerLocal(
        @RequestBody body: LegacyLocalRegisterRequest,
    ): LegacyLoginResponse = authService.registerLocal(body.id, body.password, body.email).toLoginResponse()

    @V1Public
    @PostMapping("/login_local")
    fun loginLocal(
        @RequestBody body: LegacyLocalLoginRequest,
    ): LegacyLoginResponse = authService.loginLocal(body.id, body.password).toLoginResponse()

    @V1Public
    @PostMapping("/login/facebook", "/login_fb")
    fun loginFacebook(
        @RequestBody body: LegacySocialLoginRequest,
    ): LegacyLoginResponse = socialLogin(AuthProvider.FACEBOOK, body.token)

    @V1Public
    @PostMapping("/login/google")
    fun loginGoogle(
        @RequestBody body: LegacySocialLoginRequest,
    ): LegacyLoginResponse = socialLogin(AuthProvider.GOOGLE, body.token)

    @V1Public
    @PostMapping("/login/kakao")
    fun loginKakao(
        @RequestBody body: LegacySocialLoginRequest,
    ): LegacyLoginResponse = socialLogin(AuthProvider.KAKAO, body.token)

    @V1Public
    @PostMapping("/login/apple", "/login_apple")
    fun loginApple(
        @RequestBody body: LegacySocialLoginRequest,
    ): LegacyLoginResponse = socialLogin(AuthProvider.APPLE, body.token)

    @V1Public
    @PostMapping("/id/find")
    fun findId(
        @RequestBody body: LegacySendEmailRequest,
    ): LegacyOkResponse {
        passwordResetService.sendLocalIdToEmail(body.email)
        return LegacyOkResponse()
    }

    @V1Public
    @PostMapping("/password/reset/email/send")
    fun sendResetPasswordCode(
        @RequestBody body: LegacySendEmailRequest,
    ): LegacyOkResponse {
        val email = body.email.trim()
        // /email/check가 준 마스킹 이메일을 그대로 보내는 구버전 앱이면 업데이트를 안내한다.
        // 마스킹해도 그대로인 입력 중 `*`와 `@`가 모두 있는 것만 본다. `@`가 없거나 `@` 앞이 세 글자 이하인 입력은 계정 조회로 넘긴다.
        if (EmailMask.mask(email) == email && '*' in email && '@' in email) {
            throw SnuttException(ErrorType.UPDATE_APP_VERSION)
        }
        // 아이디가 오면 그 계정 이메일과 맞을 때만 보낸다. `@` 없이 앞부분만 입력해도 받는다.
        val target = body.localId?.let { linkedEmailMatching(it, email) } ?: email
        if (!passwordResetService.requestReset(target)) throw SnuttException(ErrorType.USER_NOT_FOUND)
        return LegacyOkResponse()
    }

    @V1Public
    @PostMapping("/password/reset/email/check")
    fun getMaskedEmail(
        @RequestBody body: LegacyMaskedEmailRequest,
    ): LegacyMaskedEmailResponse {
        val email = activeUserByLocalId(body.userId).email ?: throw SnuttException(ErrorType.USER_NOT_FOUND)
        return LegacyMaskedEmailResponse(email = EmailMask.mask(email))
    }

    @V1Public
    @PostMapping("/password/reset/verification/code")
    fun verifyResetPasswordCode(
        @RequestBody body: LegacyVerifyResetCodeRequest,
    ): LegacyOkResponse {
        val localId = body.localId ?: throw SnuttException(ErrorType.INVALID_PARAMETER)
        passwordResetService.verifyResetCode(activeUserByLocalId(localId).id!!, body.code)
        return LegacyOkResponse()
    }

    @V1Public
    @PostMapping("/password/reset")
    fun resetPassword(
        @RequestBody body: LegacyResetPasswordRequest,
    ): LegacyOkResponse {
        passwordResetService.confirmReset(activeUserByLocalId(body.userId).id!!, body.code, body.password)
        return LegacyOkResponse()
    }

    @PostMapping("/logout")
    fun logout(
        @V1CurrentUser user: User,
        @RequestBody(required = false) body: LegacyLogoutRequest?,
    ): LegacyOkResponse {
        val registrationId = body?.registrationId
        if (!registrationId.isNullOrBlank()) {
            deviceService.removeRegistrationId(user.id!!, registrationId)
        }
        return LegacyOkResponse()
    }

    private fun socialLogin(
        provider: AuthProvider,
        token: String,
    ): LegacyLoginResponse = authService.loginSocial(provider, token).toLoginResponse()

    private fun linkedEmailMatching(
        localId: String,
        input: String,
    ): String {
        val linked = activeUserByLocalId(localId).email ?: throw SnuttException(ErrorType.USER_NOT_FOUND)
        val expected = normalizeEmail(if ('@' in input) linked else linked.substringBefore('@'))
        if (normalizeEmail(input) != expected) throw SnuttException(ErrorType.USER_NOT_FOUND)
        return linked
    }

    private fun activeUserByLocalId(localId: String): User =
        userRepository.findByLocalIdAndActiveTrue(localId) ?: throw SnuttException(ErrorType.USER_NOT_FOUND)

    private fun User.toLoginResponse() = LegacyLoginResponse(userId = idV1, token = legacyTokenService.issue(this))
}

package com.wafflestudio.snutt.api.auth

import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.core.domain.auth.service.AccessTokenService
import com.wafflestudio.snutt.core.domain.auth.service.RefreshConfirmer
import com.wafflestudio.snutt.core.domain.user.service.UserService
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.stereotype.Component
import org.springframework.web.method.HandlerMethod
import org.springframework.web.servlet.HandlerInterceptor

@Component
class UserAuthInterceptor(
    private val accessTokenService: AccessTokenService,
    private val userService: UserService,
    private val refreshConfirmer: RefreshConfirmer,
) : HandlerInterceptor {
    companion object {
        const val USER_ID_ATTRIBUTE = "userId"
    }

    override fun preHandle(
        request: HttpServletRequest,
        response: HttpServletResponse,
        handler: Any,
    ): Boolean {
        if (handler !is HandlerMethod) return true
        if (handler.has(Public::class.java)) return true

        val authorization =
            request.getHeader("Authorization") ?: throw SnuttException(ErrorType.MISSING_ACCESS_TOKEN)
        val token =
            authorization.removePrefix("Bearer ").takeIf { it != authorization }
                ?: throw SnuttException(ErrorType.MISSING_ACCESS_TOKEN)

        val payload = accessTokenService.verify(token)
        val adminOnly = handler.has(AdminOnly::class.java)
        val emailVerifiedRequired = handler.has(EmailVerifiedRequired::class.java)
        if (adminOnly || emailVerifiedRequired) {
            val user =
                userService.findActive(payload.userId)?.takeIf { it.tokenVersion == payload.tokenVersion }
                    ?: throw SnuttException(ErrorType.INVALID_ACCESS_TOKEN)
            if (adminOnly && !user.isAdmin) throw SnuttException(ErrorType.USER_NOT_ADMIN)
            if (emailVerifiedRequired && !user.isEmailVerified) throw SnuttException(ErrorType.EMAIL_NOT_VERIFIED)
        }

        payload.refreshReceipt?.let(refreshConfirmer::confirm)
        request.setAttribute(USER_ID_ATTRIBUTE, payload.userId)
        return true
    }

    private fun HandlerMethod.has(annotation: Class<out Annotation>) =
        hasMethodAnnotation(annotation) || beanType.isAnnotationPresent(annotation)
}

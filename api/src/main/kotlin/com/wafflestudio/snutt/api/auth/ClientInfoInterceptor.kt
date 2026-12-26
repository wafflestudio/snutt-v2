package com.wafflestudio.snutt.api.auth

import com.wafflestudio.snutt.core.common.client.CLIENT_INFO_ATTRIBUTE
import com.wafflestudio.snutt.core.common.client.OsType
import com.wafflestudio.snutt.core.common.client.clientInfoOf
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.stereotype.Component
import org.springframework.web.servlet.HandlerInterceptor

@Component
class ClientInfoInterceptor : HandlerInterceptor {
    companion object {
        const val OS_TYPE_HEADER = "x-os-type"
    }

    override fun preHandle(
        request: HttpServletRequest,
        response: HttpServletResponse,
        handler: Any,
    ): Boolean {
        val osType = OsType.from(request.getHeader(OS_TYPE_HEADER)) ?: OsType.UNKNOWN
        request.setAttribute(CLIENT_INFO_ATTRIBUTE, clientInfoOf(request::getHeader, osType))
        return true
    }
}

package com.wafflestudio.snutt.api.error

import com.wafflestudio.snutt.api.auth.UserAuthInterceptor
import com.wafflestudio.snutt.core.common.client.Language
import com.wafflestudio.snutt.core.common.client.LocalizedMessage
import com.wafflestudio.snutt.core.common.client.languageOf
import com.wafflestudio.snutt.core.common.error.ErrorType
import com.wafflestudio.snutt.core.common.error.SnuttException
import com.wafflestudio.snutt.core.common.error.UpstreamException
import com.wafflestudio.snutt.v1compat.config.V1CompatConfig
import com.wafflestudio.snutt.v1compat.error.V1ErrorResponse
import com.wafflestudio.snutt.v1compat.error.toV1ErrorResponse
import jakarta.servlet.http.HttpServletRequest
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.ErrorResponse
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import org.springframework.web.servlet.HandlerMapping
import java.net.URI

val ErrorType.problemType: URI
    get() = URI.create("/problems/${name.lowercase().replace('_', '-')}")

@RestControllerAdvice
class SnuttExceptionHandler {
    private val log = LoggerFactory.getLogger(javaClass)

    @ExceptionHandler(SnuttException::class)
    fun handleSnuttException(
        e: SnuttException,
        request: HttpServletRequest,
    ): Any {
        if (e is UpstreamException) logUpstreamFailure(e, request)
        val language = request.language
        if (V1CompatConfig.matches(request.servletPath)) return e.error.toV1ErrorResponse(language, e.displayMessage(language))
        return errorResponse(e, e.error, language, e.displayMessage(language))
    }

    private fun logUpstreamFailure(
        e: UpstreamException,
        request: HttpServletRequest,
    ) {
        val userId = request.getAttribute(UserAuthInterceptor.USER_ID_ATTRIBUTE) as? Long
        val path = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE)?.toString() ?: request.requestURI
        log.error(
            "upstream failure: {} {} provider={} -> {} userId={} query={}",
            request.method,
            path,
            e.provider,
            e.error.httpStatus.value(),
            userId,
            request.queryString,
            e,
        )
    }

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun handleValidationException(
        e: MethodArgumentNotValidException,
        request: HttpServletRequest,
    ): ErrorResponse =
        errorResponse(e, ErrorType.INVALID_REQUEST_BODY, request.language).apply {
            body.setProperty(
                "errors",
                e.bindingResult.fieldErrors.map {
                    mapOf(
                        "detail" to it.defaultMessage.orEmpty(),
                        "field" to it.field,
                    )
                },
            )
        }

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun handleUnreadableBody(
        e: HttpMessageNotReadableException,
        request: HttpServletRequest,
    ): ErrorResponse = errorResponse(e, ErrorType.INVALID_REQUEST_BODY, request.language)

    @ExceptionHandler(MethodArgumentTypeMismatchException::class, MissingServletRequestParameterException::class)
    fun handleInvalidParameter(
        e: Exception,
        request: HttpServletRequest,
    ): ErrorResponse = errorResponse(e, ErrorType.INVALID_PARAMETER, request.language)

    @ExceptionHandler(Exception::class)
    fun handleUnexpectedException(
        e: Exception,
        request: HttpServletRequest,
    ): Any {
        val error = e as? ErrorResponse
        val status = error?.statusCode ?: HttpStatus.INTERNAL_SERVER_ERROR
        if (status.is5xxServerError) log.error("unhandled exception", e)
        val language = request.language
        val message = INTERNAL_ERROR_MESSAGE.of(language)
        if (!V1CompatConfig.matches(request.servletPath)) return error ?: ErrorResponse.create(e, status, message)
        return ResponseEntity
            .status(status)
            .headers(error?.headers)
            .contentType(MediaType.APPLICATION_JSON)
            .body(
                V1ErrorResponse(
                    errcode = 0,
                    title = V1_ERROR_TITLE.of(language),
                    message = error?.body?.title ?: "API 호출에 실패하였습니다",
                    displayMessage = message,
                ),
            )
    }

    private fun errorResponse(
        e: Exception,
        error: ErrorType,
        language: Language,
        detail: String = error.displayMessage.of(language),
    ): ErrorResponse =
        ErrorResponse
            .builder(e, error.httpStatus, detail)
            .type(error.problemType)
            .title(error.title.of(language))
            .build()

    companion object {
        private val V1_ERROR_TITLE = LocalizedMessage(ko = "요청 실패", en = "Request failed")
        private val INTERNAL_ERROR_MESSAGE =
            LocalizedMessage(ko = "서버에 문제가 있으니, 잠시 후 다시 시도해주세요", en = "Something went wrong on our end. Please try again in a moment")
    }
}

private val HttpServletRequest.language: Language
    get() = languageOf(this::getHeader)

package com.wafflestudio.snutt.v1compat.config

import com.wafflestudio.snutt.core.domain.user.model.User
import com.wafflestudio.snutt.v1compat.auth.V1ApiKeyInterceptor
import com.wafflestudio.snutt.v1compat.auth.V1CurrentUser
import com.wafflestudio.snutt.v1compat.auth.V1UserAuthInterceptor
import com.wafflestudio.snutt.v1compat.error.V1PathExceptionResolver
import org.springframework.context.annotation.Configuration
import org.springframework.core.MethodParameter
import org.springframework.stereotype.Component
import org.springframework.web.bind.support.WebDataBinderFactory
import org.springframework.web.context.request.NativeWebRequest
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.method.support.ModelAndViewContainer
import org.springframework.web.servlet.HandlerExceptionResolver
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import tools.jackson.databind.json.JsonMapper

@Configuration
class V1CompatConfig(
    private val apiKeyInterceptor: V1ApiKeyInterceptor,
    private val userAuthInterceptor: V1UserAuthInterceptor,
    private val currentUserArgumentResolver: V1CurrentUserArgumentResolver,
    private val jsonMapper: JsonMapper,
) : WebMvcConfigurer {
    override fun addInterceptors(registry: InterceptorRegistry) {
        registry.addInterceptor(apiKeyInterceptor).addPathPatterns(*PATH_PATTERNS).order(1)
        registry.addInterceptor(userAuthInterceptor).addPathPatterns(*PATH_PATTERNS).order(2)
    }

    override fun addArgumentResolvers(resolvers: MutableList<HandlerMethodArgumentResolver>) {
        resolvers.add(currentUserArgumentResolver)
    }

    // 빈으로 등록하면 DispatcherServlet이 composite와 별도로 한 번 더 찾으므로 여기서만 만든다.
    override fun extendHandlerExceptionResolvers(resolvers: MutableList<HandlerExceptionResolver>) {
        resolvers.add(0, V1PathExceptionResolver(jsonMapper, PATH_PATTERNS.toList()))
    }

    companion object {
        // v1은 모든 컨트롤러를 /v1 없는 경로에도 매핑했고, iOS 3.11.0 등 구앱이 그 경로를 부른다.
        private val UNPREFIXED_ROOTS =
            listOf(
                "admin",
                "auth",
                "bookmarks",
                "buildings",
                "configs",
                "course_books",
                "diary",
                "ev",
                "ev-service",
                "feedback",
                "friends",
                "notification",
                "popups",
                "push",
                "search_query",
                "semesters",
                "tables",
                "tags",
                "themes",
                "user",
                "users",
                "vacancy-notifications",
            )
        val PATH_PATTERNS = arrayOf("/v1/**") + UNPREFIXED_ROOTS.map { "/$it/**" }
    }
}

@Component
class V1CurrentUserArgumentResolver : HandlerMethodArgumentResolver {
    override fun supportsParameter(parameter: MethodParameter): Boolean =
        parameter.hasParameterAnnotation(V1CurrentUser::class.java) && parameter.parameterType == User::class.java

    override fun resolveArgument(
        parameter: MethodParameter,
        mavContainer: ModelAndViewContainer?,
        webRequest: NativeWebRequest,
        binderFactory: WebDataBinderFactory?,
    ): Any? = webRequest.getAttribute(V1UserAuthInterceptor.USER_ATTRIBUTE, NativeWebRequest.SCOPE_REQUEST)
}

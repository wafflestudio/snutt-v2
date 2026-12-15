package com.wafflestudio.snutt.api.config

import com.wafflestudio.snutt.api.auth.CurrentUserArgumentResolver
import com.wafflestudio.snutt.api.auth.PlatformKeyInterceptor
import com.wafflestudio.snutt.api.auth.UserAuthInterceptor
import com.wafflestudio.snutt.core.common.client.CurrentClientArgumentResolver
import com.wafflestudio.snutt.core.common.enums.Semester
import org.springframework.context.annotation.Configuration
import org.springframework.core.convert.converter.Converter
import org.springframework.format.FormatterRegistry
import org.springframework.http.MediaType
import org.springframework.http.ProblemDetail
import org.springframework.http.converter.HttpMessageConverters
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import tools.jackson.databind.json.JsonMapper

@Configuration
class WebConfig(
    private val platformKeyInterceptor: PlatformKeyInterceptor,
    private val userAuthInterceptor: UserAuthInterceptor,
    private val currentUserArgumentResolver: CurrentUserArgumentResolver,
    private val jsonMapper: JsonMapper,
) : WebMvcConfigurer {
    override fun addInterceptors(registry: InterceptorRegistry) {
        registry
            .addInterceptor(platformKeyInterceptor)
            .addPathPatterns("/v2/**")
            .excludePathPatterns("/v2/static/member", "/v2/static/privacy-policy", "/v2/static/terms-of-service")
            .order(1)
        registry
            .addInterceptor(userAuthInterceptor)
            .addPathPatterns("/v2/**")
            .order(2)
    }

    override fun addArgumentResolvers(resolvers: MutableList<HandlerMethodArgumentResolver>) {
        resolvers.add(currentUserArgumentResolver)
        resolvers.add(CurrentClientArgumentResolver)
    }

    override fun configureMessageConverters(builder: HttpMessageConverters.ServerBuilder) {
        builder.withJsonConverter(JsonOnlyResponseConverter(jsonMapper))
    }

    override fun addFormatters(registry: FormatterRegistry) {
        registry.addConverter(SemesterConverter)
    }

    // 기본 Jackson 컨버터는 application/*+json도 응답 타입 후보로 내놓아서, Accept가 "application/problem+json, application/json"이면
    // 성공 응답도 problem+json으로 나간다. 일반 응답 후보는 application/json 하나로 두고, ProblemDetail은 기존대로 problem+json을 쓴다.
    // 요청 본문 읽기와 produces를 직접 지정한 경로(canRead/canWrite)는 기존 지원 타입을 그대로 쓴다.
    private class JsonOnlyResponseConverter(
        jsonMapper: JsonMapper,
    ) : JacksonJsonHttpMessageConverter(jsonMapper) {
        override fun getSupportedMediaTypes(clazz: Class<*>): List<MediaType> =
            if (ProblemDetail::class.java.isAssignableFrom(clazz)) {
                super.getSupportedMediaTypes(clazz)
            } else {
                listOf(MediaType.APPLICATION_JSON)
            }
    }

    private object SemesterConverter : Converter<String, Semester> {
        override fun convert(source: String): Semester = Semester.fromValue(source.toInt())
    }
}

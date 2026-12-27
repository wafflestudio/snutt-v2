package com.wafflestudio.snutt.api.auth

import org.springframework.web.method.HandlerMethod

@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
annotation class Public

internal fun HandlerMethod.hasAnnotation(annotation: Class<out Annotation>): Boolean =
    hasMethodAnnotation(annotation) || beanType.isAnnotationPresent(annotation)

@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
annotation class AdminOnly

@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.RUNTIME)
annotation class CurrentUserId

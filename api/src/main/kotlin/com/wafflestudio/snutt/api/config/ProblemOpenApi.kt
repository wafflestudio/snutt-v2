package com.wafflestudio.snutt.api.config

import com.wafflestudio.snutt.api.error.problemType
import com.wafflestudio.snutt.core.common.error.ErrorType
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.media.ArraySchema
import io.swagger.v3.oas.models.media.Content
import io.swagger.v3.oas.models.media.IntegerSchema
import io.swagger.v3.oas.models.media.MediaType
import io.swagger.v3.oas.models.media.ObjectSchema
import io.swagger.v3.oas.models.media.Schema
import io.swagger.v3.oas.models.media.StringSchema
import io.swagger.v3.oas.models.responses.ApiResponse
import org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON_VALUE

private const val PROBLEM_TYPE = "ProblemType"
private const val PROBLEM_DETAILS = "ProblemDetails"

internal fun OpenAPI.addProblemDetailsResponses() {
    components
        .addSchemas(PROBLEM_TYPE, problemTypeSchema())
        .addSchemas(PROBLEM_DETAILS, problemDetailsSchema())
        .addResponses(PROBLEM_DETAILS, problemDetailsResponse())

    paths.values.flatMap { it.readOperations() }.forEach { operation ->
        operation.responses.putIfAbsent("4XX", ApiResponse().`$ref`(PROBLEM_DETAILS))
        operation.responses.putIfAbsent("5XX", ApiResponse().`$ref`(PROBLEM_DETAILS))
    }
}

// Open enum: https://swiftpackageindex.com/apple/swift-openapi-generator/documentation/swift-openapi-generator/useful-openapi-patterns
private fun problemTypeSchema(): Schema<*> =
    Schema<String>().anyOf(
        listOf(
            StringSchema()._enum(ErrorType.entries.map { it.problemType.toString() }),
            StringSchema(),
        ),
    )

// RFC 9457 Problem Details: https://www.rfc-editor.org/rfc/rfc9457.html#section-3.1
private fun problemDetailsSchema(): Schema<*> =
    ObjectSchema()
        .addProperty("type", Schema<String>().`$ref`(PROBLEM_TYPE))
        .addProperty("title", StringSchema())
        .addProperty("status", IntegerSchema())
        .addProperty("detail", StringSchema())
        .addProperty("instance", StringSchema())
        .addProperty("errors", ArraySchema().items(fieldErrorSchema()))

private fun fieldErrorSchema(): Schema<*> =
    ObjectSchema()
        .addProperty("field", StringSchema())
        .addProperty("detail", StringSchema())
        .required(listOf("field", "detail"))

private fun problemDetailsResponse(): ApiResponse =
    ApiResponse()
        .description("Problem details")
        .content(Content().addMediaType(APPLICATION_PROBLEM_JSON_VALUE, MediaType().schema(Schema<Any>().`$ref`(PROBLEM_DETAILS))))

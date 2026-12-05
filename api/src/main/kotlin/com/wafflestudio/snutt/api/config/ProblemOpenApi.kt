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

internal fun OpenAPI.documentProblemResponses() {
    val problemType = StringSchema().apply { setEnum(listOf("about:blank") + ErrorType.entries.map { it.problemType.toString() }) }
    val validationError =
        ObjectSchema()
            .addProperty("field", StringSchema())
            .addProperty("detail", StringSchema())
            .required(listOf("field", "detail"))
    val problemDetails =
        ObjectSchema()
            .addProperty("type", Schema<String>().`$ref`("#/components/schemas/ProblemType"))
            .addProperty("title", StringSchema())
            .addProperty("status", IntegerSchema())
            .addProperty("detail", StringSchema())
            .addProperty("instance", StringSchema())
            .addProperty("errors", ArraySchema().items(validationError))
    val problemContent = MediaType().schema(Schema<Any>().`$ref`("#/components/schemas/ProblemDetails"))
    val problemResponse =
        ApiResponse()
            .description("Problem details")
            .content(Content().addMediaType(APPLICATION_PROBLEM_JSON_VALUE, problemContent))

    components
        .addSchemas("ProblemType", problemType)
        .addSchemas("ProblemDetails", problemDetails)
        .addResponses("ProblemDetails", problemResponse)

    paths.values.flatMap { it.readOperations() }.forEach { operation ->
        operation.responses.putIfAbsent("4XX", ApiResponse().`$ref`("#/components/responses/ProblemDetails"))
        operation.responses.putIfAbsent("5XX", ApiResponse().`$ref`("#/components/responses/ProblemDetails"))
    }
}

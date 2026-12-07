package com.geekchat.server.common.presentation.web

import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.validation.BindingResult
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.context.request.WebRequest
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler
import org.springframework.web.ErrorResponse as SpringErrorResponse

/**
 * Spring MVC's own request errors (validation, unreadable body, missing parameter, unknown route, 405, 415, ...)
 * answered in the REST error contract `{ statusCode, message, error }` instead of a ProblemDetail.
 *
 * Answering here keeps the response inside the original request. Left to the servlet container, these errors
 * are forwarded to `/error`, a separate dispatch with its own security pass.
 */
@RestControllerAdvice
class RestExceptionHandler : ResponseEntityExceptionHandler() {

    override fun handleExceptionInternal(
        ex: Exception,
        body: Any?,
        headers: HttpHeaders,
        statusCode: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any>? {
        val reason = HttpStatus.resolve(statusCode.value())?.reasonPhrase
        val detail = (body as? ProblemDetail)?.detail ?: (ex as? SpringErrorResponse)?.body?.detail
        // Field names and constraint messages only: never the rejected value, which can be a password.
        val fieldErrors = (ex as? BindingResult)?.fieldErrors
            ?.sortedBy { it.field }
            ?.joinToString(", ") { "${it.field}: ${it.defaultMessage ?: "invalid"}" }
        val message = fieldErrors?.ifEmpty { null } ?: detail ?: reason ?: statusCode.toString()

        return super.handleExceptionInternal(
            ex, ErrorResponse(statusCode.value(), message, reason), headers, statusCode, request,
        )
    }
}

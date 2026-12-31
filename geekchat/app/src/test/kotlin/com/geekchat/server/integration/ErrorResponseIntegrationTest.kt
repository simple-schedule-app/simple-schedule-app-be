package com.geekchat.server.integration

import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.ApplicationContext
import org.springframework.context.annotation.Import
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.userdetails.UserDetailsService
import org.springframework.test.context.ActiveProfiles
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

/**
 * Error statuses as a real client sees them. This runs on a real port on purpose: MockMvc never performs the
 * servlet container's forward to `/error`, and that forward is where Spring Security turned 400/404/403/500
 * into an empty 401 in production (2026-10-25, `POST /auth/login {}` and `GET /auth/dev-login`).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test", "dev")
@Import(ErrorResponseIntegrationTest.TestErrorController::class)
class ErrorResponseIntegrationTest {

    @LocalServerPort
    var port: Int = 0

    @Autowired lateinit var objectMapper: ObjectMapper
    @Autowired lateinit var applicationContext: ApplicationContext

    @RestController
    class TestErrorController {
        @GetMapping("/test/error-response/boom")
        fun boom(): Map<String, String> = throw IllegalStateException("internal-detail-7f3a")

        @GetMapping("/test/error-response/admin-only")
        @PreAuthorize("hasRole('ADMIN')")
        fun adminOnly(): Map<String, String> = mapOf("ok" to "admin")

        @PostMapping("/test/error-response/form")
        fun form(@Valid @RequestBody form: Form): Map<String, String> = mapOf("ok" to form.username)
    }

    data class Form(
        @field:NotBlank @field:Pattern(regexp = "^[a-z]*$") val username: String = "",
        @field:NotBlank @field:Size(max = 8) val password: String = "",
    )

    private val http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()

    private fun send(method: String, path: String, json: String? = null, token: String? = null): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI.create("http://localhost:$port$path"))
        if (json != null) request.header("Content-Type", "application/json")
        if (token != null) request.header("Authorization", "Bearer $token")
        val body = json?.let { HttpRequest.BodyPublishers.ofString(it) } ?: HttpRequest.BodyPublishers.noBody()
        return http.send(request.method(method, body).build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun userToken(name: String): String =
        objectMapper.readTree(send("GET", "/auth/dev-login?name=$name&admin=false").body()).get("accessToken").asText()

    private fun assertContractBody(response: HttpResponse<String>, status: Int, error: String): String {
        assertEquals(status, response.statusCode(), "body=${response.body()}")
        val body = objectMapper.readTree(response.body())
        assertEquals(status, body.get("statusCode").asInt())
        assertEquals(error, body.get("error").asText())
        val message = body.get("message").asText()
        assertTrue(message.isNotBlank(), "message should not be blank")
        return message
    }

    @Test
    fun `an empty body returns 400 in the error contract naming both fields`() {
        val message = assertContractBody(
            send("POST", "/test/error-response/form", json = "{}", token = userToken("EmptyBody")), 400, "Bad Request",
        )

        assertTrue("username" in message && "password" in message, "message=$message")
    }

    @Test
    fun `validation message names the fields but never echoes the rejected values`() {
        val response = send(
            "POST", "/test/error-response/form",
            json = """{"username":"Bad Name!","password":"far-too-long-7f3a"}""",
            token = userToken("BadFields"),
        )

        val message = assertContractBody(response, 400, "Bad Request")
        assertTrue("username" in message && "password" in message, "message=$message")
        assertFalse("Bad Name!" in response.body() || "far-too-long-7f3a" in response.body(), "body=${response.body()}")
    }

    @Test
    fun `unreadable json and a missing parameter return 400 in the error contract`() {
        assertContractBody(send("PATCH", "/api/users/me/nickname", json = "{", token = userToken("BadJson")), 400, "Bad Request")
        assertContractBody(send("GET", "/api/users/search", token = userToken("SearchUser")), 400, "Bad Request")
    }

    @Test
    fun `unknown route under auth returns 404 in the error contract`() {
        assertContractBody(send("GET", "/auth/does-not-exist"), 404, "Not Found")
    }

    @Test
    fun `wrong method returns 405 in the error contract`() {
        assertContractBody(send("GET", "/api/users/me/nickname", token = userToken("BadMethod")), 405, "Method Not Allowed")
    }

    @Test
    fun `protected route without a token still returns 401`() {
        assertEquals(401, send("GET", "/auth/me").statusCode())
    }

    @Test
    fun `unhandled exception returns 500 instead of 401`() {
        val response = send("GET", "/test/error-response/boom", token = userToken("BoomUser"))

        assertEquals(500, response.statusCode(), "body=${response.body()}")
        // The ERROR dispatch is now permitted, so its body must still hide the exception's own text.
        assertFalse(response.body().contains("internal-detail-7f3a"), "body=${response.body()}")
    }

    @Test
    fun `normal user on an admin-only route gets 403 instead of 401`() {
        val response = send("GET", "/test/error-response/admin-only", token = userToken("NotAdmin"))

        assertEquals(403, response.statusCode(), "body=${response.body()}")
    }

    @Test
    fun `no in-memory user store is created`() {
        // Nobody logs in here; Boot's fallback in-memory user only logged a generated password.
        assertTrue(applicationContext.getBeanNamesForType(UserDetailsService::class.java).isEmpty())
    }
}

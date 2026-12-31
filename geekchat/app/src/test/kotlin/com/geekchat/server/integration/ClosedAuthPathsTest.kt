package com.geekchat.server.integration

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.request
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
import tools.jackson.databind.ObjectMapper

/** Chat has no accounts of its own any more: SSA signs members up, logs them in and issues the tokens (S5). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test", "dev")
class ClosedAuthPathsTest {

    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var json: ObjectMapper
    @Autowired lateinit var requestMappingHandlerMapping: RequestMappingHandlerMapping

    @ParameterizedTest
    @CsvSource(
        "POST, /auth/signup",
        "POST, /auth/login",
        "POST, /auth/refresh",
        "POST, /auth/logout",
        "POST, /auth/withdraw",
        "GET, /auth/google",
        "GET, /auth/naver",
        "GET, /auth/callback",
        "POST, /auth/link-provider",
        "POST, /auth/oauth/complete-signup",
    )
    fun `is gone, with a token or without`(method: String, path: String) {
        val token = json.readTree(mockMvc.get("/auth/dev-login?name=Closed").andReturn().response.contentAsString).get("accessToken").asText()

        listOf(null, token).forEach { sent ->
            mockMvc.request(HttpMethod.valueOf(method), path) {
                sent?.let { header("Authorization", "Bearer $it") }
                contentType = MediaType.APPLICATION_JSON
                content = """{"username":"someone","password":"passw0rd","nickname":"Someone","refreshToken":"x"}"""
            }.andExpect { status { isNotFound() } }
        }
    }

    // Everything under /auth is open unless SecurityConfig names it, so a new path there has to be a decision.
    @Test
    fun `nothing but auth me is left under auth`() {
        val paths = requestMappingHandlerMapping.handlerMethods.keys.flatMap { it.patternValues }.filter { it.startsWith("/auth") }

        assertEquals(setOf("/auth/me", "/auth/dev-login"), paths.toSet()) // the second is the tests' own (support/TestLogin.kt)
    }
}

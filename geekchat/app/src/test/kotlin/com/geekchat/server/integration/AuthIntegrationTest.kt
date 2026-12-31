package com.geekchat.server.integration

import tools.jackson.databind.ObjectMapper
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test", "dev")
class AuthIntegrationTest {

    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var objectMapper: ObjectMapper

    @Test
    fun `auth me returns user info with valid token`() {
        val loginResult = mockMvc.get("/auth/dev-login?name=MeUser")
            .andReturn().response.contentAsString
        val token = objectMapper.readTree(loginResult).get("accessToken").asText()

        mockMvc.get("/auth/me") {
            header("Authorization", "Bearer $token")
        }.andExpect {
            status { isOk() }
            jsonPath("$.nickname") { value("MeUser") }
            jsonPath("$.id") { isNotEmpty() }
        }
    }

    @Test
    fun `auth me returns 401 without token`() {
        mockMvc.get("/auth/me")
            .andExpect {
                status { isUnauthorized() }
            }
    }
}

package com.geekchat.server.integration

import com.geekchat.server.user.domain.model.User
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import tools.jackson.databind.ObjectMapper
import java.util.UUID

/**
 * Withdrawal goes through against the real schema. It failed for every user in production (2026-10-25): the
 * anonymized nickname `deleted_user_<8 hex>` has 21 characters and the nickname column is varchar(20).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test", "dev")
class WithdrawIntegrationTest {

    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var objectMapper: ObjectMapper

    @Test
    fun `withdraw succeeds and anonymizes the account`() {
        val token = objectMapper.readTree(mockMvc.get("/auth/dev-login?name=Leaving").andReturn().response.contentAsString)
            .get("accessToken").asText()

        mockMvc.post("/auth/withdraw") { header("Authorization", "Bearer $token") }
            .andExpect {
                status { isOk() }
                jsonPath("$.success") { value(true) }
            }
    }

    @Test
    fun `the anonymized nickname fits the 20-character nickname column`() {
        val nickname = User(id = UUID.randomUUID().toString(), nickname = "Alice").anonymize().nickname

        assertTrue(nickname.startsWith("deleted_user_") && nickname.length <= 20, "nickname=$nickname (${nickname.length})")
    }
}

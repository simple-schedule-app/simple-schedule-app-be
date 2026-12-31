package com.geekchat.server.integration

import com.geekchat.server.user.domain.model.User
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * Withdrawal failed for every user in production (2026-10-25): the anonymized nickname `deleted_user_<8 hex>` has 21
 * characters and the nickname column is varchar(20). Chat's own way to withdraw is closed; SSA's will need this again.
 */
class WithdrawIntegrationTest {

    @Test
    fun `the anonymized nickname fits the 20-character nickname column`() {
        val nickname = User(id = UUID.randomUUID().toString(), nickname = "Alice").anonymize().nickname

        assertTrue(nickname.startsWith("deleted_user_") && nickname.length <= 20, "nickname=$nickname (${nickname.length})")
    }
}

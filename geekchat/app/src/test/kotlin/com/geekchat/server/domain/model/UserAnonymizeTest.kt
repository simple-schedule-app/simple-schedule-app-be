package com.geekchat.server.domain.model

import com.geekchat.server.user.domain.model.User
import com.geekchat.server.user.domain.model.UserStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

class UserAnonymizeTest {

    @Test
    fun `nothing that tells who the user was is left`() {
        val user = User(
            id = "1a2b3c4d-0000-0000-0000-000000000000", nickname = "Alice", username = "alice", email = "alice@example.com",
            profileImageUrl = "https://example.com/alice.png", passwordHash = "hash", accountId = 7,
        )

        val left = user.anonymize()

        assertEquals("deleted_user_1a2b3c4", left.nickname)
        assertEquals(listOf(null, null, null, null), listOf(left.username, left.email, left.profileImageUrl, left.passwordHash))
        assertEquals(UserStatus.WITHDRAWN, left.status)
        assertFalse(left.isActive())
        // Kept, so that the account's next token finds the withdrawn user and is refused instead of making a new one.
        assertEquals(user.id to user.accountId, left.id to left.accountId)
    }
}

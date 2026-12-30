package com.geekchat.server.integration

import com.geekchat.server.common.error.ChatError
import com.geekchat.server.common.error.Either
import com.geekchat.server.user.application.service.UserService
import com.geekchat.server.user.domain.model.User
import com.geekchat.server.user.domain.model.UserStatus
import com.geekchat.server.user.domain.repository.UserRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * Changing the chat username while something else changes the same user, or takes the same username. Runs on PostgreSQL
 * as production does: who waits for whom, and what the unique constraint answers, is what is tested.
 */
@SpringBootTest
@Testcontainers
class ChatUsernameChangeTest {

    companion object {
        @Container
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:16-alpine")

        @DynamicPropertySource
        @JvmStatic
        fun production(registry: DynamicPropertyRegistry) = registry.useAsProduction(postgres)

        @BeforeAll
        @JvmStatic
        fun emptySchema() {
            postgres.execute("CREATE SCHEMA geekchat")
        }
    }

    @Autowired lateinit var userService: UserService
    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var transaction: TransactionTemplate

    private val suffix = UUID.randomUUID().toString().take(8)

    private fun newUser(username: String? = null): User =
        users.save(User(id = UUID.randomUUID().toString(), nickname = "Before", username = username))

    /** Starts [change] while [first] is done but not committed, and returns its result once both are over. */
    private fun <T> during(first: () -> Unit, change: () -> T): T = transaction.execute {
        first()
        CompletableFuture.supplyAsync(change).also { postgres.awaitWaitingForLock() }
    }!!.get(30, TimeUnit.SECONDS)

    @Test
    fun `a name changed meanwhile is kept`() {
        val user = newUser()

        val result = during(
            first = { jdbc.update("UPDATE geekchat.users SET nickname = 'After' WHERE id = ?", user.id) },
            change = { userService.setUsername(user.id, "new_$suffix") },
        )

        assertTrue(result.isRight, "$result")
        val stored = users.findById(user.id)!!
        assertEquals("new_$suffix", stored.username)
        assertEquals("After", stored.nickname)
    }

    @Test
    fun `a user who withdrew meanwhile stays withdrawn`() {
        val user = newUser("old_$suffix")

        val result = during(
            first = { jdbc.update("UPDATE geekchat.users SET status = 'WITHDRAWN', username = NULL WHERE id = ?", user.id) },
            change = { userService.setUsername(user.id, "new_$suffix") },
        )

        assertEquals(Either.Left(ChatError.AccountWithdrawn()), result)
        val stored = users.findById(user.id)!!
        assertEquals(UserStatus.WITHDRAWN, stored.status)
        assertNull(stored.username)
    }

    @Test
    fun `of two users who want the same username at once, the second is told it is taken`() {
        val first = newUser()
        val second = newUser()

        val result = during(
            first = { jdbc.update("UPDATE geekchat.users SET username = ? WHERE id = ?", "same_$suffix", first.id) },
            change = { userService.setUsername(second.id, "same_$suffix") },
        )

        assertEquals(Either.Left(ChatError.UsernameAlreadyTaken("same_$suffix")), result)
        assertNull(users.findById(second.id)!!.username)
    }

    // SSA_DB_SCHEMA is not set here, as in local development.
    @Test
    fun `without the schema setting, SSA's login ids are not looked at`() {
        postgres.execute("CREATE SCHEMA ssa", "CREATE TABLE ssa.account (id bigint, username text)")
        jdbc.update("INSERT INTO ssa.account VALUES (1, ?)", "login_$suffix")

        assertTrue(userService.setUsername(newUser().id, "login_$suffix").isRight)
    }

    @Test
    fun `the username one already has is not written again`() {
        val user = newUser("mine_$suffix")
        val before = users.findById(user.id)

        assertTrue(userService.setUsername(user.id, "mine_$suffix").isRight)

        assertEquals(before, users.findById(user.id))
    }
}

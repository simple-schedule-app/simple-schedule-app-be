package com.geekchat.server.integration

import com.geekchat.server.chat.application.service.MessageService
import com.geekchat.server.room.application.service.ChatRoomService
import com.geekchat.server.user.domain.model.User
import com.geekchat.server.user.domain.repository.UserRepository
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.util.UUID

/**
 * When the database refuses a row, the log says why but not what was in it: message bodies are never logged, and a
 * row also holds nicknames, emails and password hashes.
 *
 * Runs on PostgreSQL with no profile, as production does, so that the datasource settings of application.yml are
 * the ones under test (the test profile replaces the database with H2, whose messages differ).
 */
@SpringBootTest
@Testcontainers
@ExtendWith(OutputCaptureExtension::class)
class DbErrorLogPrivacyTest {

    companion object {
        @Container
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:16-alpine")

        @DynamicPropertySource
        @JvmStatic
        fun production(registry: DynamicPropertyRegistry) {
            registry.add("DB_HOST") { postgres.host }
            registry.add("DB_PORT") { postgres.firstMappedPort }
            registry.add("DB_NAME") { postgres.databaseName }
            registry.add("DB_USERNAME") { postgres.username }
            registry.add("DB_PASSWORD") { postgres.password }
            registry.add("DB_SSLMODE") { "disable" }
            registry.add("DB_SCHEMA") { "public" }
            registry.add("JWT_SECRET") { "test-only-secret-with-at-least-32-characters" }
            registry.add("spring.jpa.hibernate.ddl-auto") { "create" }
        }
    }

    @Autowired lateinit var messageService: MessageService
    @Autowired lateinit var chatRoomService: ChatRoomService
    @Autowired lateinit var userRepository: UserRepository

    private fun user(nickname: String = "Someone", username: String? = null, email: String? = null, passwordHash: String? = null) =
        User(id = UUID.randomUUID().toString(), nickname = nickname, username = username, email = email, passwordHash = passwordHash)

    /** Runs [save], which the database refuses, and returns everything that was or could be logged about it. */
    private fun CapturedOutput.refused(save: () -> Unit): String {
        val before = all.length
        val error = assertThrows<DataIntegrityViolationException> { save() }
        val logged = all.substring(before)
        assertTrue(logged.contains("SQLState"), "the refusal was not logged, so there is nothing to check:\n$logged")
        return logged + error.stackTraceToString()
    }

    private fun assertHidden(log: String, vararg values: String) =
        values.forEach { assertFalse(log.contains(it), "'$it' is in the log:\n${log.take(3_000)}") }

    @Test
    fun `a message the database refuses is not logged`(output: CapturedOutput) {
        val alice = userRepository.save(user()).id
        val bob = userRepository.save(user()).id
        val roomId = chatRoomService.createRoom(alice, listOf(bob), name = null).getOrNull()!!.room.id

        val log = output.refused {
            messageService.sendMessage(roomId, alice, "private words \u0000", UUID.randomUUID().toString())
        }

        assertHidden(log, "private words")
        assertTrue(log.contains("invalid byte sequence"), "the cause is missing:\n${log.take(3_000)}")
    }

    @Test
    fun `a room name the database refuses is not logged`(output: CapturedOutput) {
        val alice = userRepository.save(user()).id
        val bob = userRepository.save(user()).id

        val log = output.refused { chatRoomService.createRoom(alice, listOf(bob), name = "secret plan \u0000") }

        assertHidden(log, "secret plan")
        assertTrue(log.contains("invalid byte sequence"), "the cause is missing:\n${log.take(3_000)}")
    }

    @Test
    fun `a duplicate user is reported by constraint, without the values`(output: CapturedOutput) {
        userRepository.save(user(username = "taken_name"))

        val log = output.refused {
            userRepository.save(user("HiddenNick", "taken_name", "hidden@example.invalid", "hidden-hash"))
        }

        assertHidden(log, "taken_name", "HiddenNick", "hidden@example.invalid", "hidden-hash")
        assertTrue(log.contains("violates unique constraint"), "the cause is missing:\n${log.take(3_000)}")
    }
}

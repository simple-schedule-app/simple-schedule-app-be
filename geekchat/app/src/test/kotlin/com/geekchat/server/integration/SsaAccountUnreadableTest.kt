package com.geekchat.server.integration

import com.geekchat.server.GeekChatServerApplication
import com.geekchat.server.common.config.AppProperties
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.boot.builder.SpringApplicationBuilder
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer

/**
 * SSA_DB_SCHEMA is set but SSA's accounts cannot be read: the app must refuse to start. Started anyway, it would answer
 * every change of username with a server error.
 */
@Testcontainers
class SsaAccountUnreadableTest {

    companion object {
        @Container
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:16-alpine")
    }

    private fun failureOfStarting(settings: Map<String, Any>): String {
        val started = runCatching {
            SpringApplicationBuilder(GeekChatServerApplication::class.java)
                .properties(productionEnvironment(postgres) + settings + ("server.port" to 0))
                .run()
                .close()
        }
        assertTrue(started.isFailure, "the app started")
        return generateSequence(started.exceptionOrNull(), Throwable::cause).joinToString("\n") { it.message.orEmpty() }
    }

    @Test
    fun `the app does not start without the table, or without the right to read it`() {
        postgres.execute("CREATE SCHEMA geekchat")
        val missing = failureOfStarting(mapOf("SSA_DB_SCHEMA" to "ssa"))
        assertTrue("\"ssa.account\" does not exist" in missing, missing)

        postgres.execute(
            "CREATE SCHEMA ssa",
            "CREATE TABLE ssa.account (id bigint PRIMARY KEY, username varchar(20) UNIQUE)",
            "CREATE ROLE chat LOGIN PASSWORD 'chat-test-only'",
            "GRANT ALL ON SCHEMA geekchat TO chat",
            "GRANT ALL ON ALL TABLES IN SCHEMA geekchat TO chat",
        )
        val denied = failureOfStarting(
            mapOf("SSA_DB_SCHEMA" to "ssa", "DB_USERNAME" to "chat", "DB_PASSWORD" to "chat-test-only"),
        )
        assertTrue("permission denied for schema ssa" in denied, denied)
    }

    @Test
    fun `the setting takes a plain schema name and nothing else, for it goes into SQL as it is`() {
        listOf("", "ssa", "ssa_2").forEach { AppProperties.SsaProperties(schema = it) }
        listOf("ssa.account; --", "\"ssa\"", "SSA", "2ssa").forEach {
            assertThrows(IllegalArgumentException::class.java) { AppProperties.SsaProperties(schema = it) }
        }
    }
}

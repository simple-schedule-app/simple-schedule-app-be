package com.geekchat.server.integration

import com.geekchat.server.GeekChatServerApplication
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.boot.builder.SpringApplicationBuilder
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer

/**
 * A schema that is not there is a wrong DB_SCHEMA or a wrong database. Creating it would start a healthy-looking app on
 * empty tables while the real data sits elsewhere, so the app must refuse to start.
 */
@Testcontainers
class FlywayMissingSchemaTest {

    companion object {
        @Container
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:16-alpine")
    }

    @Test
    fun `the app does not start on a schema that does not exist, and does not create it`() {
        val started = runCatching {
            SpringApplicationBuilder(GeekChatServerApplication::class.java)
                .properties(productionEnvironment(postgres) + ("DB_SCHEMA" to "geekchta") + ("server.port" to 0))
                .run()
                .close()
        }

        assertTrue(started.isFailure, "the app started on a schema that did not exist")
        val schemas = postgres.createConnection("").use { connection ->
            connection.createStatement().use { it.executeQuery("SELECT 1 FROM pg_namespace WHERE nspname = 'geekchta'").next() }
        }
        assertFalse(schemas, "the schema was created")
    }
}

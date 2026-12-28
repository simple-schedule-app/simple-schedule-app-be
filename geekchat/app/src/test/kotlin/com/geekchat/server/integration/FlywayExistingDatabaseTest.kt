package com.geekchat.server.integration

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.util.UUID

/**
 * Production's first start with Flyway: the tables and their rows are there, the history is not. V1 is recorded without
 * being run, and only what comes after it changes the schema.
 */
@SpringBootTest
@Testcontainers
class FlywayExistingDatabaseTest {

    companion object {
        @Container
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:16-alpine")

        @DynamicPropertySource
        @JvmStatic
        fun production(registry: DynamicPropertyRegistry) = registry.useAsProduction(postgres)

        @BeforeAll
        @JvmStatic
        fun tablesFromBeforeFlyway() {
            val baseline = FlywayExistingDatabaseTest::class.java.getResource("/db/migration/V1__baseline.sql")!!.readText()
            postgres.execute(
                "CREATE SCHEMA geekchat; SET search_path TO geekchat;\n$baseline",
                insertUser("linked", accountId = 1),
                insertUser("unlinked", accountId = null),
            )
        }

        fun insertUser(id: String, accountId: Long?) =
            "INSERT INTO geekchat.users (id, created_at, updated_at, nickname, role, status, account_id) " +
                "VALUES ('$id', now(), now(), 'Nick', 'USER', 'ACTIVE', $accountId)"
    }

    @Autowired lateinit var jdbc: JdbcTemplate

    @Test
    fun `the existing schema becomes the baseline and keeps its rows`() {
        assertEquals(
            listOf("1 BASELINE", "2 SQL"),
            jdbc.queryForList(
                "SELECT version || ' ' || type FROM geekchat.flyway_schema_history WHERE success ORDER BY installed_rank",
                String::class.java,
            ),
        )
        assertEquals(
            listOf("linked", "unlinked"),
            jdbc.queryForList("SELECT id FROM geekchat.users WHERE id IN ('linked', 'unlinked') ORDER BY id", String::class.java),
        )
    }

    @Test
    fun `an account links to one chat user, and any number of users may be unlinked`() {
        assertThrows<DuplicateKeyException> { jdbc.execute(insertUser(UUID.randomUUID().toString(), accountId = 1)) }

        repeat(2) { jdbc.execute(insertUser(UUID.randomUUID().toString(), accountId = null)) }
    }
}

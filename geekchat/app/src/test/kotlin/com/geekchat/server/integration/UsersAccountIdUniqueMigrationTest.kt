package com.geekchat.server.integration

import org.flywaydb.core.Flyway
import org.flywaydb.core.api.FlywayException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.SQLException

/** V2 on databases it does not find as V1 leaves them: a duplicate link, and no account_id column at all. */
@Testcontainers
class UsersAccountIdUniqueMigrationTest {

    companion object {
        @Container
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:16-alpine")
    }

    @BeforeEach
    fun emptyDatabase() {
        postgres.execute("DROP SCHEMA IF EXISTS geekchat CASCADE")
    }

    private fun flyway(target: String) = Flyway.configure()
        .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        .schemas("geekchat").defaultSchema("geekchat").target(target).load()

    private fun versions(): List<String> = postgres.createConnection("").use { connection ->
        connection.createStatement().use { statement ->
            val rows = statement.executeQuery("SELECT version FROM geekchat.flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank")
            generateSequence { if (rows.next()) rows.getString(1) else null }.toList()
        }
    }

    @Test
    fun `it fails and changes nothing, then passes once the duplicate is gone`() {
        flyway("1").migrate()
        postgres.execute(FlywayExistingDatabaseTest.insertUser("first", accountId = 7))
        postgres.execute(FlywayExistingDatabaseTest.insertUser("second", accountId = 7))

        assertThrows<FlywayException> { flyway("2").migrate() }
        assertEquals(listOf("1"), versions())

        postgres.execute("UPDATE geekchat.users SET account_id = NULL WHERE id = 'second'")
        flyway("2").migrate()
        assertEquals(listOf("1", "2"), versions())
    }

    @Test
    fun `it adds the column where SSA's own migration has not`() {
        flyway("1").migrate()
        postgres.execute("ALTER TABLE geekchat.users DROP COLUMN account_id")

        flyway("2").migrate()

        postgres.execute(FlywayExistingDatabaseTest.insertUser("first", accountId = 7))
        assertThrows<SQLException> { postgres.execute(FlywayExistingDatabaseTest.insertUser("second", accountId = 7)) }
    }
}

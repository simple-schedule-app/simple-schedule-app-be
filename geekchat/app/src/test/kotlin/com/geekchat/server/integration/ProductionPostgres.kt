package com.geekchat.server.integration

import org.springframework.test.context.DynamicPropertyRegistry
import org.testcontainers.postgresql.PostgreSQLContainer
import java.util.concurrent.TimeUnit

/** What production sets for application.yml: environment variables only, no profile. Here they point at [postgres]. */
fun productionEnvironment(postgres: PostgreSQLContainer): Map<String, Any> = mapOf(
    "DB_HOST" to postgres.host,
    "DB_PORT" to postgres.firstMappedPort,
    "DB_NAME" to postgres.databaseName,
    "DB_USERNAME" to postgres.username,
    "DB_PASSWORD" to postgres.password,
    "DB_SSLMODE" to "disable",
    "JWT_SECRET" to "test-only-secret-with-at-least-32-characters",
)

fun DynamicPropertyRegistry.useAsProduction(postgres: PostgreSQLContainer) =
    productionEnvironment(postgres).forEach { (name, value) -> add(name) { value } }

fun PostgreSQLContainer.execute(vararg statements: String) =
    createConnection("").use { connection -> connection.createStatement().use { s -> statements.forEach { s.execute(it) } } }

/** Returns once some session waits for a lock another one holds. */
fun PostgreSQLContainer.awaitWaitingForLock() {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
    // Its own connection: inside a transaction PostgreSQL keeps showing the sessions of the first look.
    createConnection("").use { connection ->
        while (true) {
            val waiting = connection.createStatement().use { statement ->
                statement.executeQuery("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'").apply { next() }.getInt(1)
            }
            if (waiting > 0) return
            check(System.nanoTime() < deadline) { "no session is waiting for a lock" }
            Thread.sleep(20)
        }
    }
}

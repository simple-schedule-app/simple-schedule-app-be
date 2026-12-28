package com.geekchat.server.integration

import org.springframework.test.context.DynamicPropertyRegistry
import org.testcontainers.postgresql.PostgreSQLContainer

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

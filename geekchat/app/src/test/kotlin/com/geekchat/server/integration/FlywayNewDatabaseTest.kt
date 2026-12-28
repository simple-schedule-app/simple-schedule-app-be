package com.geekchat.server.integration

import jakarta.persistence.EntityManagerFactory
import org.hibernate.SessionFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer

/**
 * An empty schema: the migrations build the whole schema and the app starts on it with `ddl-auto: validate`.
 *
 * validate looks at tables, columns and types only, so the second test also compares nullability, lengths, constraints
 * and indexes with what Hibernate would create. An entity changed without a migration fails here, before production.
 */
@SpringBootTest
@Testcontainers
class FlywayNewDatabaseTest {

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

        /** In the migrations but not in the entities yet; the merge steps that follow map it. */
        const val NOT_MAPPED_YET = "account_id"
    }

    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var entityManagerFactory: EntityManagerFactory

    @Test
    fun `the migrations run in the geekchat schema and nowhere else`() {
        assertEquals(
            listOf("1 SQL", "2 SQL"),
            jdbc.queryForList(
                "SELECT version || ' ' || type FROM geekchat.flyway_schema_history WHERE version IS NOT NULL AND success ORDER BY installed_rank",
                String::class.java,
            ),
        )
        assertEquals(
            emptyList<String>(),
            jdbc.queryForList("SELECT tablename FROM pg_tables WHERE schemaname = 'public'", String::class.java),
        )
    }

    @Test
    fun `the migrated schema is the one the entities describe`() {
        entityManagerFactory.unwrap(SessionFactory::class.java).schemaManager.forSchema("from_entities").exportMappedObjects(true)

        val expected = describe("from_entities")
        assertTrue(expected.size > 50, "the entities created nothing to compare with: $expected")
        assertEquals(expected.joinToString("\n"), describe("geekchat").filterNot { NOT_MAPPED_YET in it }.joinToString("\n"))
    }

    /** Columns, constraints and indexes, one line each and sorted. Generated constraint names are left out: they differ. */
    private fun describe(schema: String): List<String> = jdbc.queryForList(
        """
        SELECT 'column ' || table_name || '.' || column_name || ' ' || data_type || ' ' ||
               coalesce(character_maximum_length::text, '-') || ' null=' || is_nullable || ' default=' || coalesce(column_default, '-')
          FROM information_schema.columns
         WHERE table_schema = ? AND table_name <> 'flyway_schema_history'
        UNION ALL
        SELECT 'constraint ' || t.relname || ' ' || pg_get_constraintdef(c.oid)
          FROM pg_constraint c JOIN pg_class t ON t.oid = c.conrelid JOIN pg_namespace n ON n.oid = t.relnamespace
         WHERE n.nspname = ? AND t.relname <> 'flyway_schema_history'
        UNION ALL
        SELECT 'index ' || regexp_replace(indexdef, ' INDEX \S+ ON ', ' INDEX ON ')
          FROM pg_indexes WHERE schemaname = ? AND tablename <> 'flyway_schema_history'
        """.trimIndent(),
        String::class.java, schema, schema, schema,
    ).map { it!!.replace("$schema.", "") }.sorted()
}

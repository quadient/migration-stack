package com.quadient.migration.persistence.upgrade

import com.quadient.migration.Postgres.Companion.POSTGRES_CONTAINER
import com.quadient.migration.shared.SkipOptions
import com.quadient.migration.tools.shouldBeEqualTo
import kotlinx.serialization.json.Json
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Test
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection
import java.sql.DriverManager

class V19MigrationTest {

    @Test
    fun `V19 migration adds not skipped skip options to existing display rules`() {
        PostgreSQLContainer(POSTGRES_CONTAINER).use { postgres ->
            postgres.start()

            migrate(postgres, "18")
            connection(postgres).use { conn -> insertDisplayRule(conn, "existing") }

            migrate(postgres, "19")

            connection(postgres).use { conn ->
                readSkip(conn, "existing").shouldBeEqualTo(SkipOptions(skipped = false, placeholder = null, reason = null))
            }
        }
    }

    private fun migrate(postgres: PostgreSQLContainer, target: String) {
        Flyway.configure()
            .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
            .locations("classpath:com/quadient/migration/persistence/upgrade")
            .target(target)
            .load()
            .migrate()
    }

    private fun insertDisplayRule(conn: Connection, id: String) {
        conn.prepareStatement(
            """
            INSERT INTO display_rule (id, project_name, origin_locations, custom_fields, last_updated, created)
            VALUES (?, 'test', '{}', '{}', NOW(), NOW())
            """.trimIndent()
        ).apply { setString(1, id) }.executeUpdate()
    }

    private fun readSkip(conn: Connection, id: String): SkipOptions {
        val rs = conn.prepareStatement("SELECT skip FROM display_rule WHERE id = ?")
            .apply { setString(1, id) }
            .executeQuery()
        rs.next()
        return Json.decodeFromString(rs.getString(1))
    }

    private fun connection(postgres: PostgreSQLContainer): Connection =
        DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password)
}

package com.quadient.migration.persistence.upgrade

import org.flywaydb.core.api.migration.BaseJavaMigration
import org.flywaydb.core.api.migration.Context

class V19__display_rule_skip : BaseJavaMigration() {
    override fun migrate(context: Context) {
        context.connection.createStatement().use { stmt ->
            stmt.execute(
                """
                ALTER TABLE display_rule
                ADD COLUMN IF NOT EXISTS skip JSONB NOT NULL DEFAULT '{"skipped": false, "placeholder": null, "reason": null}'
                """.trimIndent()
            )
        }

        context.connection.createStatement().use { stmt ->
            stmt.execute("ALTER TABLE display_rule ALTER COLUMN skip DROP DEFAULT".trimIndent())
        }
    }
}

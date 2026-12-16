package com.quadient.migration.persistence.upgrade

import org.flywaydb.core.api.migration.BaseJavaMigration
import org.flywaydb.core.api.migration.Context

class V20__translation_trace : BaseJavaMigration() {
    private val tables = listOf(
        "attachment", "base_template", "display_rule", "document_object", "image",
        "paragraph_style", "text_style", "variable", "variable_structure",
    )

    override fun migrate(context: Context) {
        context.connection.createStatement().use { stmt ->
            for (table in tables) {
                stmt.execute("ALTER TABLE $table ADD COLUMN IF NOT EXISTS origin_content TEXT")
                stmt.execute("ALTER TABLE $table ADD COLUMN IF NOT EXISTS translation_issues JSONB NOT NULL DEFAULT '[]'")
            }
        }
    }
}

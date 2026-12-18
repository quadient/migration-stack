package com.quadient.migration.api.dto.migrationmodel

import com.quadient.migration.shared.TranslationIssue
import kotlin.time.Instant

interface MigrationObject {
    val id: String
    var name: String?
    var originLocations: List<String>
    var customFields: CustomFieldMap
    var originContent: String?
    var translationIssues: List<TranslationIssue>
    val created: Instant?
    val lastUpdated: Instant?

    fun nameOrId(): String {
        val name = name
        return if (name.isNullOrBlank()) {
            id
        } else {
            name
        }
    }
}
package com.quadient.migration.api.dto.migrationmodel

import com.quadient.migration.shared.TranslationIssue
import com.quadient.migration.shared.DataType
import kotlin.time.Instant

data class Variable @JvmOverloads constructor(
    override val id: String,
    override var name: String? = null,
    override var originLocations: List<String> = emptyList(),
    override var customFields: CustomFieldMap,
    var dataType: DataType,
    var defaultValue: String?,
    override var created: Instant? = null,
    override var lastUpdated: Instant? = null,
    override var originContent: String? = null,
    override var translationIssues: List<TranslationIssue> = emptyList(),
) : MigrationObject, RefValidatable {
    override fun collectRefs(): Set<Ref> {
        return emptySet()
    }
}
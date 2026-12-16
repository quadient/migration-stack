package com.quadient.migration.api.dto.migrationmodel

import com.quadient.migration.shared.TranslationIssue
import com.quadient.migration.shared.VariablePathData
import kotlin.time.Instant

data class VariableStructure @JvmOverloads constructor(
    override val id: String,
    override var name: String? = null,
    override var originLocations: List<String> = emptyList(),
    override var customFields: CustomFieldMap,
    var structure: Map<String, VariablePathData>,
    val languageVariable: VariableRef?,
    override var created: Instant? = null,
    override var lastUpdated: Instant? = null,
    var targetFolder: String? = null,
    override var originContent: String? = null,
    override var translationIssues: List<TranslationIssue> = emptyList(),
) : MigrationObject, RefValidatable {
    override fun collectRefs(): Set<Ref> {
        return structure.keys.map { VariableRef(it) }.toSet()
    }
}
package com.quadient.migration.api.dto.migrationmodel

import com.quadient.migration.shared.TranslationIssue
import com.quadient.migration.shared.DisplayRuleDefinition
import com.quadient.migration.shared.MetadataEntry
import com.quadient.migration.shared.SkipOptions
import kotlin.time.Instant

data class DisplayRule @JvmOverloads constructor(
    override val id: String,
    override var name: String?,
    override var originLocations: List<String> = emptyList(),
    override var customFields: CustomFieldMap,
    var definition: DisplayRuleDefinition?,
    override var created: Instant? = null,
    override var lastUpdated: Instant? = null,
    var targetId: DisplayRuleRef? = null,
    var internal: Boolean = true,
    val metadata: List<MetadataEntry> = emptyList(),
    val subject: String? = null,
    val targetFolder: String? = null,
    val baseTemplate: BaseTemplateLocation? = null,
    val variableStructureRef: VariableStructureRef? = null,
    var skip: SkipOptions = SkipOptions(skipped = false, placeholder = null, reason = null),
    override var originContent: String? = null,
    override var translationIssues: List<TranslationIssue> = emptyList(),
) : MigrationObject, RefValidatable {
    override fun collectRefs(): Set<Ref> {
        val baseTemplateRef = baseTemplate as? BaseTemplateRef

        return (definition?.collectRefs() ?: emptySet()) + setOfNotNull(variableStructureRef, targetId, baseTemplateRef)
    }
}
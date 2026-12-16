package com.quadient.migration.api.dto.migrationmodel

import com.quadient.migration.shared.TranslationIssue
import com.quadient.migration.persistence.migrationmodel.ParagraphStyleDefinitionEntity
import com.quadient.migration.persistence.migrationmodel.TabEntity
import com.quadient.migration.persistence.migrationmodel.TabsEntity
import com.quadient.migration.shared.Alignment
import com.quadient.migration.shared.LineSpacing
import com.quadient.migration.shared.ParagraphPdfTaggingRule
import com.quadient.migration.shared.Size
import com.quadient.migration.shared.TabType
import kotlin.time.Instant

data class ParagraphStyle @JvmOverloads constructor(
    override val id: String,
    override var name: String? = null,
    override var originLocations: List<String> = emptyList(),
    override var customFields: CustomFieldMap,
    var definition: ParagraphStyleDefinition,
    var targetId: ParagraphStyleRef? = null,
    override var created: Instant? = null,
    override var lastUpdated: Instant? = null,
    override var originContent: String? = null,
    override var translationIssues: List<TranslationIssue> = emptyList(),
) : MigrationObject, RefValidatable {
    override fun collectRefs(): Set<Ref> {
        return setOfNotNull(targetId)
    }
}

data class ParagraphStyleDefinition(
    var leftIndent: Size?,
    var rightIndent: Size?,
    var defaultTabSize: Size?,
    var spaceBefore: Size?,
    var spaceAfter: Size?,
    var alignment: Alignment = Alignment.Left,
    var firstLineIndent: Size?,
    var lineSpacing: LineSpacing = LineSpacing.Additional(null),
    var keepWithNextParagraph: Boolean?,
    var tabs: Tabs?,
    var pdfTaggingRule: ParagraphPdfTaggingRule?,
) {
    fun toDb() = ParagraphStyleDefinitionEntity(
        leftIndent = leftIndent,
        rightIndent = rightIndent,
        defaultTabSize = defaultTabSize,
        spaceBefore = spaceBefore,
        spaceAfter = spaceAfter,
        alignment = alignment,
        firstLineIndent = firstLineIndent,
        lineSpacing = lineSpacing,
        keepWithNextParagraph = keepWithNextParagraph,
        tabs = tabs?.toDb(),
        pdfTaggingRule = pdfTaggingRule,
    )
}

data class Tabs(val tabs: List<Tab>, val useOutsideTabs: Boolean) {
    fun toDb() = TabsEntity(
        tabs = tabs.map {
            TabEntity(position = it.position, type = it.type)
        },
        useOutsideTabs = useOutsideTabs,
    )
}

data class Tab(val position: Size, val type: TabType)

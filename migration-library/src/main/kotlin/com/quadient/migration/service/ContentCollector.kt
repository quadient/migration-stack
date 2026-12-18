package com.quadient.migration.service

import com.quadient.migration.api.dto.migrationmodel.Area
import com.quadient.migration.api.dto.migrationmodel.AttachmentRef
import com.quadient.migration.api.dto.migrationmodel.Barcode
import com.quadient.migration.api.dto.migrationmodel.ColumnLayout
import com.quadient.migration.api.dto.migrationmodel.DisplayRuleRef
import com.quadient.migration.api.dto.migrationmodel.DocumentContent
import com.quadient.migration.api.dto.migrationmodel.DocumentObject
import com.quadient.migration.api.dto.migrationmodel.DocumentObjectRef
import com.quadient.migration.api.dto.migrationmodel.FirstMatch
import com.quadient.migration.api.dto.migrationmodel.GridContent
import com.quadient.migration.api.dto.migrationmodel.GridLayout
import com.quadient.migration.api.dto.migrationmodel.Hyperlink
import com.quadient.migration.api.dto.migrationmodel.ImageRef
import com.quadient.migration.api.dto.migrationmodel.MigrationObject
import com.quadient.migration.api.dto.migrationmodel.Paragraph
import com.quadient.migration.api.dto.migrationmodel.RepeatedContent
import com.quadient.migration.api.dto.migrationmodel.SelectByLanguage
import com.quadient.migration.api.dto.migrationmodel.Shape
import com.quadient.migration.api.dto.migrationmodel.StringValue
import com.quadient.migration.api.dto.migrationmodel.Table
import com.quadient.migration.api.dto.migrationmodel.TableRow
import com.quadient.migration.api.dto.migrationmodel.VariableRef
import com.quadient.migration.api.repository.AttachmentRepository
import com.quadient.migration.api.repository.DisplayRuleRepository
import com.quadient.migration.api.repository.DocumentObjectRepository
import com.quadient.migration.api.repository.ImageRepository
import com.quadient.migration.api.repository.VariableRepository
import com.quadient.migration.shared.SkipOptions
import com.quadient.migration.shared.VariablePath
import com.quadient.migration.shared.VariableRefPath

enum class ContentTextSource { Content, Variable, AlternateText, Placeholder, OriginContent, TranslationIssue }

data class ContentText(val text: String, val source: ContentTextSource, val objectId: String)

data class ContentSummary(
    val texts: List<ContentText>,
    val counts: Map<String, Int>,
    val objectIds: Set<String>,
)

class ContentCollector(
    private val documentObjectRepository: DocumentObjectRepository,
    private val imageRepository: ImageRepository,
    private val attachmentRepository: AttachmentRepository,
    private val displayRuleRepository: DisplayRuleRepository,
    private val variableRepository: VariableRepository,
) {
    @JvmOverloads
    fun collect(
        obj: DocumentObject,
        followReferences: Boolean = true,
        excludedObjectIds: Set<String> = emptySet(),
    ): ContentSummary {
        val walker = Walker(followReferences, excludedObjectIds)
        walker.collectObject(obj)
        return ContentSummary(walker.texts, walker.counts, walker.visited)
    }

    private inner class Walker(private val followReferences: Boolean, private val excludedObjectIds: Set<String>) {
        val texts = mutableListOf<ContentText>()
        val counts = linkedMapOf<String, Int>()
        val visited = linkedSetOf<String>()
        private val visitedRules = mutableSetOf<String>()

        fun collectObject(obj: DocumentObject) {
            if (!visited.add(obj.id)) return

            collectTrace(obj, obj.skip)
            if (obj.skip.skipped) return

            obj.displayRuleRef?.let(::collectCondition)
            obj.content.forEach { collectContent(it, obj.id) }
        }

        fun collectContent(content: DocumentContent, ownerId: String) {
            when (content) {
                is Paragraph -> collectParagraph(content, ownerId)
                is Table -> collectTable(content, ownerId)
                is Area -> {
                    count("area")
                    content.content.forEach { collectContent(it, ownerId) }
                }
                is FirstMatch -> collectFirstMatch(content, ownerId)
                is SelectByLanguage -> {
                    count("selectByLanguage")
                    content.cases.forEach { case -> case.content.forEach { collectContent(it, ownerId) } }
                }
                is RepeatedContent -> {
                    count("repeatedContent")
                    collectVariablePath(content.variablePath)
                    content.content.forEach { collectContent(it, ownerId) }
                }
                is StringValue -> text(content.value, ContentTextSource.Content, ownerId)
                is VariableRef -> collectVariable(content, ownerId)
                is DocumentObjectRef -> collectDocumentObjectRef(content)
                is ImageRef -> collectImage(content)
                is AttachmentRef -> collectAttachment(content)
                is ColumnLayout -> count("columnLayout")
                is GridLayout -> collectGridLayout(content, ownerId)
                is Shape -> count("shape")
                is Barcode -> collectBarcode(content)
            }
        }

        private fun collectParagraph(paragraph: Paragraph, ownerId: String) {
            count("paragraph")
            paragraph.displayRuleRef?.let(::collectCondition)

            val buffer = StringBuilder()
            fun flush() {
                text(buffer.toString(), ContentTextSource.Content, ownerId)
                buffer.clear()
            }

            for (text in paragraph.content) {
                text.displayRuleRef?.let(::collectCondition)
                for (item in text.content) {
                    when (item) {
                        is StringValue -> buffer.append(item.value)
                        is VariableRef -> {
                            flush()
                            collectVariable(item, ownerId)
                        }
                        is Hyperlink -> {
                            count("hyperlink")
                            buffer.append(item.displayText ?: item.url)
                        }
                        is DocumentObjectRef, is ImageRef, is AttachmentRef, is FirstMatch, is Table,
                        is ColumnLayout, is Barcode -> {
                            flush()
                            collectContent(item as DocumentContent, ownerId)
                        }
                    }
                }
            }
            flush()
        }

        private fun collectTable(table: Table, ownerId: String) {
            count("table")
            (table.firstHeader + table.header + table.rows + table.footer + table.lastFooter).forEach { collectRow(it, ownerId) }
        }

        private fun collectRow(row: TableRow, ownerId: String) {
            row.displayRuleRef?.let(::collectCondition)
            when (row) {
                is Table.Row -> row.cells.forEach { cell -> cell.content.forEach { collectContent(it, ownerId) } }
                is Table.RepeatedRow -> {
                    count("repeatedRow")
                    collectVariablePath(row.variable)
                    row.rows.forEach { collectRow(it, ownerId) }
                }
            }
        }

        private fun collectFirstMatch(firstMatch: FirstMatch, ownerId: String) {
            count("firstMatch")
            firstMatch.cases.forEach { case ->
                collectCondition(case.displayRuleRef)
                case.content.forEach { collectContent(it, ownerId) }
            }
            firstMatch.default.forEach { collectContent(it, ownerId) }
        }

        private fun collectGridLayout(grid: GridLayout, ownerId: String) {
            count("gridLayout")
            grid.columns.flatMap { it.content }.forEach {
                when (it) {
                    is GridContent.Content -> it.content.forEach { content -> collectContent(content, ownerId) }
                    is GridContent.Image -> collectImage(it.ref)
                    is GridContent.ExternalImage -> count("externalImage")
                }
            }
        }

        private fun collectBarcode(barcode: Barcode) {
            count("barcode")
            if (barcode.variableRef != null) count("variable")
        }

        private fun collectDocumentObjectRef(ref: DocumentObjectRef) {
            count("documentObjectRef")
            ref.displayRuleRef?.let(::collectCondition)
            if (!followReferences || ref.id in excludedObjectIds) return

            val target = documentObjectRepository.find(ref.id)
            if (target == null) count("unresolvedRef") else collectObject(target)
        }

        private fun collectImage(ref: ImageRef) {
            count("image")
            if (!followReferences) return

            val image = imageRepository.find(ref.id)
            if (image == null) {
                count("unresolvedRef")
                return
            }
            collectTrace(image, image.skip)
            image.alternateText?.let { text(it, ContentTextSource.AlternateText, image.id) }
        }

        private fun collectAttachment(ref: AttachmentRef) {
            count("attachment")
            if (!followReferences) return

            val attachment = attachmentRepository.find(ref.id)
            if (attachment == null) count("unresolvedRef") else collectTrace(attachment, attachment.skip)
        }

        private fun collectCondition(ref: DisplayRuleRef) {
            count("condition")
            if (!followReferences) return

            val rule = displayRuleRepository.find(ref.id)
            if (rule == null) {
                count("unresolvedRef")
                return
            }
            if (rule.skip.skipped) count("skippedCondition")
            if (!visitedRules.add(rule.id)) return

            collectIssues(rule)
            if (rule.skip.skipped) rule.originContent?.let { text(it, ContentTextSource.OriginContent, rule.id) }
        }

        private fun collectVariable(ref: VariableRef, ownerId: String) {
            count("variable")
            val variable = if (followReferences) variableRepository.find(ref.id) else null
            if (followReferences && variable == null) count("unresolvedRef")
            text(variable?.name ?: ref.id, ContentTextSource.Variable, ownerId)
            // The source may spell a variable by its full path, which the parser keeps as the id.
            if (variable?.name != null && variable.name != ref.id) text(ref.id, ContentTextSource.Variable, ownerId)
        }

        private fun collectVariablePath(path: VariablePath) {
            if (path is VariableRefPath) count("variable")
        }

        private fun collectTrace(obj: MigrationObject, skip: SkipOptions) {
            collectIssues(obj)
            if (!skip.skipped) return

            count("skipped")
            skip.placeholder?.let { text(it, ContentTextSource.Placeholder, obj.id) }
            obj.originContent?.let { text(it, ContentTextSource.OriginContent, obj.id) }
        }

        private fun collectIssues(obj: MigrationObject) {
            obj.translationIssues.forEach { issue ->
                count("translationIssue")
                issue.data?.let { text(it, ContentTextSource.TranslationIssue, obj.id) }
            }
        }

        private fun text(value: String, source: ContentTextSource, objectId: String) {
            if (value.isNotBlank()) texts.add(ContentText(value, source, objectId))
        }

        private fun count(key: String) {
            counts.merge(key, 1, Int::plus)
        }
    }
}

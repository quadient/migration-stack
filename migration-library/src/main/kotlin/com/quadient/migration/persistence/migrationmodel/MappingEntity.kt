package com.quadient.migration.persistence.migrationmodel

import com.quadient.migration.api.dto.migrationmodel.*
import com.quadient.migration.persistence.table.MappingTable
import com.quadient.migration.service.collectDocumentTables
import com.quadient.migration.shared.*
import org.slf4j.LoggerFactory
import com.quadient.migration.shared.LineSpacing.Additional
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.v1.core.dao.id.CompositeID
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.dao.CompositeEntity
import org.jetbrains.exposed.v1.dao.CompositeEntityClass
import com.quadient.migration.api.dto.migrationmodel.DocumentObject as DocumentObjectModel
import com.quadient.migration.api.dto.migrationmodel.Image as ImageModel
import com.quadient.migration.api.dto.migrationmodel.Attachment as AttachmentModel
import com.quadient.migration.api.dto.migrationmodel.ParagraphStyle as ParagraphStyleModel
import com.quadient.migration.api.dto.migrationmodel.TextStyle as TextStyleModel
import com.quadient.migration.api.dto.migrationmodel.Variable as VariableModel
import com.quadient.migration.api.dto.migrationmodel.VariableStructure as VariableStructureModel
import com.quadient.migration.api.dto.migrationmodel.Area as AreaModel
import com.quadient.migration.api.dto.migrationmodel.DisplayRule as DisplayRuleModel
import com.quadient.migration.api.dto.migrationmodel.Table as TableModel
import com.quadient.migration.api.dto.migrationmodel.BaseTemplate as BaseTemplateModel

class MappingEntity(id: EntityID<CompositeID>) : CompositeEntity(id) {
    companion object : CompositeEntityClass<MappingEntity>(MappingTable)

    val resourceId by MappingTable.resourceId
    val type by MappingTable.type
    val projectName by MappingTable.projectName
    var mapping by MappingTable.mapping

    fun toDto(): Mapping {
        return Mapping(
            id = resourceId.value, mapping = mapping.toDto()
        )
    }
}

@Serializable
sealed class MappingItemEntity {
    abstract val name: String?

    fun apply(entity: MigrationObject, onError: (String) -> Unit = {}): MigrationObject {
        return when (this) {
            is DocumentObject -> this.apply(entity as DocumentObjectModel)
            is Area -> this.apply(entity as DocumentObjectModel)
            is Image -> this.apply(entity as ImageModel)
            is Attachment -> this.apply(entity as AttachmentModel)
            is ParagraphStyle -> this.apply(entity as ParagraphStyleModel)
            is TextStyle -> this.apply(entity as TextStyleModel)
            is Variable -> this.apply(entity as VariableModel)
            is VariableStructure -> this.apply(entity as VariableStructureModel)
            is DisplayRule -> this.apply(entity as DisplayRuleModel)
            is Table -> this.apply(entity as DocumentObjectModel, onError)
            is BaseTemplate -> this.apply(entity as BaseTemplateModel)
        }
    }

    @Serializable
    data class DocumentObject(
        override val name: String?,
        val internal: Boolean?,
        val baseTemplate: BaseTemplateLocationEntity?,
        val targetFolder: String?,
        val variableStructureRef: String?,
        @SerialName("documentObjectType") val type: DocumentObjectType?,
        var skip: SkipOptions? = null,
    ) : MappingItemEntity() {

        fun apply(item: DocumentObjectModel): DocumentObjectModel {
            return item.copy(
                name = name,
                internal = internal ?: false,
                baseTemplate = baseTemplate?.let { BaseTemplateLocation.fromDb(it) },
                targetFolder = targetFolder,
                type = type ?: item.type,
                variableStructureRef = variableStructureRef?.let { VariableStructureRef(it) },
                skip = skip ?: SkipOptions(false, null, null),
            )
        }
    }

    @Serializable
    data class Area(
        override val name: String?,
        val areas: MutableMap<Int, String?>,
        val flowToNextPage: MutableMap<Int, Boolean> = mutableMapOf(),
        val areaNames: MutableMap<Int, String?> = mutableMapOf(),
        val dynamicHeight: MutableMap<Int, Boolean> = mutableMapOf(),
        val baseContentOrder: MutableMap<Int, Int?> = mutableMapOf(),
    ) : MappingItemEntity() {
        fun apply(item: DocumentObjectModel): DocumentObjectModel {
            if (areas.isEmpty() && flowToNextPage.isEmpty() && areaNames.isEmpty() && dynamicHeight.isEmpty() && baseContentOrder.isEmpty()) {
                return item
            }

            var areaIndex = 0
            val updatedContent = item.content.map { contentItem ->
                if (contentItem is AreaModel) {
                    val idx = areaIndex++
                    contentItem.copy(
                        interactiveFlowName = if (areas.containsKey(idx)) areas[idx] else contentItem.interactiveFlowName,
                        flowToNextPage = if (flowToNextPage.containsKey(idx)) (flowToNextPage[idx] ?: false) else false,
                        name = if (areaNames.containsKey(idx)) areaNames[idx] else contentItem.name,
                        dynamicHeight = dynamicHeight[idx] ?: contentItem.dynamicHeight,
                        baseContentOrder = if (baseContentOrder.containsKey(idx)) baseContentOrder[idx] else contentItem.baseContentOrder,
                    )
                } else {
                    contentItem
                }
            }
            return item.copy(content = updatedContent)
        }
    }

    @Serializable
    data class BaseTemplate(
        override val name: String?,
        val targetFolder: String?,
        val pages: List<BaseTemplatePage> = emptyList(),
        val variableStructureRef: String? = null,
    ) : MappingItemEntity() {
        fun apply(item: BaseTemplateModel): BaseTemplateModel {
            return item.copy(
                name = name,
                targetFolder = targetFolder,
                pages = pages,
                variableStructureRef = variableStructureRef?.let { VariableStructureRef(it) },
            )
        }
    }

    @Serializable
    data class Image(
        override val name: String?,
        val targetFolder: String?,
        val sourcePath: String?,
        val imageType: ImageType? = null,
        var skip: SkipOptions? = null,
        val alternateText: String? = null,
        val targetAttachmentId: String? = null,
    ) : MappingItemEntity() {
        fun apply(item: ImageModel): ImageModel {
            return item.copy(
                name = name,
                targetFolder = targetFolder,
                sourcePath = sourcePath,
                imageType = imageType,
                skip = skip ?: SkipOptions(false, null, null),
                alternateText = alternateText,
                targetAttachmentId = targetAttachmentId,
            )
        }
    }

    @Serializable
    data class Attachment(
        override val name: String?,
        val targetFolder: String?,
        val sourcePath: String?,
        val attachmentType: AttachmentType?,
        var skip: SkipOptions? = null,
        val targetImageId: String? = null,
    ) : MappingItemEntity() {
        fun apply(item: AttachmentModel): AttachmentModel {
            return item.copy(
                name = name,
                targetFolder = targetFolder,
                sourcePath = sourcePath,
                attachmentType = attachmentType ?: item.attachmentType,
                skip = skip ?: SkipOptions(false, null, null),
                targetImageId = targetImageId,
            )
        }
    }

    @Serializable
    data class ParagraphStyle(
        override val name: String?,
        val targetId: String? = null,
        val definition: Def? = null
    ) : MappingItemEntity() {
        @Serializable
        data class Def(
            var leftIndent: Size?,
            var rightIndent: Size?,
            var defaultTabSize: Size?,
            var spaceBefore: Size?,
            var spaceAfter: Size?,
            var alignment: Alignment?,
            var firstLineIndent: Size?,
            var lineSpacing: LineSpacing?,
            var keepWithNextParagraph: Boolean?,
            var tabs: TabsEntity?,
            var pdfTaggingRule: ParagraphPdfTaggingRule? = null,
        )

        fun apply(item: ParagraphStyleModel): ParagraphStyleModel {
            val updatedDefinition = definition?.let { def ->
                item.definition.copy(
                    leftIndent = def.leftIndent,
                    rightIndent = def.rightIndent,
                    defaultTabSize = def.defaultTabSize,
                    spaceBefore = def.spaceBefore,
                    spaceAfter = def.spaceAfter,
                    alignment = def.alignment ?: Alignment.Left,
                    firstLineIndent = def.firstLineIndent,
                    lineSpacing = def.lineSpacing ?: Additional(null),
                    keepWithNextParagraph = def.keepWithNextParagraph,
                    tabs = def.tabs?.let { tabsEntity ->
                        Tabs(
                            tabs = tabsEntity.tabs.map { Tab(it.position, it.type) },
                            useOutsideTabs = tabsEntity.useOutsideTabs
                        )
                    },
                    pdfTaggingRule = def.pdfTaggingRule
                )
            } ?: item.definition

            return item.copy(
                name = name,
                definition = updatedDefinition,
                targetId = targetId?.let { ParagraphStyleRef(it) }
            )
        }
    }

    @Serializable
    data class Variable(
        override val name: String?,
        val dataType: DataType?,
    ) : MappingItemEntity() {
        fun apply(variable: VariableModel): VariableModel {
            return variable.copy(
                name = name, dataType = dataType ?: variable.dataType,
            )
        }
    }

    @Serializable
    data class VariableStructure(
        override var name: String?,
        val mappings: MutableMap<String, VariablePathData>?,
        val languageVariable: VariableEntityRef? = null,
        val targetFolder: String? = null,
    ) : MappingItemEntity() {
        fun apply(item: VariableStructureModel): VariableStructureModel {
            return item.copy(
                name = name,
                structure = mappings ?: mutableMapOf(),
                languageVariable = languageVariable?.let { VariableRef(it.id) },
                targetFolder = targetFolder,
            )
        }
    }

    @Serializable
    data class DisplayRule(
        override var name: String?,
        val targetFolder: String?,
        var targetId: String?,
        val baseTemplate: BaseTemplateLocationEntity?,
        val variableStructureRef: String?,
        var internal: Boolean?,
        var skip: SkipOptions? = null,
    ) : MappingItemEntity() {
        fun apply(item: DisplayRuleModel): DisplayRuleModel {
            return item.copy(
                name = name,
                targetFolder = targetFolder,
                baseTemplate = baseTemplate?.let { BaseTemplateLocation.fromDb(it) },
                variableStructureRef = variableStructureRef?.let { VariableStructureRef(it) },
                targetId = targetId?.let { DisplayRuleRef(it) },
                internal = internal ?: true,
                skip = skip ?: SkipOptions(false, null, null),
            )
        }
    }

    @Serializable
    data class TextStyle(
        override val name: String?,
        val targetId: String? = null,
        val definition: Def? = null
    ) : MappingItemEntity() {
        @Serializable
        data class Def(
            var fontFamily: String?,
            var foregroundColor: Color?,
            var size: Size?,
            var bold: Boolean?,
            var italic: Boolean?,
            var underline: Boolean?,
            var strikethrough: Boolean?,
            var superOrSubscript: SuperOrSubscript?,
            var interspacing: Size?
        )

        fun apply(item: TextStyleModel): TextStyleModel {
            val updatedDefinition = definition?.let { def ->
                item.definition.copy(
                    fontFamily = def.fontFamily,
                    foregroundColor = def.foregroundColor,
                    size = def.size,
                    bold = def.bold ?: false,
                    italic = def.italic ?: false,
                    underline = def.underline ?: false,
                    strikethrough = def.strikethrough ?: false,
                    superOrSubscript = def.superOrSubscript ?: SuperOrSubscript.None,
                    interspacing = def.interspacing
                )
            } ?: item.definition

            return item.copy(
                name = name,
                definition = updatedDefinition,
                targetId = targetId?.let { TextStyleRef(it) },
            )
        }
    }

    @Serializable
    data class Table(
        override val name: String? = null,
        val tables: List<TableEntry> = emptyList(),
    ) : MappingItemEntity() {

        @Serializable
        data class TableEntry(
            val contentPath: String,
            val action: TableAction,
            val pdfTaggingRule: TablePdfTaggingRule?,
            val pdfAlternateText: String?,
            val fingerprint: String,
            val tableName: String?,
        )

        fun apply(
            item: DocumentObjectModel,
            onError: (String) -> Unit = {},
        ): DocumentObjectModel {
            if (tables.isEmpty()) return item

            val documentTables = collectDocumentTables(item.content)
            val updatedTables = mutableMapOf<String, TableModel>()

            tables.forEach { entry ->
                val docTable = documentTables.find { it.contentPath == entry.contentPath }

                if (docTable == null) {
                    val message = "Table mapping for '${item.id}' at [${entry.contentPath}]: table not found at expected path. Skipping."
                    logger.error(message)
                    onError(message)
                    return@forEach
                }

                val currentFingerprint = docTable.table.computeFingerprint()
                if (currentFingerprint != entry.fingerprint) {
                    val message = "Table mapping for '${item.id}' at [${entry.contentPath}]: fingerprint mismatch. Stored: '${entry.fingerprint}', current: '$currentFingerprint'. Content may have changed since last export. Skipping."
                    logger.error(message)
                    onError(message)
                    return@forEach
                }

                updatedTables[entry.contentPath] = docTable.table.copy(
                    pdfTaggingRule = entry.pdfTaggingRule ?: TablePdfTaggingRule.Default,
                    pdfAlternateText = entry.pdfAlternateText,
                    action = entry.action,
                    name = entry.tableName,
                )
            }

            if (updatedTables.isEmpty()) return item
            return item.copy(content = applyTableUpdates(item.content, updatedTables))
        }

        companion object {
            private val logger = LoggerFactory.getLogger(Table::class.java)
        }
    }

    fun toDto(): MappingItem {
        return when (this) {
            is DocumentObject -> {
                MappingItem.DocumentObject(
                    name = this.name,
                    internal = this.internal,
                    baseTemplate = this.baseTemplate?.let { BaseTemplateLocation.fromDb(it) },
                    targetFolder = this.targetFolder,
                    type = this.type,
                    variableStructureRef = this.variableStructureRef,
                    skip = this.skip
                )
            }

            is Area -> MappingItem.Area(
                name = this.name,
                areas = this.areas,
                flowToNextPage = this.flowToNextPage,
                areaNames = this.areaNames,
                dynamicHeight = this.dynamicHeight,
                baseContentOrder = this.baseContentOrder,
            )

            is BaseTemplate -> MappingItem.BaseTemplate(
                name = this.name,
                targetFolder = this.targetFolder,
                pages = this.pages,
                variableStructureRef = this.variableStructureRef,
            )

            is Image -> {
                MappingItem.Image(
                    name = this.name,
                    targetFolder = this.targetFolder,
                    sourcePath = this.sourcePath,
                    imageType = this.imageType,
                    skip = this.skip,
                    alternateText = this.alternateText,
                    targetAttachmentId = this.targetAttachmentId,
                )
            }

            is Attachment -> {
                MappingItem.Attachment(
                    name = this.name,
                    targetFolder = this.targetFolder,
                    sourcePath = this.sourcePath,
                    attachmentType = this.attachmentType,
                    skip = this.skip,
                    targetImageId = this.targetImageId,
                )
            }

            is ParagraphStyle -> {
                MappingItem.ParagraphStyle(
                    name = this.name,
                    targetId = this.targetId,
                    definition = this.definition?.let { def ->
                        MappingItem.ParagraphStyle.Def(
                            leftIndent = def.leftIndent,
                            rightIndent = def.rightIndent,
                            defaultTabSize = def.defaultTabSize,
                            spaceBefore = def.spaceBefore,
                            spaceAfter = def.spaceAfter,
                            alignment = def.alignment,
                            firstLineIndent = def.firstLineIndent,
                            lineSpacing = def.lineSpacing,
                            keepWithNextParagraph = def.keepWithNextParagraph,
                            tabs = def.tabs?.let { tabsEntity ->
                                Tabs(
                                    tabs = tabsEntity.tabs.map { Tab(it.position, it.type) },
                                    useOutsideTabs = tabsEntity.useOutsideTabs
                                )
                            },
                            pdfTaggingRule = def.pdfTaggingRule
                        )
                    }
                )
            }

            is TextStyle -> {
                MappingItem.TextStyle(
                    name = this.name,
                    targetId = this.targetId,
                    definition = this.definition?.let { def ->
                        MappingItem.TextStyle.Def(
                            fontFamily = def.fontFamily,
                            foregroundColor = def.foregroundColor,
                            size = def.size,
                            bold = def.bold ?: false,
                            italic = def.italic ?: false,
                            underline = def.underline ?: false,
                            strikethrough = def.strikethrough ?: false,
                            superOrSubscript = def.superOrSubscript ?: SuperOrSubscript.None,
                            interspacing = def.interspacing
                        )
                    }
                )
            }

            is Variable -> {
                MappingItem.Variable(name = this.name, dataType = this.dataType)
            }

            is VariableStructure -> {
                MappingItem.VariableStructure(
                    name = this.name,
                    mappings = this.mappings ?: mutableMapOf(),
                    languageVariable = this.languageVariable?.let { VariableRef(it.id) },
                    targetFolder = this.targetFolder,
                )
            }

            is DisplayRule -> MappingItem.DisplayRule(
                name = this.name,
                targetId = this.targetId,
                internal = this.internal,
                variableStructureRef = this.variableStructureRef,
                targetFolder = this.targetFolder,
                baseTemplate = this.baseTemplate?.let { BaseTemplateLocation.fromDb(it) },
                skip = this.skip,
            )

            is Table -> MappingItem.Table(
                name = this.name,
                tables = this.tables.map { entry ->
                    MappingItem.Table.TableEntry(
                        contentPath = entry.contentPath,
                        action = entry.action,
                        pdfTaggingRule = entry.pdfTaggingRule,
                        pdfAlternateText = entry.pdfAlternateText,
                        fingerprint = entry.fingerprint,
                        tableName = entry.tableName,
                    )
                },
            )
        }
    }
}

private fun applyTableUpdates(
    content: List<DocumentContent>,
    updates: Map<String, TableModel>,
): List<DocumentContent> {
    if (updates.isEmpty()) return content

    val locations = mutableMapOf<String, Int>()

    return content.map { item ->
        when (item) {
            is TableModel -> {
                val tableLocation = locations.next(item.pathName)
                (updates[tableLocation] ?: item) as DocumentContent
            }
            is AreaModel -> {
                val parentLocation = locations.next(item.pathName)
                val tableLocations = mutableMapOf<String, Int>()
                item.copy(content = item.content.map { it.applyTableUpdate(parentLocation, tableLocations, updates) })
            }
            is RepeatedContent -> {
                val parentLocation = locations.next(item.pathName)
                val tableLocations = mutableMapOf<String, Int>()
                item.copy(content = item.content.map { it.applyTableUpdate(parentLocation, tableLocations, updates) })
            }
            is FirstMatch -> {
                val parentLocation = locations.next(item.pathName)
                val tableLocations = mutableMapOf<String, Int>()
                item.copy(
                    cases = item.cases.map { case ->
                        case.copy(content = case.content.map { it.applyTableUpdate(parentLocation, tableLocations, updates) })
                    },
                    default = item.default.map { it.applyTableUpdate(parentLocation, tableLocations, updates) }
                )
            }
            is SelectByLanguage -> {
                val parentLocation = locations.next(item.pathName)
                val tableLocations = mutableMapOf<String, Int>()
                item.copy(cases = item.cases.map { case ->
                    case.copy(content = case.content.map { it.applyTableUpdate(parentLocation, tableLocations, updates) })
                })
            }
            else -> item
        }
    }
}

private fun DocumentContent.applyTableUpdate(
    parentLocation: String,
    tableLocations: MutableMap<String, Int>,
    updates: Map<String, TableModel>,
): DocumentContent {
    if (this !is TableModel) return this
    val tablePart = tableLocations.next(pathName)
    return (updates[listOf(parentLocation, tablePart).joinToString("/")] ?: this) as DocumentContent
}

private fun MutableMap<String, Int>.next(name: String): String {
    val idx = getOrDefault(name, 0).also { this[name] = it + 1 }
    return "$name:$idx"
}

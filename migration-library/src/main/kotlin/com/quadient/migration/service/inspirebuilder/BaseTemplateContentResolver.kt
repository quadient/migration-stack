package com.quadient.migration.service.inspirebuilder

import com.quadient.migration.api.dto.migrationmodel.Area
import com.quadient.migration.api.dto.migrationmodel.BaseTemplate
import com.quadient.migration.api.dto.migrationmodel.DocumentContent
import com.quadient.migration.api.dto.migrationmodel.DocumentObject
import com.quadient.migration.api.dto.migrationmodel.DocumentObjectRef
import com.quadient.migration.api.repository.BaseTemplateRepository
import com.quadient.migration.api.repository.DocumentObjectRepository
import com.quadient.migration.shared.DocumentObjectType

data class BaseAreaContent(
    val flowName: String,
    val content: List<DocumentContent>,
    val sourceIds: List<String>,
    val warnings: List<String>,
)

class BaseTemplateContentResolver(
    private val documentObjectRepository: DocumentObjectRepository,
    private val baseTemplateRepository: BaseTemplateRepository,
) {
    fun basePlacementFlowNames(baseTemplate: BaseTemplate): Set<String> = baseTemplate.pages
        .flatMap { it.areas }
        .filter { it.contentPlacement.isBaseTemplate }
        .map { it.interactiveFlowName }
        .toSet()

    fun resolve(baseTemplate: BaseTemplate): List<BaseAreaContent> {
        val flowNames = basePlacementFlowNames(baseTemplate)
        val usages = findUsages(baseTemplate)
        val areasByUsage = usages.associateWith { collectAreas(it) }

        val markersOnTemplateFlows = areasByUsage.flatMap { (usage, areas) ->
            areas.filter { it.baseContentOrder != null && it.interactiveFlowName !in flowNames }
                .map { "'${usage.nameOrId()}' (flow '${it.interactiveFlowName}')" }
        }.distinct()
        val sharedWarnings = if (markersOnTemplateFlows.isEmpty()) emptyList() else listOf(
            "Base template '${baseTemplate.nameOrId()}': base content order is set on areas whose flow content is deployed " +
                "into the templates, the order is ignored: ${markersOnTemplateFlows.joinToString(", ")}."
        )

        return flowNames.map { flowName ->
            val candidates = areasByUsage.mapNotNull { (usage, areas) ->
                areas.filter { it.interactiveFlowName == flowName }.takeIf { it.isNotEmpty() }?.let { usage to it }
            }
            resolveFlow(baseTemplate, flowName, candidates).let { it.copy(warnings = sharedWarnings + it.warnings) }
        }
    }

    private fun resolveFlow(
        baseTemplate: BaseTemplate,
        flowName: String,
        candidates: List<Pair<DocumentObject, List<Area>>>,
    ): BaseAreaContent {
        val label = "Base template '${baseTemplate.nameOrId()}', flow '$flowName'"
        if (candidates.isEmpty()) {
            return BaseAreaContent(
                flowName, emptyList(), emptyList(),
                listOf("$label: no template or page provides content for this flow, the base template area is deployed empty."),
            )
        }

        val marked = candidates.flatMap { (usage, areas) ->
            areas.mapIndexedNotNull { index, area -> area.baseContentOrder?.let { Marked(it, usage, index, area) } }
        }.sortedWith(compareBy<Marked> { it.order }.thenBy { it.usage.id }.thenBy { it.index })

        val (content, sources) = if (marked.isNotEmpty()) {
            marked.flatMap { it.area.content } to marked.map { it.usage }.distinct()
        } else {
            mostFrequentContent(candidates)
        }

        val warnings = sources.filter { it.displayRuleRef != null }.map {
            "$label: the display rule of '${it.nameOrId()}' does not apply to the content taken into the base template."
        }

        return BaseAreaContent(flowName, content, sources.map { it.id }, warnings)
    }

    private fun mostFrequentContent(
        candidates: List<Pair<DocumentObject, List<Area>>>,
    ): Pair<List<DocumentContent>, List<DocumentObject>> {
        val sorted = candidates.sortedBy { it.first.id }
        val byContent = sorted.groupBy({ (_, areas) -> areas.flatMap { it.content } }, { it.first })
        val (content, usages) = byContent.entries.maxBy { it.value.size }
        return content to listOf(usages.first())
    }

    private fun findUsages(baseTemplate: BaseTemplate): List<DocumentObject> = baseTemplateRepository.findUsages(baseTemplate.id)
        .filterIsInstance<DocumentObject>()
        .filter { it.internal != true && (it.type == DocumentObjectType.Template || it.type == DocumentObjectType.Page) }
        .sortedBy { it.id }

    private fun collectAreas(documentObject: DocumentObject): List<Area> = documentObject.content.flatMap { item ->
        when (item) {
            is Area -> listOf(item)
            is DocumentObjectRef -> documentObjectRepository.find(item.id)
                ?.takeIf { it.type == DocumentObjectType.Page && it.internal == true }
                ?.content?.filterIsInstance<Area>()
                .orEmpty()

            else -> emptyList()
        }
    }

    private data class Marked(val order: Int, val usage: DocumentObject, val index: Int, val area: Area)
}

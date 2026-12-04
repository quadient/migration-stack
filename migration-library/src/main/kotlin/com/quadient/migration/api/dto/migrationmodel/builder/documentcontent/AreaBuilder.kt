package com.quadient.migration.api.dto.migrationmodel.builder.documentcontent

import com.quadient.migration.api.dto.migrationmodel.DocumentContent
import com.quadient.migration.api.dto.migrationmodel.Area
import com.quadient.migration.api.dto.migrationmodel.builder.DocumentContentBuilderBase
import com.quadient.migration.api.dto.migrationmodel.builder.components.HasName
import com.quadient.migration.api.dto.migrationmodel.builder.components.HasPosition
import com.quadient.migration.shared.Position

class AreaBuilder : DocumentContentBuilderBase<AreaBuilder>, HasName<AreaBuilder>, HasPosition<AreaBuilder> {
    override val content = mutableListOf<DocumentContent>()
    override var name: String? = null
    override var position: Position? = null
    var interactiveFlowName: String? = null; private set
    var flowToNextPage: Boolean = false; private set
    var dynamicHeight: Boolean = false; private set
    var baseContentOrder: Int? = null; private set

    /**
     * Set the name of Interactive flow defined in Base Template to which the content will flow.
     * Main flow is used by default.
     * @param interactiveFlowName Name of the Interactive flow defined in Base Template.
     * @return The [AreaBuilder] instance for method chaining.
     */
    fun interactiveFlowName(interactiveFlowName: String) = apply { this.interactiveFlowName = interactiveFlowName }

    /**
     * Set whether the flow area should flow to the next page.
     * @param flowToNextPage Whether the flow area should flow to the next page. Default is false.
     * @return The [AreaBuilder] instance for method chaining.
     */
    fun flowToNextPage(flowToNextPage: Boolean) = apply { this.flowToNextPage = flowToNextPage }

    /**
     * Set whether the flow area height adapts to its content.
     * @param dynamicHeight Whether the flow area has dynamic height. Default is false.
     * @return The [AreaBuilder] instance for method chaining.
     */
    fun dynamicHeight(dynamicHeight: Boolean) = apply { this.dynamicHeight = dynamicHeight }

    /**
     * Mark this area as a source of base template content. Only relevant when the base template area
     * with the same interactive flow name has a base template content placement. Marked areas are joined
     * in ascending order; when no area is marked, the most frequent content is used.
     * @param baseContentOrder Order of this area among the marked sources, or null when not marked.
     * @return The [AreaBuilder] instance for method chaining.
     */
    fun baseContentOrder(baseContentOrder: Int?) = apply { this.baseContentOrder = baseContentOrder }

    /**
     * Builds the [Area] instance.
     * @return The constructed [Area] instance.
     */
    fun build(): Area {
        return Area(
            content = content,
            position = position,
            interactiveFlowName = interactiveFlowName,
            flowToNextPage = flowToNextPage,
            name = name,
            dynamicHeight = dynamicHeight,
            baseContentOrder = baseContentOrder,
        )
    }
}
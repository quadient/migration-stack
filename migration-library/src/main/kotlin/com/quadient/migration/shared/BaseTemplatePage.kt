package com.quadient.migration.shared

import kotlinx.serialization.Serializable

@Serializable
data class BaseTemplateArea @JvmOverloads constructor(
    var interactiveFlowName: String,
    var position: Position? = null,
    var flowToNextPage: Boolean = false,
    var name: String? = null,
    var dynamicHeight: Boolean = false,
    var contentPlacement: ContentPlacement = ContentPlacement.Template,
)

@Serializable
data class BaseTemplatePage(
    var name: String? = null,
    var pageWidth: Size? = null,
    var pageHeight: Size? = null,
    var areas: List<BaseTemplateArea> = emptyList(),
)

fun List<BaseTemplatePage>.requireUniqueInteractiveFlowNames(baseTemplateName: String) {
    val duplicates = flatMap { it.areas }.groupingBy { it.interactiveFlowName }.eachCount().filterValues { it > 1 }.keys
    require(duplicates.isEmpty()) {
        "Base template '$baseTemplateName' uses interactive flow name(s) ${duplicates.joinToString(", ") { "'$it'" }} " +
            "on more than one area. Interactive flow names must be unique within a base template."
    }
}

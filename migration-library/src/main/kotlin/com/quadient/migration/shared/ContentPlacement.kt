package com.quadient.migration.shared

import kotlinx.serialization.Serializable

/**
 * Where the content of standard areas targeting a base template area (matched by interactive flow name) is deployed.
 */
@Serializable
enum class ContentPlacement {
    /** The base template area is an empty interactive flow; templates deploy their content into it. */
    Template,

    /** The base template area holds the source content and stays editable; templates do not deploy content into it. */
    BaseTemplateEditable,

    /** The base template area holds the source content and is locked; templates do not deploy content into it. */
    BaseTemplateLocked;

    val isBaseTemplate: Boolean get() = this != Template
}

package com.quadient.migration.shared

import kotlinx.serialization.Serializable

/**
 * A meaningful part of the source that the parser could not translate into an object it otherwise translated.
 * @property kind Stable identifier of the kind of issue, e.g. `docx:field:SEQ`.
 * @property message Human-readable description of what is missing or approximated.
 * @property data The fragment of source content the issue concerns.
 */
@Serializable
data class TranslationIssue @JvmOverloads constructor(
    val kind: String,
    val message: String? = null,
    val data: String? = null,
)

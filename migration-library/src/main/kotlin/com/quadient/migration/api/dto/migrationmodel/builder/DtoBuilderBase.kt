package com.quadient.migration.api.dto.migrationmodel.builder

import com.quadient.migration.api.dto.migrationmodel.CustomFieldMap
import com.quadient.migration.api.dto.migrationmodel.MigrationObject
import com.quadient.migration.api.dto.migrationmodel.builder.components.HasName
import com.quadient.migration.shared.TranslationIssue

@Suppress("UNCHECKED_CAST")
abstract class DtoBuilderBase<T : MigrationObject, K : DtoBuilderBase<T, K>>(
    protected val id: String
) : HasName<K> {
    init {
        require(id.isNotEmpty()) { "id cannot be null or empty" }
    }

    val getId: String
        get() = id

    override var name: String? = null
    protected var originLocations: List<String> = emptyList()
    protected var customFields = CustomFieldMap()
    protected var originContent: String? = null
    protected var translationIssues: MutableList<TranslationIssue> = mutableListOf()

    /**
     * Sets the source content this object was created from, e.g. the original condition or a source fragment.
     * @param originContent The source content.
     * @return The builder instance for method chaining.
     */
    fun originContent(originContent: String?): K {
        this.originContent = originContent
        return this as K
    }

    /**
     * Records a meaningful part of the source that could not be translated into this object.
     * @param kind Stable identifier of the kind of issue, e.g. `docx:field:SEQ`.
     * @param message Human-readable description of what is missing or approximated.
     * @param data The fragment of source content the issue concerns.
     * @return The builder instance for method chaining.
     */
    @JvmOverloads
    fun addTranslationIssue(kind: String, message: String? = null, data: String? = null): K {
        translationIssues.add(TranslationIssue(kind, message, data))
        return this as K
    }

    /**
     * Replaces the translation issues of the object.
     * @param translationIssues The translation issues.
     * @return The builder instance for method chaining.
     */
    fun translationIssues(translationIssues: List<TranslationIssue>): K {
        this.translationIssues = translationIssues.toMutableList()
        return this as K
    }

    /**
     * Sets the custom fields for the object.
     * @param customFields A map of custom field key-value pairs.
     * @return The builder instance for method chaining.
     */
    fun customFields(customFields: Map<String, String>): K {
        this.customFields = CustomFieldMap(customFields.toMutableMap())
        return this as K
    }

    /**
     * Adds a custom field to the object.
     * @param key The key for the custom field.
     * @param value The value for the custom field.
     * @param condition If true, the custom field will be added; if false, it will not be added.
     * @return The builder instance for method chaining.
     */
    fun addCustomField(key: String, value: String?, condition: Boolean? = true): K {
        if (condition != true) return this as K
        require(value != null) { "Custom field value cannot be null if condition evaluates to true" }

        customFields.put(key, value)
        return this as K
    }

    /**
     * Adds a custom field to the object.
     * @param key The key for the custom field.
     * @param value The value for the custom field.
     * @return The builder instance for method chaining.
     */
    fun addCustomField(key: String, value: String): K {
        customFields.put(key, value)
        return this as K
    }

    /**
     * Sets the origin locations for the object.
     * @param originLocations A list of origin locations.
     * @return The builder instance for method chaining.
     */
    fun originLocations(originLocations: List<String>): K {
        this.originLocations = originLocations
        return this as K
    }

    abstract fun build(): T
}
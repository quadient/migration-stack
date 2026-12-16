package com.quadient.migration.api.dto.migrationmodel

import com.quadient.migration.shared.TranslationIssue
import com.quadient.migration.shared.AttachmentType
import com.quadient.migration.shared.MetadataEntry
import com.quadient.migration.shared.SkipOptions
import kotlin.time.Instant

data class Attachment @JvmOverloads constructor(
    override val id: String,
    override var name: String?,
    override var originLocations: List<String>,
    override var customFields: CustomFieldMap,
    var sourcePath: String?,
    var targetFolder: String?,
    val metadata: List<MetadataEntry> = emptyList(),
    var attachmentType: AttachmentType,
    val skip: SkipOptions,
    var targetImageId: String? = null,
    override var created: Instant? = null,
    override var lastUpdated: Instant? = null,
    override var originContent: String? = null,
    override var translationIssues: List<TranslationIssue> = emptyList(),
) : MigrationObject, RefValidatable {
    override fun collectRefs(): Set<Ref> {
        return setOfNotNull(targetImageId?.let { ImageRef(it) })
    }
}
package com.quadient.migration.api.repository

import com.quadient.migration.api.ProjectName
import com.quadient.migration.api.dto.migrationmodel.CustomFieldMap
import com.quadient.migration.api.dto.migrationmodel.Attachment
import com.quadient.migration.api.dto.migrationmodel.MigrationObject
import com.quadient.migration.persistence.table.DocumentObjectTable
import com.quadient.migration.persistence.table.AttachmentTable
import com.quadient.migration.service.deploy.utility.ResourceType
import com.quadient.migration.shared.AttachmentType
import com.quadient.migration.shared.MetadataEntry
import com.quadient.migration.tools.concat
import kotlin.time.toJavaInstant
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.upsertReturning
import java.sql.Types
import kotlin.time.Clock

class AttachmentRepository(projectName: ProjectName, private val statusTrackingRepository: StatusTrackingRepository) :
    Repository<Attachment>(AttachmentTable, projectName.name) {

    override fun fromDb(row: ResultRow): Attachment {
        return Attachment(
            id = row[AttachmentTable.id].value,
            name = row[AttachmentTable.name],
            originLocations = row[AttachmentTable.originLocations],
            customFields = CustomFieldMap(row[AttachmentTable.customFields].toMutableMap()),
            originContent = row[AttachmentTable.originContent],
            translationIssues = row[AttachmentTable.translationIssues],
            created = row[AttachmentTable.created],
            lastUpdated = row[AttachmentTable.created],
            sourcePath = row[AttachmentTable.sourcePath],
            targetFolder = row[AttachmentTable.targetFolder],
            metadata = row[AttachmentTable.metadata],
            attachmentType = AttachmentType.valueOf(row[AttachmentTable.attachmentType]),
            skip = row[AttachmentTable.skip],
            targetImageId = row[AttachmentTable.targetImageId],
        )
    }

    override fun findUsages(id: String): List<MigrationObject> {
        return transaction {
            DocumentObjectTable.selectAll().where { DocumentObjectTable.projectName eq projectName }
                .map { DocumentObjectTable.fromResultRow(it) }.filter { it.collectRefs().any { it.id == id } }
                .distinct()
        }
    }

    override fun upsert(dto: Attachment) {
        upsertInternal {
            val existingItem = table.selectAll().where(filter(dto.id)).firstOrNull()?.let(::fromDb)

            val now = Clock.System.now()

            if (existingItem == null) {
                statusTrackingRepository.active(dto.id, ResourceType.Attachment)
            }

            table.upsertReturning(table.id, table.projectName) {
                it[AttachmentTable.id] = dto.id
                it[AttachmentTable.projectName] = this@AttachmentRepository.projectName
                it[AttachmentTable.name] = dto.name
                it[AttachmentTable.originLocations] = existingItem?.originLocations.concat(dto.originLocations).distinct()
                it[AttachmentTable.customFields] = dto.customFields.inner
                it[AttachmentTable.originContent] = dto.originContent
                it[AttachmentTable.translationIssues] = dto.translationIssues
                it[AttachmentTable.created] = existingItem?.created ?: now
                it[AttachmentTable.lastUpdated] = now
                it[AttachmentTable.sourcePath] = dto.sourcePath
                it[AttachmentTable.targetFolder] = dto.targetFolder
                it[AttachmentTable.attachmentType] = dto.attachmentType.name
                it[AttachmentTable.skip] = dto.skip
                it[AttachmentTable.metadata] = dto.metadata
                it[AttachmentTable.targetImageId] = dto.targetImageId
            }.first()
        }
    }

    override fun upsertBatch(dtos: Collection<Attachment>) {
        if (dtos.isEmpty()) return

        val columns = listOf(
            "id", "project_name", "name", "origin_locations", "custom_fields", "origin_content", "translation_issues",
            "created", "last_updated", "source_path", "target_folder", "attachment_type", "skip", "metadata", "target_image_id"
        )
        val sql = createSql(columns, dtos.size)
        val now = Clock.System.now()

        upsertBatchInternal(dtos) {
            val stmt = it.prepareStatement(sql)
            var index = 1
            dtos.forEach { dto ->
                val existingItem = find(dto.id)

                if (existingItem == null) {
                    statusTrackingRepository.active(dto.id, ResourceType.Attachment)
                }

                stmt.setString(index++, dto.id)
                stmt.setString(index++, this@AttachmentRepository.projectName)
                stmt.setString(index++, dto.name)
                stmt.setArray(index++, it.createArrayOf("text", existingItem?.originLocations.concat(dto.originLocations).distinct().toTypedArray()))
                stmt.setObject(index++, Json.encodeToString(dto.customFields.inner), Types.OTHER)
                stmt.setString(index++, dto.originContent)
                stmt.setObject(index++, Json.encodeToString(dto.translationIssues), Types.OTHER)
                stmt.setTimestamp(index++, java.sql.Timestamp.from((existingItem?.created ?: now).toJavaInstant()))
                stmt.setTimestamp(index++, java.sql.Timestamp.from(now.toJavaInstant()))
                stmt.setString(index++, dto.sourcePath)
                stmt.setString(index++, dto.targetFolder)
                stmt.setString(index++, dto.attachmentType.name)
                stmt.setObject(index++, Json.encodeToString(dto.skip), Types.OTHER)
                stmt.setObject(index++, Json.encodeToString<List<MetadataEntry>>(dto.metadata), Types.OTHER)
                stmt.setString(index++, dto.targetImageId)
            }

            stmt.executeUpdate()
        }
    }
}

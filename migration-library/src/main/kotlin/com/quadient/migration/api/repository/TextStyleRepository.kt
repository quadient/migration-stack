package com.quadient.migration.api.repository

import com.quadient.migration.api.ProjectName
import com.quadient.migration.api.dto.migrationmodel.CustomFieldMap
import com.quadient.migration.api.dto.migrationmodel.MigrationObject
import com.quadient.migration.api.dto.migrationmodel.TextStyle
import com.quadient.migration.api.dto.migrationmodel.TextStyleDefinition
import com.quadient.migration.api.dto.migrationmodel.TextStyleRef
import com.quadient.migration.persistence.table.DocumentObjectTable
import com.quadient.migration.persistence.table.TextStyleTable
import com.quadient.migration.service.deploy.utility.ResourceType
import com.quadient.migration.tools.concat
import kotlin.time.Clock
import org.jetbrains.exposed.v1.core.ResultRow
import kotlin.time.toJavaInstant
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.v1.core.eq
import java.sql.Types
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.upsertReturning
import kotlin.collections.map

class TextStyleRepository(projectName: ProjectName, private val statusTrackingRepository: StatusTrackingRepository) :
    Repository<TextStyle>(TextStyleTable, projectName.name) {

    override fun fromDb(row: ResultRow): TextStyle {
        val definitionEntity = row[TextStyleTable.definition]
        val definition = TextStyleDefinition(
            fontFamily = definitionEntity.fontFamily,
            foregroundColor = definitionEntity.foregroundColor,
            size = definitionEntity.size,
            bold = definitionEntity.bold,
            italic = definitionEntity.italic,
            underline = definitionEntity.underline,
            strikethrough = definitionEntity.strikethrough,
            superOrSubscript = definitionEntity.superOrSubscript,
            interspacing = definitionEntity.interspacing,
        )

        return TextStyle(
            id = row[TextStyleTable.id].value,
            name = row[TextStyleTable.name],
            originLocations = row[TextStyleTable.originLocations],
            customFields = CustomFieldMap(row[TextStyleTable.customFields].toMutableMap()),
            originContent = row[TextStyleTable.originContent],
            translationIssues = row[TextStyleTable.translationIssues],
            lastUpdated = row[TextStyleTable.lastUpdated],
            created = row[TextStyleTable.created],
            definition = definition,
            targetId = row[TextStyleTable.targetId]?.let { TextStyleRef(it) },
        )
    }

    override fun findUsages(id: String): List<MigrationObject> {
        return transaction {
            DocumentObjectTable.selectAll().where { DocumentObjectTable.projectName eq projectName }
                .map { DocumentObjectTable.fromResultRow(it) }
                .filter { it.collectRefs().any { it.id == id } }
                .distinct()
        }
    }

    override fun upsert(dto: TextStyle) {
        upsertInternal {
            val existingItem = table.selectAll().where(filter(dto.id)).firstOrNull()?.let(::fromDb)

            val now = Clock.System.now()

            if (existingItem == null) {
                statusTrackingRepository.active(dto.id, ResourceType.TextStyle)
            }

            table.upsertReturning(table.id, table.projectName) {
                it[TextStyleTable.id] = dto.id
                it[TextStyleTable.projectName] = this@TextStyleRepository.projectName
                it[TextStyleTable.name] = dto.name
                it[TextStyleTable.originLocations] = existingItem?.originLocations.concat(dto.originLocations).distinct()
                it[TextStyleTable.customFields] = dto.customFields.inner
                it[TextStyleTable.originContent] = dto.originContent
                it[TextStyleTable.translationIssues] = dto.translationIssues
                it[TextStyleTable.definition] = dto.definition.toDb()
                it[TextStyleTable.targetId] = dto.targetId?.id
                it[TextStyleTable.created] = existingItem?.created ?: now
                it[TextStyleTable.lastUpdated] = now
            }.first()
        }
    }

    override fun upsertBatch(dtos: Collection<TextStyle>) {
        if (dtos.isEmpty()) return

        val columns = listOf(
            "id", "project_name", "name", "origin_locations", "custom_fields", "origin_content", "translation_issues",
            "created", "last_updated", "definition", "target_id"
        )
        val sql = createSql(columns, dtos.size)
        val now = Clock.System.now()

        upsertBatchInternal(dtos) {
            val stmt = it.prepareStatement(sql)
            var index = 1
            dtos.forEach { dto ->
                val existingItem = find(dto.id)

                if (existingItem == null) {
                    statusTrackingRepository.active(dto.id, ResourceType.TextStyle)
                }

                stmt.setString(index++, dto.id)
                stmt.setString(index++, this@TextStyleRepository.projectName)
                stmt.setString(index++, dto.name)
                stmt.setArray(index++, it.createArrayOf("text", existingItem?.originLocations.concat(dto.originLocations).distinct().toTypedArray()))
                stmt.setObject(index++, Json.encodeToString(dto.customFields.inner), Types.OTHER)
                stmt.setString(index++, dto.originContent)
                stmt.setObject(index++, Json.encodeToString(dto.translationIssues), Types.OTHER)
                stmt.setTimestamp(index++, java.sql.Timestamp.from((existingItem?.created ?: now).toJavaInstant()))
                stmt.setTimestamp(index++, java.sql.Timestamp.from(now.toJavaInstant()))
                stmt.setObject(index++, Json.encodeToString(dto.definition.toDb()), Types.OTHER)
                stmt.setString(index++, dto.targetId?.id)
            }

            stmt.executeUpdate()
        }
    }
}

package com.quadient.migration.api.repository

import StatusTrackingInternalRepository
import com.quadient.migration.api.InspireOutput
import com.quadient.migration.api.ProjectName
import com.quadient.migration.api.dto.migrationmodel.StatusTracking
import com.quadient.migration.data.Active
import com.quadient.migration.data.Deployed
import com.quadient.migration.data.Error
import com.quadient.migration.data.StatusEvent
import com.quadient.migration.service.deploy.utility.ResourceType
import com.quadient.migration.shared.IcmPath
import kotlin.time.Instant
import kotlin.uuid.Uuid
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

class StatusTrackingRepository(projectName: ProjectName) {
    val internalRepository = StatusTrackingInternalRepository(projectName.name)

    fun listAll(): List<StatusTracking> {
        return transaction { internalRepository.listAll().map { it.toDto() } }
    }

    fun find(id: String, resourceType: ResourceType): StatusTracking? {
        return transaction { internalRepository.find(id, resourceType)?.toDto() }
    }

    fun findLastEvent(id: String, resourceType: ResourceType): StatusEvent? {
        return transaction { find(id, resourceType)?.statusEvents?.lastOrNull() }
    }

    fun findEventsRelevantToOutput(id: String, resourceType: ResourceType, output: InspireOutput): List<StatusEvent> {
        return transaction { internalRepository.findEventsRelevantToOutput(id, resourceType, output) }
    }

    fun findLastEventRelevantToOutput(id: String, resourceType: ResourceType, output: InspireOutput): StatusEvent? {
        return transaction { internalRepository.findLastEventRelevantToOutput(id, resourceType, output) }
    }

    fun active(id: String, resourceType: ResourceType, data: Map<String, String> = emptyMap()): StatusTracking {
        return transaction { upsert(id, resourceType, Active(data = data)) }
    }

    fun activeIfUntracked(id: String, resourceType: ResourceType, data: Map<String, String> = emptyMap()): StatusTracking? {
        return transaction {
            if (internalRepository.find(id, resourceType) != null) null else active(id, resourceType, data)
        }
    }

    fun activeIfNotActive(id: String, resourceType: ResourceType, data: Map<String, String> = emptyMap()): StatusTracking? {
        return transaction {
            val lastEvent = internalRepository.find(id, resourceType)?.statusEvents?.lastOrNull()
            if (lastEvent is Active) null else active(id, resourceType, data)
        }
    }

    fun error(
        id: String,
        deploymentId: Uuid,
        timestamp: Instant,
        resourceType: ResourceType,
        icmPath: IcmPath?,
        output: InspireOutput,
        message: String,
        data: Map<String, String> = emptyMap(),
    ): StatusTracking {
        return upsert(id, resourceType, Error(deploymentId, timestamp, output, icmPath, message, data))
    }

    fun deployed(
        id: String,
        deploymentId: String,
        timestamp: Long,
        resourceType: ResourceType,
        icmPath: IcmPath?,
        output: InspireOutput,
        data: Map<String, String> = emptyMap(),
    ): StatusTracking {
        return deployed(
            id,
            Uuid.parse(deploymentId),
            Instant.fromEpochMilliseconds(timestamp),
            resourceType,
            icmPath,
            output,
            data
        )
    }

    fun deployed(
        id: String,
        deploymentId: Uuid,
        timestamp: Instant,
        resourceType: ResourceType,
        icmPath: IcmPath?,
        output: InspireOutput,
        data: Map<String, String> = emptyMap(),
        warnings: List<String> = emptyList(),
    ): StatusTracking {
        return upsert(id, resourceType, Deployed(deploymentId, timestamp, output, icmPath, data, warnings))
    }

    fun upsert(id: String, resourceType: ResourceType, event: StatusEvent): StatusTracking {
        return transaction { internalRepository.upsert(id, resourceType, event).toDto() }
    }

    fun deleteAll() {
        return transaction { internalRepository.deleteAll() }
    }
}
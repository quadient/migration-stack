package com.quadient.migration.service.deploy.utility

import com.quadient.migration.api.InspireOutput
import com.quadient.migration.api.repository.StatusTrackingRepository
import com.quadient.migration.shared.DocumentObjectType
import com.quadient.migration.shared.IcmPath
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.Uuid

data class DeploymentResult(
    val deploymentId: Uuid,
    val deployed: MutableList<DeploymentInfo> = mutableListOf(),
    val errors: MutableList<DeploymentError> = mutableListOf(),
    val warnings: MutableList<DeploymentWarning> = mutableListOf(),
) {
    fun mergeWith(result: DeploymentResult) {
        this.deployed.addAll(result.deployed)
        this.errors.addAll(result.errors)
        this.warnings.addAll(result.warnings)
    }

    operator fun plusAssign(result: DeploymentResult) = mergeWith(result)
}

data class DeploymentInfo(
    val id: String,
    val type: ResourceType,
    val targetPath: IcmPath,
)

enum class ResourceType {
    DocumentObject, Image, Attachment, TextStyle, ParagraphStyle, DisplayRule, BaseTemplate, VariableStructure
}

data class DeploymentError(val id: String, val message: String)
data class DeploymentWarning(val id: String, val message: String, val deployed: Boolean = false)

interface ResultTracker {
    val deploymentResult: DeploymentResult
    val deploymentId: Uuid
    val timestamp: Instant

    fun deployedDocumentObject(id: String, icmPath: IcmPath, type: DocumentObjectType)
    fun deployedImage(id: String, icmPath: IcmPath)
    fun errorDocumentObject(id: String, icmPath: IcmPath, type: DocumentObjectType, message: String)
    fun errorImage(id: String, icmPath: IcmPath?, message: String)
    fun warningImage(id: String, icmPath: IcmPath?, message: String)
    fun deployedAttachment(id: String, icmPath: IcmPath)
    fun errorAttachment(id: String, icmPath: IcmPath?, message: String)
    fun warningAttachment(id: String, icmPath: IcmPath?, message: String)
    fun deployedDisplayRule(id: String, targetPath: IcmPath)
    fun warningDisplayRule(id: String, path: IcmPath, message: String)
    fun errorDisplayRule(id: String, path: IcmPath, message: String)
    fun deployedBaseTemplate(id: String, targetPath: IcmPath, warnings: List<String> = emptyList())
    fun errorBaseTemplate(id: String, targetPath: IcmPath?, message: String)
    fun deployedDataDefinition(id: String, targetPath: IcmPath)
    fun errorDataDefinition(id: String, targetPath: IcmPath?, message: String)
}

class ResultTrackerImpl(
    private val statusTrackingRepository: StatusTrackingRepository?,
    private val inspireOutput: InspireOutput,
    override val deploymentResult: DeploymentResult,
    override val deploymentId: Uuid = Uuid.random(),
    override val timestamp: Instant = Clock.System.now(),
) : ResultTracker{
    override fun deployedDataDefinition(id: String, targetPath: IcmPath) {
        statusTrackingRepository?.deployed(
            id, deploymentId, timestamp, ResourceType.VariableStructure, targetPath, inspireOutput
        )
        deploymentResult.deployed.add(DeploymentInfo(id, ResourceType.VariableStructure, targetPath))
    }

    override fun errorDataDefinition(id: String, targetPath: IcmPath?, message: String) {
        statusTrackingRepository?.error(
            id, deploymentId, timestamp, ResourceType.VariableStructure, targetPath, inspireOutput, message
        )
        deploymentResult.errors.add(DeploymentError(id, message))
    }

    constructor(
        statusTrackingRepository: StatusTrackingRepository?,
        inspireOutput: InspireOutput,
        deploymentId: Uuid = Uuid.random(),
        timestamp: Instant = Clock.System.now(),
    ) : this(statusTrackingRepository, inspireOutput, DeploymentResult(deploymentId), deploymentId, timestamp) {
    }

    override fun deployedDocumentObject(id: String, icmPath: IcmPath, type: DocumentObjectType) {
        statusTrackingRepository?.deployed(
            id = id,
            deploymentId = deploymentId,
            timestamp = timestamp,
            resourceType = ResourceType.DocumentObject,
            output = inspireOutput,
            icmPath = icmPath,
            data = mapOf("type" to type.toString())
        )
        deploymentResult.deployed.add(DeploymentInfo(id, ResourceType.DocumentObject, icmPath))
    }

    override fun deployedImage(id: String, icmPath: IcmPath) {
        statusTrackingRepository?.deployed(
            id = id,
            deploymentId = deploymentId,
            timestamp = timestamp,
            resourceType = ResourceType.Image,
            output = inspireOutput,
            icmPath = icmPath,
        )
        deploymentResult.deployed.add(DeploymentInfo(id, ResourceType.Image, icmPath))
    }

    override fun errorDocumentObject(id: String, icmPath: IcmPath, type: DocumentObjectType, message: String) {
        statusTrackingRepository?.error(
            id = id,
            deploymentId = deploymentId,
            timestamp = timestamp,
            resourceType = ResourceType.DocumentObject,
            output = inspireOutput,
            icmPath = icmPath,
            message = message,
            data = mapOf("type" to type.toString())
        )
        deploymentResult.errors.add(DeploymentError(id, message))
    }

    override fun errorImage(id: String, icmPath: IcmPath?, message: String) {
        statusTrackingRepository?.error(
            id = id,
            deploymentId = deploymentId,
            timestamp = timestamp,
            resourceType = ResourceType.Image,
            output = inspireOutput,
            icmPath = icmPath,
            message = message,
        )
        deploymentResult.errors.add(DeploymentError(id, message))
    }

    override fun warningImage(id: String, icmPath: IcmPath?, message: String) {
        statusTrackingRepository?.error(
            id = id,
            deploymentId = deploymentId,
            timestamp = timestamp,
            resourceType = ResourceType.Image,
            output = inspireOutput,
            icmPath = icmPath,
            message = message,
        )
        deploymentResult.warnings.add(DeploymentWarning(id, message))
    }

    override fun deployedAttachment(id: String, icmPath: IcmPath) {
        statusTrackingRepository?.deployed(
            id = id,
            deploymentId = deploymentId,
            timestamp = timestamp,
            resourceType = ResourceType.Attachment,
            output = inspireOutput,
            icmPath = icmPath,
        )
        deploymentResult.deployed.add(DeploymentInfo(id, ResourceType.Attachment, icmPath))
    }

    override fun errorAttachment(id: String, icmPath: IcmPath?, message: String) {
        statusTrackingRepository?.error(
            id = id,
            deploymentId = deploymentId,
            timestamp = timestamp,
            resourceType = ResourceType.Attachment,
            output = inspireOutput,
            icmPath = icmPath,
            message = message,
        )
        deploymentResult.errors.add(DeploymentError(id, message))
    }

    override fun warningAttachment(id: String, icmPath: IcmPath?, message: String) {
        statusTrackingRepository?.error(
            id = id,
            deploymentId = deploymentId,
            timestamp = timestamp,
            resourceType = ResourceType.Attachment,
            output = inspireOutput,
            icmPath = icmPath,
            message = message,
        )
        deploymentResult.warnings.add(DeploymentWarning(id, message))
    }

    override fun deployedDisplayRule(id: String, targetPath: IcmPath) {
        statusTrackingRepository?.deployed(
            id = id,
            deploymentId = deploymentId,
            timestamp = timestamp,
            resourceType = ResourceType.DisplayRule,
            output = inspireOutput,
            icmPath = targetPath,
        )
        deploymentResult.deployed.add(DeploymentInfo(id, ResourceType.DisplayRule, targetPath))
    }

    override fun warningDisplayRule(id: String, path: IcmPath, message: String) {
        statusTrackingRepository?.error(
            id = id,
            deploymentId = deploymentId,
            timestamp = timestamp,
            resourceType = ResourceType.DisplayRule,
            output = inspireOutput,
            icmPath = path,
            message = message,
        )
        deploymentResult.warnings.add(DeploymentWarning(id, message))
    }

    override fun errorDisplayRule(id: String, path: IcmPath, message: String) {
        statusTrackingRepository?.error(
            id = id,
            deploymentId = deploymentId,
            timestamp = timestamp,
            resourceType = ResourceType.DisplayRule,
            output = inspireOutput,
            icmPath = path,
            message = message,
        )
        deploymentResult.errors.add(DeploymentError(id, message))
    }

    override fun deployedBaseTemplate(id: String, targetPath: IcmPath, warnings: List<String>) {
        statusTrackingRepository?.deployed(
            id = id,
            deploymentId = deploymentId,
            timestamp = timestamp,
            resourceType = ResourceType.BaseTemplate,
            output = inspireOutput,
            icmPath = targetPath,
            warnings = warnings,
        )
        deploymentResult.deployed.add(DeploymentInfo(id, ResourceType.BaseTemplate, targetPath))
        warnings.forEach { deploymentResult.warnings.add(DeploymentWarning(id, it, deployed = true)) }
    }

    override fun errorBaseTemplate(id: String, targetPath: IcmPath?, message: String) {
        statusTrackingRepository?.error(
            id = id,
            deploymentId = deploymentId,
            timestamp = timestamp,
            resourceType = ResourceType.BaseTemplate,
            output = inspireOutput,
            icmPath = targetPath,
            message = message,
        )
        deploymentResult.errors.add(DeploymentError(id, message))
    }
}

package com.quadient.migration.service.deploy

import com.quadient.migration.api.ProjectConfig
import com.quadient.migration.api.repository.StatusTrackingRepository
import com.quadient.migration.data.Active
import com.quadient.migration.data.Deployed
import com.quadient.migration.api.dto.migrationmodel.BaseTemplate
import com.quadient.migration.api.dto.migrationmodel.DisplayRuleRef
import com.quadient.migration.api.dto.migrationmodel.DocumentObject
import com.quadient.migration.api.dto.migrationmodel.DocumentObjectRef
import com.quadient.migration.api.dto.migrationmodel.Attachment
import com.quadient.migration.api.dto.migrationmodel.AttachmentRef
import com.quadient.migration.api.dto.migrationmodel.BaseTemplateRef
import com.quadient.migration.api.dto.migrationmodel.DisplayRule
import com.quadient.migration.api.dto.migrationmodel.Image
import com.quadient.migration.api.dto.migrationmodel.ImageRef
import com.quadient.migration.api.dto.migrationmodel.ParagraphStyleRef
import com.quadient.migration.api.dto.migrationmodel.Ref
import com.quadient.migration.api.dto.migrationmodel.ResourceRef
import com.quadient.migration.api.dto.migrationmodel.TextStyleRef
import com.quadient.migration.api.dto.migrationmodel.VariableRef
import com.quadient.migration.api.dto.migrationmodel.VariableStructureRef
import com.quadient.migration.api.repository.AttachmentRepository
import com.quadient.migration.api.repository.BaseTemplateRepository
import com.quadient.migration.api.repository.DisplayRuleRepository
import com.quadient.migration.api.repository.DocumentObjectRepository
import com.quadient.migration.api.repository.ImageRepository
import com.quadient.migration.api.repository.ParagraphStyleRepository
import com.quadient.migration.api.repository.TextStyleRepository
import com.quadient.migration.api.repository.VariableRepository
import com.quadient.migration.api.repository.VariableStructureRepository
import com.quadient.migration.service.ReadResult
import com.quadient.migration.service.Storage
import com.quadient.migration.service.deploy.utility.ConflictDetector
import com.quadient.migration.service.deploy.utility.ConflictDetectorImpl
import com.quadient.migration.service.deploy.utility.DeploymentError
import com.quadient.migration.service.deploy.utility.DeploymentResult
import com.quadient.migration.service.deploy.utility.MetadataValidator
import com.quadient.migration.service.deploy.utility.MetadataValidatorImpl
import com.quadient.migration.service.deploy.utility.FileNameValidator
import com.quadient.migration.service.deploy.utility.PostProcess
import com.quadient.migration.service.deploy.utility.PostProcessImpl
import com.quadient.migration.service.deploy.utility.ProgressReport
import com.quadient.migration.service.deploy.utility.ProgressReporter
import com.quadient.migration.service.deploy.utility.ProgressReporterImpl
import com.quadient.migration.service.deploy.utility.ResourceType
import com.quadient.migration.service.deploy.utility.ResultTracker
import com.quadient.migration.service.deploy.utility.ResultTrackerImpl
import com.quadient.migration.service.deploy.utility.ValidationResult
import com.quadient.migration.service.inspirebuilder.InspireDocumentObjectBuilder
import com.quadient.migration.service.ResourcePathProvider
import com.quadient.migration.service.deploy.utility.DeployOrder
import com.quadient.migration.service.deploy.utility.DeployOrderImpl
import com.quadient.migration.service.deploy.utility.RefInheritanceService
import com.quadient.migration.service.ipsclient.IpsService
import com.quadient.migration.service.ipsclient.OperationResult
import com.quadient.migration.service.readSafely
import com.quadient.migration.service.resolveAlias
import com.quadient.migration.shared.IcmPath
import com.quadient.migration.shared.ImageType
import com.quadient.migration.shared.toIcmPath
import com.quadient.migration.tools.logger
import kotlin.collections.plus
import kotlin.uuid.Uuid
import com.quadient.migration.data.Error as StatusError

sealed class DeployClient(
    private val projectConfig: ProjectConfig,
    private val metadataValidator: MetadataValidatorImpl,
    private val fileNameValidator: FileNameValidator,
    private val postProcess: PostProcessImpl,
    private val conflictDetector: ConflictDetectorImpl,
    private val progressReporter: ProgressReporterImpl,
    private val deployOrder: DeployOrderImpl,
    private val refInheritanceService: RefInheritanceService,
    private val resourcePathProvider: ResourcePathProvider,
    protected val documentObjectRepository: DocumentObjectRepository,
    protected val imageRepository: ImageRepository,
    protected val attachmentRepository: AttachmentRepository,
    protected val statusTrackingRepository: StatusTrackingRepository,
    protected val textStyleRepository: TextStyleRepository,
    protected val paragraphStyleRepository: ParagraphStyleRepository,
    protected val displayRuleRepository: DisplayRuleRepository,
    protected val variableRepository: VariableRepository,
    protected val variableStructureRepository: VariableStructureRepository,
    protected val baseTemplateRepository: BaseTemplateRepository,
    protected val documentObjectBuilder: InspireDocumentObjectBuilder,
    protected val ipsService: IpsService,
    protected val storage: Storage,
) : MetadataValidator by metadataValidator,
    FileNameValidator by fileNameValidator,
    PostProcess by postProcess,
    ProgressReporter by progressReporter,
    ConflictDetector by conflictDetector,
    DeployOrder by deployOrder
{
    protected val logger by logger()

    abstract fun uploadDocumentObject(obj: DocumentObject, targetPath: IcmPath, wfdXml: String): OperationResult
    abstract fun uploadImage(img: Image, targetPath: IcmPath, data: ByteArray): OperationResult
    abstract fun uploadAttachment(att: Attachment, targetPath: IcmPath, data: ByteArray): OperationResult
    abstract fun uploadDisplayRule(rule: DisplayRule, targetPath: IcmPath, data: ByteArray): OperationResult

    abstract fun getAllDocumentObjectsToDeploy(): List<DocumentObject>
    abstract fun getDocumentObjectsToDeploy(documentObjectIds: List<String>): List<DocumentObject>
    abstract fun getAllBaseTemplatesToDeploy(): List<BaseTemplate>
    abstract fun deployDocumentObjectsInternal(
        documentObjects: List<DocumentObject>,
        tracker: ResultTracker,
        uploadDocumentObject: (DocumentObject, IcmPath, String) -> OperationResult,
        uploadImage: (Image, IcmPath, ByteArray) -> OperationResult,
        uploadAttachment: (Attachment, IcmPath, ByteArray) -> OperationResult,
        uploadDisplayRule: (DisplayRule, IcmPath, ByteArray) -> OperationResult,
    ): DeploymentResult
    abstract fun deployStyles()

    abstract fun shouldIncludeDependency(documentObject: DocumentObject): Boolean

    abstract fun deployBaseTemplates(): DeploymentResult

    open fun deployDataDefinitions(): DeploymentResult =
        error("Data definition deployment is supported only for Interactive output.")

    fun deployDocumentObjects() = deployDocumentObjects(false)
    fun deployDocumentObjects(skipDependencies: Boolean): DeploymentResult {
        val documentObjects = if (projectConfig.getDocumentObjectsToProcess().isNotEmpty()) {
            getDocumentObjectsToDeploy(projectConfig.getDocumentObjectsToProcess())
        } else {
            getAllDocumentObjectsToDeploy()
        }

        val tracker = ResultTrackerImpl(statusTrackingRepository, projectConfig.inspireOutput)
        val ordered = if (skipDependencies) {
            refInheritanceService.apply(deployOrder(documentObjects))
        } else {
            val dependencies = documentObjects.flatMap { findDependencies(it.collectRefs()) }.filter { it.internal != true }
            refInheritanceService.apply(deployOrder((documentObjects + dependencies).toSet().toList()))
        }

        prepareDocumentObjectsDeployment(ordered)
        val result = deployDocumentObjectsInternal(ordered, tracker, ::uploadDocumentObject, ::uploadImage, ::uploadAttachment, ::uploadDisplayRule)

        runPostProcessors(result)

        return result
    }

    protected open fun prepareDocumentObjectsDeployment(documentObjects: List<DocumentObject>) {}

    protected fun DocumentObject.toContentRefs() = ContentRefs(id, collectRefs(), baseTemplate, variableStructureRef)

    protected fun externalDependencies(contents: List<ContentRefs>): List<DocumentObject> {
        val dependencies = contents.flatMap { findDependencies(it.refs) }.filter { it.internal != true }
        return refInheritanceService.apply(deployOrder(dependencies.distinctBy { it.id }))
    }

    protected fun deployImagesAndAttachments(
        contents: List<ContentRefs>,
        tracker: ResultTracker,
        deployImageCb: (Image, IcmPath, ByteArray) -> OperationResult,
        deployAttachmentCb: (Attachment, IcmPath, ByteArray) -> OperationResult,
    ) {
        val allResourceRefs = contents.flatMap {
            try {
                collectResourceRefs(it.refs)
            } catch (e: IllegalStateException) {
                tracker.deploymentResult.errors.add(DeploymentError(it.ownerId, e.message ?: ""))
                emptyList()
            }
        }.map { resolveAlias(it, imageRepository, attachmentRepository) }
         .distinct()

        for (resourceRef in allResourceRefs) {
            when (resourceRef) {
                is ImageRef -> deployImage(resourceRef, tracker, deployImageCb)
                is AttachmentRef -> deployAttachment(resourceRef, tracker, deployAttachmentCb)
            }
        }
    }

    private fun deployImage(
        imageRef: ImageRef,
        tracker: ResultTracker,
        deployImage: (Image, IcmPath, ByteArray) -> OperationResult,
    ) {
        if (!shouldDeployObject(imageRef.id, ResourceType.Image, imageRef.id.toIcmPath(), tracker.deploymentResult)) {
            logger.info("Skipping deployment of '${imageRef.id}' as it is not marked for deployment.")
            return
        }

        val imageModel = imageRepository.find(imageRef.id)
        if (imageModel == null) {
            val message = "Image '${imageRef.id}' not found."
            logger.error(message)
            tracker.errorImage(imageRef.id, null, message)
            return
        }

        val icmImagePath = resourcePathProvider.getImagePath(imageModel)

        val invalidMetadata = imageModel.getInvalidMetadataKeys()
        if (invalidMetadata.isNotEmpty()) {
            logger.error("Failed to deploy '$icmImagePath' due to invalid metadata.")
            val keys = invalidMetadata.joinToString(", ", prefix = "[", postfix = "]")
            val message = "Metadata of image '${imageModel.id}' contains invalid keys: $keys"
            tracker.errorImage(imageModel.id, icmImagePath, message)
            return
        }

        val fileNameError = validateFileName(resourcePathProvider.getImageFileName(imageModel), ResourceType.Image, imageModel.id)
        if (fileNameError != null) {
            logger.error(fileNameError)
            tracker.errorImage(imageModel.id, icmImagePath, fileNameError)
            return
        }

        if (imageModel.imageType == ImageType.Unknown) {
            val message = "Skipping deployment of image '${imageModel.nameOrId()}' due to unknown image type."
            logger.warn(message)
            tracker.warningImage(imageModel.id, icmImagePath, message)
            return
        }

        if (imageModel.skip.skipped) {
            val reason = imageModel.skip.reason?.let { " Reason: $it" } ?: ""
            val message = "Image '${imageModel.nameOrId()}' is skipped.$reason"
            logger.warn(message)
            tracker.warningImage(imageModel.id, icmImagePath, message)
            return
        }

        if (imageModel.sourcePath.isNullOrBlank()) {
            val message = "Skipping deployment of image '${imageModel.nameOrId()}' due to missing source path."
            logger.warn(message)
            tracker.warningImage(imageModel.id, icmImagePath, message)
            return
        }

        logger.debug("Starting deployment of image '${imageModel.nameOrId()}'.")
        val sourcePath = imageModel.sourcePath!!
        val readResult = storage.readSafely(sourcePath)
        if (readResult is ReadResult.Error) {
            val message = "Error while reading image source data: ${readResult.errorMessage}."
            logger.error(message)
            tracker.errorImage(imageModel.id, icmImagePath, message)
            return
        }

        val imageData = (readResult as ReadResult.Success).result
        logger.trace("Loaded image data of size ${imageData.size} from storage.")

        val uploadResult = deployImage(imageModel, icmImagePath, imageData)
        if (uploadResult is OperationResult.Failure) {
            tracker.errorImage(imageModel.id, icmImagePath, uploadResult.message)
            return
        }

        logger.debug("Deployment of image '{}' to '{}' is successful.", imageModel.nameOrId(), icmImagePath)
        tracker.deployedImage(imageModel.id, icmImagePath)
    }

    private fun deployAttachment(
        attachmentRef: AttachmentRef,
        tracker: ResultTracker,
        deployAttachment: (Attachment, IcmPath, ByteArray) -> OperationResult,
        ) {
        if (!shouldDeployObject(attachmentRef.id, ResourceType.Attachment, attachmentRef.id.toIcmPath(), tracker.deploymentResult)) {
            logger.info("Skipping deployment of attachment '${attachmentRef.id}' as it is not marked for deployment.")
            return
        }

        val attachmentModel = attachmentRepository.find(attachmentRef.id)
        if (attachmentModel == null) {
            val message = "Attachment '${attachmentRef.id}' not found."
            logger.error(message)
            tracker.errorAttachment(attachmentRef.id, null, message)
            return
        }

        val icmFilePath = resourcePathProvider.getAttachmentPath(attachmentModel)

        val fileNameError = validateFileName(resourcePathProvider.getAttachmentFileName(attachmentModel), ResourceType.Attachment, attachmentModel.id)
        if (fileNameError != null) {
            logger.error(fileNameError)
            tracker.errorAttachment(attachmentModel.id, icmFilePath, fileNameError)
            return
        }

        if (attachmentModel.skip.skipped) {
            val reason = attachmentModel.skip.reason?.let { " Reason: $it" } ?: ""
            val message = "Attachment '${attachmentModel.nameOrId()}' is skipped.$reason"
            logger.warn(message)
            tracker.warningAttachment(attachmentModel.id, icmFilePath, message)
            return
        }

        if (attachmentModel.sourcePath.isNullOrBlank()) {
            val message = "Skipping deployment of attachment '${attachmentModel.nameOrId()}' due to missing source path."
            logger.warn(message)
            tracker.warningAttachment(attachmentModel.id, icmFilePath, message)
            return
        }

        logger.debug("Starting deployment of attachment '${attachmentModel.nameOrId()}'.")
        val sourcePath = attachmentModel.sourcePath!!
        val readResult = storage.readSafely(sourcePath)
        if (readResult is ReadResult.Error) {
            val message = "Error while reading attachment source data: ${readResult.errorMessage}."
            logger.error(message)
            tracker.errorAttachment(attachmentModel.id, icmFilePath, message)
            return
        }

        val attachmentData = (readResult as ReadResult.Success).result
        logger.trace("Loaded attachment data of size ${attachmentData.size} from storage.")

        val uploadResult = deployAttachment(attachmentModel, icmFilePath, attachmentData)
        if (uploadResult is OperationResult.Failure) {
            tracker.errorAttachment(attachmentModel.id, icmFilePath, uploadResult.message)
            return
        }

        logger.debug("Deployment of attachment '{}' to '{}' is successful.", attachmentModel.nameOrId(), icmFilePath)
        tracker.deployedAttachment(attachmentModel.id, icmFilePath)
    }

    protected fun validateFileName(fileName: String, kind: ResourceType, id: String): String? {
        val forbiddenChars = validate(fileName)
        if (forbiddenChars.isEmpty()) return null

        val chars = forbiddenChars.joinToString(", ", prefix = "[", postfix = "]") { "'$it'" }
        return "File name '$fileName' of '$kind' '$id' contains forbidden characters: $chars"
    }

    protected fun shouldDeployObject(
        id: String, resourceType: ResourceType, targetPath: IcmPath?, deploymentResult: DeploymentResult
    ): Boolean {
        val currentStatus = statusTrackingRepository.findLastEventRelevantToOutput(id, resourceType, projectConfig.inspireOutput)

        return when (currentStatus) {
            null -> {
                logger.error("Not deploying '$targetPath' due to a missing status.")
                deploymentResult.errors.add(DeploymentError(id, "Missing tracked status for $resourceType"))
                false
            }

            is Deployed -> {
                logger.info("Already deployed: '$targetPath'.")
                false
            }

            is Active -> {
                logger.info("Deploying '$targetPath'.")
                true
            }

            is StatusError -> {
                logger.info("Previous run failed '$targetPath' with error: '${currentStatus.error}'. Will now attempt to deploy again.")
                true
            }
        }
    }

    fun progressReport(deployId: Uuid? = null): ProgressReport {
        val documentObjects = if (projectConfig.getDocumentObjectsToProcess().isNotEmpty()) {
            getDocumentObjectsToDeploy(projectConfig.getDocumentObjectsToProcess())
        } else {
            getAllDocumentObjectsToDeploy()
        }
        return createProgressReport(documentObjects, getAllBaseTemplatesToDeploy(), deployId)
    }

    fun validateConflicts(): ValidationResult {
        // Post processors should not run for conflict validation because they modify content in ICM
        val pp = clearPostProcessors()
        try {
            val documentObjects = if (projectConfig.getDocumentObjectsToProcess().isNotEmpty()) {
                getDocumentObjectsToDeploy(projectConfig.getDocumentObjectsToProcess())
            } else {
                getAllDocumentObjectsToDeploy()
            }
            return runConflictValidation(documentObjects, ::deployDocumentObjectsInternal)
        } finally {
            pp.forEach(::addPostProcessor)
        }
    }

    private fun findDependencies(refs: Collection<Ref>): List<DocumentObject> {
        val dependencies = mutableListOf<DocumentObject>()
        refs.forEach { ref ->
            when (ref) {
                is DisplayRuleRef, is TextStyleRef, is ParagraphStyleRef, is VariableRef, is VariableStructureRef, is BaseTemplateRef -> {}
                is ImageRef -> {}
                is AttachmentRef -> {}
                is DocumentObjectRef -> {
                    val model = documentObjectRepository.findOrFail(ref.id)
                    if (shouldIncludeDependency(model)) {
                        dependencies.add(model)
                    }
                    dependencies.addAll(findDependencies(model.collectRefs()))
                }
            }
        }
        return dependencies
    }

    private fun collectResourceRefs(refs: Collection<Ref>): List<ResourceRef> {
        val resources = mutableListOf<ResourceRef>()

        refs.forEach { ref ->
            when (ref) {
                is DisplayRuleRef, is TextStyleRef, is ParagraphStyleRef, is VariableRef, is VariableStructureRef, is BaseTemplateRef -> {}
                is ResourceRef -> resources.add(ref)
                is DocumentObjectRef -> {
                    val model = documentObjectRepository.find(ref.id)
                        ?: error("Unable to collect resource references because inner document object '${ref.id}' was not found.")

                    if (documentObjectBuilder.shouldIncludeInternalDependency(model)) {
                        resources.addAll(collectResourceRefs(model.collectRefs()))
                    }
                }
            }
        }

        return resources
    }
}

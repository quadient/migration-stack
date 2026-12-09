package com.quadient.migration.service.deploy

import com.quadient.migration.api.ProjectConfig
import com.quadient.migration.api.InspireOutput
import com.quadient.migration.api.repository.StatusTrackingRepository
import com.quadient.migration.api.dto.migrationmodel.BaseTemplate
import com.quadient.migration.api.dto.migrationmodel.DocumentObject
import com.quadient.migration.api.dto.migrationmodel.Attachment
import com.quadient.migration.api.dto.migrationmodel.AttachmentRef
import com.quadient.migration.api.dto.migrationmodel.BaseTemplateLocation
import com.quadient.migration.api.dto.migrationmodel.BaseTemplateRef
import com.quadient.migration.api.dto.migrationmodel.CustomFieldMap
import com.quadient.migration.api.dto.migrationmodel.DisplayRule
import com.quadient.migration.api.dto.migrationmodel.DisplayRuleRef
import com.quadient.migration.api.dto.migrationmodel.DocumentObjectRef
import com.quadient.migration.api.dto.migrationmodel.Image
import com.quadient.migration.api.dto.migrationmodel.ImageRef
import com.quadient.migration.api.dto.migrationmodel.ParagraphStyleRef
import com.quadient.migration.api.dto.migrationmodel.Ref
import com.quadient.migration.api.dto.migrationmodel.RefValidatable
import com.quadient.migration.api.dto.migrationmodel.TextStyleRef
import com.quadient.migration.api.dto.migrationmodel.VariableRef
import com.quadient.migration.api.dto.migrationmodel.VariableStructure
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
import com.quadient.migration.persistence.table.DocumentObjectTable
import com.quadient.migration.service.Storage
import com.quadient.migration.service.deploy.utility.DeploymentError
import com.quadient.migration.service.deploy.utility.DeploymentResult
import com.quadient.migration.service.deploy.utility.MetadataValidatorImpl
import com.quadient.migration.service.deploy.utility.FileNameValidator
import com.quadient.migration.service.deploy.utility.PostProcessImpl
import com.quadient.migration.service.deploy.utility.ResourceType
import com.quadient.migration.service.deploy.utility.ResultTracker
import com.quadient.migration.service.deploy.utility.ResultTrackerImpl
import com.quadient.migration.service.ResourcePathProvider
import com.quadient.migration.service.deploy.utility.ConflictDetectorImpl
import com.quadient.migration.service.deploy.utility.DeployOrderImpl
import com.quadient.migration.service.deploy.utility.RefInheritanceServiceImpl
import com.quadient.migration.service.deploy.utility.ProgressReporterImpl
import com.quadient.migration.service.inspirebuilder.InspireDocumentObjectBuilder
import com.quadient.migration.service.inspirebuilder.BaseTemplateContentResolver
import com.quadient.migration.service.inspirebuilder.InspireBaseTemplateBuilder
import com.quadient.migration.service.inspirebuilder.InspireVariableStructureBuilder
import com.quadient.migration.service.ipsclient.IpsService
import com.quadient.migration.service.ipsclient.OperationResult
import com.quadient.migration.service.resolveTarget
import com.quadient.migration.shared.Categorization
import com.quadient.migration.shared.IcmPath
import com.quadient.migration.shared.Jrd
import com.quadient.migration.shared.DocumentObjectType
import com.quadient.migration.shared.IcmFileMetadata
import com.quadient.migration.shared.IcmMetadata
import com.quadient.migration.shared.MetadataPrimitive
import com.quadient.migration.shared.MetadataValue
import com.quadient.migration.shared.toIcmPath
import com.quadient.migration.tools.partitionByType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Clock
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.json.extract
import kotlin.collections.plus
import kotlin.uuid.Uuid

open class InteractiveDeployClient(
    private val projectConfig: ProjectConfig,
    protected val resourcePathProvider: ResourcePathProvider,
    metadataValidator: MetadataValidatorImpl,
    fileNameValidator: FileNameValidator,
    postProcess: PostProcessImpl,
    conflictDetector: ConflictDetectorImpl,
    progressReporter: ProgressReporterImpl,
    deployOrder: DeployOrderImpl,
    refInheritanceService: RefInheritanceServiceImpl,
    documentObjectRepository: DocumentObjectRepository,
    imageRepository: ImageRepository,
    attachmentRepository: AttachmentRepository,
    statusTrackingRepository: StatusTrackingRepository,
    textStyleRepository: TextStyleRepository,
    paragraphStyleRepository: ParagraphStyleRepository,
    displayRuleRepository: DisplayRuleRepository,
    variableRepository: VariableRepository,
    variableStructureRepository: VariableStructureRepository,
    baseTemplateRepository: BaseTemplateRepository,
    documentObjectBuilder: InspireDocumentObjectBuilder,
    protected val baseTemplateBuilder: InspireBaseTemplateBuilder,
    ipsService: IpsService,
    storage: Storage,
    private val inspireVariableStructureBuilder: InspireVariableStructureBuilder,
    protected val baseTemplateContentResolver: BaseTemplateContentResolver,
) : DeployClient(
    projectConfig,
    metadataValidator,
    fileNameValidator,
    postProcess,
    conflictDetector,
    progressReporter,
    deployOrder,
    refInheritanceService,
    resourcePathProvider,
    documentObjectRepository,
    imageRepository,
    attachmentRepository,
    statusTrackingRepository,
    textStyleRepository,
    paragraphStyleRepository,
    displayRuleRepository,
    variableRepository,
    variableStructureRepository,
    baseTemplateRepository,
    documentObjectBuilder,
    ipsService,
    storage,
) {
    private val styleDefinitionMaster =
        "icm://Interactive/${projectConfig.interactiveTenant}/CompanyStyles/StyleDefinition.wfd".toIcmPath()

    init {
        addPostProcessor { deploymentResult ->
            val allowedTypes = listOf(
                ResourceType.DocumentObject,
                ResourceType.Image,
                ResourceType.Attachment,
                ResourceType.DisplayRule
            ).toTypedArray()
            val meta = postProcess.prepareData("metadata", deploymentResult, *allowedTypes) { info, obj ->
                val metadata = when (obj) {
                    is DocumentObject -> obj.metadata
                    is Image -> obj.metadata
                    is DisplayRule -> obj.metadata
                    is Attachment -> obj.metadata
                    else -> emptyList()
                }

                val (icmMetadata, categorizations) = metadata.partitionByType<IcmMetadata, Categorization>()
                val assignedCategorizations = categorizations.map { it.name }

                val cats = categorizations.flatMap { cat ->
                    cat.fields.map { field ->
                        "${cat.name}_${field.key}" to MetadataValue(field.value.map { it.toMetadataPrimitive() })
                    }
                }.toMap().toMutableMap()

                if (assignedCategorizations.isNotEmpty()) {
                    cats["Assigned Categorizations"] = MetadataValue(assignedCategorizations.map(MetadataPrimitive::Str))
                }

                val result = icmMetadata.associate { it.key to MetadataValue(it.value) } + cats
                if (result.isEmpty()) {
                    null
                } else {
                    IcmFileMetadata(path = info.targetPath.toString(), metadata = result)
                }
            }.toList()

            logger.debug("Writing metadata for ${meta.size} deployed document objects.")
            ipsService.writeMetadata(meta)
            logger.debug("Finished writing metadata for deployed document objects.")
        }

        addPostProcessor { deploymentResult ->
            val approvalResult = ipsService.setProductionApprovalState(deploymentResult.deployed.map { it.targetPath })
            if (approvalResult == OperationResult.Success) {
                logger.debug("Setting of production approval state to ${deploymentResult.deployed.size} document objects is successful.")
            } else {
                logger.error("Failed to set production approval state to document objects.")
            }
        }
    }

    override fun uploadDocumentObject(obj: DocumentObject, targetPath: IcmPath, wfdXml: String): OperationResult {
        val baseTemplate = resourcePathProvider.getBaseTemplateFullPath(obj.baseTemplate, baseTemplateRepository::findOrFail)
        val runCommandType = obj.type.toRunCommandType()

        val languages = documentObjectBuilder.collectLanguages(obj)
        if (languages.none { it != projectConfig.defaultLanguage }) {
            return ipsService.deployJld(
                baseTemplate = baseTemplate,
                type = runCommandType,
                moduleName = "DocumentLayout",
                xmlContent = wfdXml,
                outputPath = targetPath
            )
        }

        val jld = runCatching { ipsService.extractJld(baseTemplate, runCommandType, wfdXml).toString(Charsets.UTF_8) }
            .getOrElse { return OperationResult.Failure(it.message ?: "Failed to extract JLD for '$targetPath'.") }
        val jldWithLanguages = runCatching { addLanguagesToJld(jld, languages) }.getOrElse {
            return OperationResult.Failure("Failed to register languages $languages in JLD for '$targetPath': ${it.message}")
        }

        return ipsService.tryUpload(targetPath, jldWithLanguages.toByteArray(Charsets.UTF_8))
    }

    internal fun addLanguagesToJld(jld: String, languages: List<String>): String {
        val definitionKey = "InteractivePlusJsonDefinition"
        val customPropertiesKey = "CustomProperties"
        val languagesKey = "Languages"

        val root = Json.parseToJsonElement(jld.removePrefix("﻿")).jsonObject
        val definition = root[definitionKey] as? JsonObject
            ?: throw IllegalArgumentException("JLD does not contain '$definitionKey'.")
        val customProperties = definition[customPropertiesKey] as? JsonObject ?: JsonObject(emptyMap())

        val registered = (customProperties[languagesKey] as? JsonArray)?.map { it.jsonPrimitive.content } ?: emptyList()
        val merged = (registered + languages).distinct()
        if (merged == registered) return jld

        val updatedCustomProperties = JsonObject(customProperties + (languagesKey to JsonArray(merged.map(::JsonPrimitive))))
        val updatedDefinition = JsonObject(definition + (customPropertiesKey to updatedCustomProperties))
        return Json.encodeToString(JsonObject.serializer(), JsonObject(root + (definitionKey to updatedDefinition)))
    }

    override fun uploadImage(img: Image, targetPath: IcmPath, data: ByteArray): OperationResult {
        return ipsService.tryUpload(targetPath, data)
    }

    override fun uploadAttachment(att: Attachment, targetPath: IcmPath, data: ByteArray): OperationResult {
        return ipsService.tryUpload(targetPath, data)
    }

    override fun uploadDisplayRule(rule: DisplayRule, targetPath: IcmPath, data: ByteArray): OperationResult {
        return ipsService.tryUpload(targetPath, data)
    }

    override fun shouldIncludeDependency(documentObject: DocumentObject): Boolean {
        return documentObject.internal != true && !documentObject.skip.skipped
    }

    override fun deployDataDefinitions(): DeploymentResult {
        check(projectConfig.inspireOutput == InspireOutput.Interactive) {
            "Data definition deployment is supported only for Interactive output."
        }
        val tracker = ResultTrackerImpl(statusTrackingRepository, projectConfig.inspireOutput)
        val definitions = variableStructureRepository.listAll()
        logger.info("Found ${definitions.size} data definition(s) in the repository.")

        for (structure in definitions) {
            val targetPath = resourcePathProvider.getDataDefinitionPath(structure)

            if (!shouldDeployObject(structure.id, ResourceType.VariableStructure, targetPath, tracker.deploymentResult)) {
                logger.info("Skipping deployment of '${structure.id}' as it is not marked for deployment.")
                continue
            }

            val fileNameError = validateFileName(
                structure.nameOrId(), ResourceType.VariableStructure, structure.id
            )
            if (fileNameError != null) {
                logger.error(fileNameError)
                tracker.errorDataDefinition(structure.id, targetPath, fileNameError)
                continue
            }

            try {
                val wfdXml = inspireVariableStructureBuilder.buildDataDefinition(structure)
                when (val result = ipsService.deployDataDefinition(
                    resourcePathProvider.getDataDefinitionSourceTemplatePath(), wfdXml, targetPath
                )) {
                    OperationResult.Success -> {
                        logger.debug("Deployment of data definition '${structure.nameOrId()}' to $targetPath is successful.")
                        tracker.deployedDataDefinition(structure.id, targetPath)
                    }
                    is OperationResult.Failure -> {
                        logger.error("Failed to deploy data definition '${structure.nameOrId()}' to $targetPath: ${result.message}")
                        tracker.errorDataDefinition(structure.id, targetPath, result.message)
                    }
                }
            } catch (e: Exception) {
                val message = "Failed to deploy data definition '${structure.nameOrId()}' to $targetPath."
                logger.error(message, e)
                tracker.errorDataDefinition(structure.id, targetPath, e.message ?: message)
            }
        }
        runPostProcessors(tracker.deploymentResult)
        return tracker.deploymentResult
    }

    override fun deployBaseTemplates(): DeploymentResult {
        val tracker = ResultTrackerImpl(statusTrackingRepository, projectConfig.inspireOutput)

        val baseTemplates = getAllBaseTemplatesToDeploy()
        logger.info("Found ${baseTemplates.size} base template(s) in the repository.")

        for (baseTemplate in baseTemplates) {
            val targetPath = resourcePathProvider.getBaseTemplatePath(baseTemplate)

            if (!shouldDeployObject(baseTemplate.id, ResourceType.BaseTemplate, targetPath, tracker.deploymentResult)) {
                logger.info("Skipping deployment of '${baseTemplate.id}' as it is not marked for deployment.")
                continue
            }

            val fileNameError = validateFileName(resourcePathProvider.getBaseTemplateFileName(baseTemplate), ResourceType.BaseTemplate, baseTemplate.id)
            if (fileNameError != null) {
                logger.error(fileNameError)
                tracker.errorBaseTemplate(baseTemplate.id, targetPath, fileNameError)
                continue
            }

            val contents = baseTemplateContentResolver.resolve(baseTemplate)
            val warnings = contents.flatMap { it.warnings }
            warnings.forEach { logger.warn(it) }

            val wfdXml = try {
                baseTemplateBuilder.buildBaseTemplate(baseTemplate, contents)
            } catch (e: Exception) {
                val message = "Failed to build base template '${baseTemplate.nameOrId()}': ${e.message}"
                logger.error(message)
                tracker.errorBaseTemplate(baseTemplate.id, targetPath, message)
                continue
            }

            val contentRefs = listOf(
                ContentRefs(
                    baseTemplate.id,
                    contents.flatMap { it.content }.flatMap { (it as? RefValidatable)?.collectRefs().orEmpty() },
                    BaseTemplateRef(baseTemplate.id),
                    baseTemplate.variableStructureRef,
                )
            )
            deployImagesAndAttachments(contentRefs, tracker, ::uploadImage, ::uploadAttachment)
            deployDisplayRules(contentRefs, tracker, ::uploadDisplayRule)

            when (val result = ipsService.xml2wfd(wfdXml, targetPath)) {
                is OperationResult.Success -> {
                    logger.debug("Deployment of base template '${baseTemplate.nameOrId()}' to $targetPath is successful.")
                    tracker.deployedBaseTemplate(baseTemplate.id, targetPath, warnings)

                    deployDocumentObjectsInternal(
                        externalDependencies(contentRefs), tracker,
                        ::uploadDocumentObject, ::uploadImage, ::uploadAttachment, ::uploadDisplayRule,
                    )
                }

                is OperationResult.Failure -> {
                    val message = "Failed to deploy base template '${baseTemplate.nameOrId()}' to $targetPath: ${result.message}"
                    logger.error(message)
                    tracker.errorBaseTemplate(baseTemplate.id, targetPath, message)
                }
            }
        }

        runPostProcessors(tracker.deploymentResult)

        return tracker.deploymentResult
    }

    override fun getAllBaseTemplatesToDeploy(): List<BaseTemplate> = baseTemplateRepository.listAll()

    override fun getAllDocumentObjectsToDeploy(): List<DocumentObject> {
        return documentObjectRepository.list(
            (DocumentObjectTable.type inList listOf(
                DocumentObjectType.Template.toString(),
                DocumentObjectType.Block.toString(),
                DocumentObjectType.Section.toString(),
                DocumentObjectType.Snippet.toString(),
                DocumentObjectType.Page.toString()
            ) and DocumentObjectTable.internal.eq(false) and (DocumentObjectTable.skip.extract<String>("skipped") eq "false"))
        )
    }

    override fun getDocumentObjectsToDeploy(documentObjectIds: List<String>): List<DocumentObject> {
        val documentObjects = documentObjectRepository.list(DocumentObjectTable.id inList documentObjectIds)
        val skipped = mutableListOf<String>()
        val internal = mutableListOf<String>()
        for (documentObject in documentObjects) {
            if (documentObject.skip.skipped) {
                skipped.add(documentObject.id)
            }
            if (documentObject.internal == true) {
                internal.add(documentObject.id)
            }
        }

        var error = ""
        val notFoundDocObjects = documentObjectIds.filter { id ->
            documentObjects.none { it.id == id }
        }
        if (notFoundDocObjects.isNotEmpty()) {
            error += "The following document objects were not found: [${notFoundDocObjects.joinToString(", ")}]. "
        }
        if (skipped.isNotEmpty()) {
            error += "The following document objects are skipped: [${skipped.joinToString(", ")}]. "
        }
        if (internal.isNotEmpty()) {
            error += "The following document objects are internal: [${internal.joinToString(", ")}]. "
        }
        require(error.isEmpty()) { error }

        val filteredTypes = listOf(DocumentObjectType.Email, DocumentObjectType.Sms)
        return documentObjects.filter { it.type !in filteredTypes }
    }

    private fun deployDisplayRules(
        contents: List<ContentRefs>,
        tracker: ResultTracker,
        deployDisplayRule: (DisplayRule, IcmPath, ByteArray) -> OperationResult,
    ) {
        val enrichedRules = contents
            .flatMap {
                try {
                    collectExternalDisplayRules(it.refs, it.baseTemplate, it.variableStructureRef)
                } catch (e: IllegalStateException) {
                    tracker.deploymentResult.errors.add(DeploymentError(it.ownerId, e.message ?: ""))
                    emptyList()
                }
            }
            .distinctBy { it.rule.id }

        for (enrichedRule in enrichedRules) {
            val resolvedRule = enrichedRule.rule.resolveTarget(displayRuleRepository::findOrFail)
            val rule = resolvedRule.copy(
                baseTemplate = resolvedRule.baseTemplate ?: enrichedRule.inheritedBaseTemplate,
                variableStructureRef = resolvedRule.variableStructureRef ?: enrichedRule.inheritedVariableStructureRef,
            )
            val targetPath = resourcePathProvider.getDisplayRulePath(rule)

            if (!shouldDeployObject(rule.id, ResourceType.DisplayRule, targetPath, tracker.deploymentResult)) {
                logger.info("Skipping deployment of '${rule.id}' as it is not marked for deployment.")
                continue
            }

            val invalidMetadata = rule.getInvalidMetadataKeys()
            if (invalidMetadata.isNotEmpty()) {
                logger.error("Failed to deploy '$targetPath' due to invalid metadata.")
                val keys = invalidMetadata.joinToString(", ", prefix = "[", postfix = "]")
                val message = "Metadata of display rule '${rule.id}' contains invalid keys: $keys"
                tracker.errorDisplayRule(rule.id, targetPath, message)
                continue
            }

            val fileNameError = validateFileName(resourcePathProvider.getDisplayRuleFileName(rule), ResourceType.DisplayRule, rule.id)
            if (fileNameError != null) {
                logger.error(fileNameError)
                tracker.errorDisplayRule(rule.id, targetPath, fileNameError)
                continue
            }

            val variableStructureId = rule.variableStructureRef?.id ?: projectConfig.defaultVariableStructure
            val variableStructure=
                variableStructureId?.let { variableStructureRepository.findOrFail(it) } ?: VariableStructure(
                    id = "defaultVariableStructure",
                    lastUpdated = Clock.System.now(),
                    created = Clock.System.now(),
                    structure = mutableMapOf(),
                    customFields = CustomFieldMap(),
                    languageVariable = null,
                )

            val findVar = { id: String ->
                variableRepository.find(id) ?: error("Unable to find variable '$id' referenced from display rule '${rule.id}'")
            }

            if (rule.definition?.containsFunction() == true) {
                val message = "External display rule '${rule.id}' contains functions. Will fallback to internal display rule"
                logger.warn(message)
                tracker.warningDisplayRule(rule.id, targetPath, message)
                continue
            }

            val baseTemplatePath = try {
                resourcePathProvider.getBaseTemplateFullPath(
                    rule.baseTemplate,
                    baseTemplateRepository::findOrFail
                ).toMapInteractive(projectConfig.interactiveTenant)
            } catch (e: IllegalStateException) {
                tracker.errorDisplayRule(rule.id, targetPath, e.message ?: "")
                continue
            }

            val jrd = Jrd.fromDisplayRule(rule, baseTemplatePath, variableStructure, findVar)

            val uploadResult = deployDisplayRule(rule, targetPath, jrd.toByteArray())
            if (uploadResult is OperationResult.Failure) {
                tracker.errorDisplayRule(rule.id, targetPath, uploadResult.message)
                continue
            }

            logger.debug("Deployment of display rule '${rule.nameOrId()}' to '${targetPath}' is successful.")
            tracker.deployedDisplayRule(rule.id, targetPath)
        }
    }

    override fun deployDocumentObjectsInternal(
        documentObjects: List<DocumentObject>,
        tracker: ResultTracker,
        uploadDocumentObject: (DocumentObject, IcmPath, String) -> OperationResult,
        uploadImage: (Image, IcmPath, ByteArray) -> OperationResult,
        uploadAttachment: (Attachment, IcmPath, ByteArray) -> OperationResult,
        uploadDisplayRule: (DisplayRule, IcmPath, ByteArray) -> OperationResult,
    ): DeploymentResult {
        val contents = documentObjects.map { it.toContentRefs() }
        deployImagesAndAttachments(contents, tracker, uploadImage, uploadAttachment)
        deployDisplayRules(contents, tracker, uploadDisplayRule)

        for (it in documentObjects) {
            val targetPath = resourcePathProvider.getDocumentObjectPath(it)

            if (!shouldDeployObject(it.id, ResourceType.DocumentObject, targetPath, tracker.deploymentResult)) {
                logger.info("Skipping deployment of '${it.id}' as it is not marked for deployment.")
                continue
            }

            val invalidMetadata = it.getInvalidMetadataKeys()
            if (invalidMetadata.isNotEmpty()) {
                logger.error("Failed to deploy '$targetPath' due to invalid metadata.")
                val keys = invalidMetadata.joinToString(", ", prefix = "[", postfix = "]")
                val message = "Metadata of document object '${it.id}' contains invalid keys: $keys"
                tracker.errorDocumentObject(it.id, targetPath, it.type, message)
                continue
            }

            val fileNameError = validateFileName(resourcePathProvider.getDocumentObjectFileName(it), ResourceType.DocumentObject, it.id)
            if (fileNameError != null) {
                logger.error(fileNameError)
                tracker.errorDocumentObject(it.id, targetPath, it.type, fileNameError)
                continue
            }

            try {
                val documentObjectXml = documentObjectBuilder.buildDocumentObject(it)
                when (val editResult = uploadDocumentObject(it, targetPath, documentObjectXml)) {
                    OperationResult.Success -> {
                        logger.debug("Deployment of '$targetPath' is successful.")
                        tracker.deployedDocumentObject(it.id, targetPath, it.type)
                    }

                    is OperationResult.Failure -> {
                        logger.error("Failed to deploy '$targetPath'.")
                        tracker.errorDocumentObject(it.id, targetPath, it.type, editResult.message)
                    }
                }
            } catch (e: Exception) {
                tracker.errorDocumentObject(it.id, targetPath, it.type, e.message ?: "")
            }
        }

        return tracker.deploymentResult
    }

    override fun deployStyles() {
        val deploymentId = Uuid.random()
        val deploymentTimestamp = Clock.System.now()

        val outputPathJld = resourcePathProvider.getStyleDefinitionPath()

        val textStyles = textStyleRepository.listAll().filter { it.targetId == null }
        val paragraphStyles = paragraphStyleRepository.listAll().filter { it.targetId == null }

        val editResult = run {
            val masterExists = runCatching { ipsService.fileExists(styleDefinitionMaster) }.getOrElse {
                return@run OperationResult.Failure("Failed to check existence of '$styleDefinitionMaster': ${it.message}")
            }
            if (!masterExists) {
                return@run OperationResult.Failure("Style definition master '$styleDefinitionMaster' does not exist.")
            }

            val styleLayoutDeltaXml = documentObjectBuilder.buildStyleLayoutDelta(
                textStyles = textStyles,
                paragraphStyles = paragraphStyles
            )

            ipsService.deployStyleJld(
                baseTemplate = styleDefinitionMaster,
                xmlContent = styleLayoutDeltaXml,
                outputPath = outputPathJld,
            )
        }

        when (editResult) {
            OperationResult.Success -> {
                logger.debug("Deployment of $outputPathJld is successful.")
                textStyles.forEach {
                    statusTrackingRepository.deployed(
                        id = it.id,
                        deploymentId = deploymentId,
                        timestamp = deploymentTimestamp,
                        resourceType = ResourceType.TextStyle,
                        icmPath = outputPathJld,
                        output = projectConfig.inspireOutput
                    )
                }
                paragraphStyles.forEach {
                    statusTrackingRepository.deployed(
                        id = it.id,
                        deploymentId = deploymentId,
                        timestamp = deploymentTimestamp,
                        resourceType = ResourceType.ParagraphStyle,
                        icmPath = outputPathJld,
                        output = projectConfig.inspireOutput
                    )
                }
            }

            is OperationResult.Failure -> {
                logger.error("Failed to deploy $outputPathJld: ${editResult.message}")
                textStyles.forEach {
                    statusTrackingRepository.error(
                        it.id,
                        deploymentId,
                        deploymentTimestamp,
                        ResourceType.TextStyle,
                        icmPath = outputPathJld,
                        projectConfig.inspireOutput,
                        editResult.message
                    )
                }
                paragraphStyles.forEach {
                    statusTrackingRepository.error(
                        it.id,
                        deploymentId,
                        deploymentTimestamp,
                        ResourceType.ParagraphStyle,
                        icmPath = outputPathJld,
                        projectConfig.inspireOutput,
                        editResult.message
                    )
                }
                return
            }
        }

        val approvalResult = ipsService.setProductionApprovalState(listOf(outputPathJld))
        when (approvalResult) {
            is OperationResult.Failure -> logger.error("Failed to set production approval state to $outputPathJld.")
            OperationResult.Success -> logger.debug("Setting of production approval state to $outputPathJld is successful.")
        }
    }

    private fun collectExternalDisplayRules(
        refs: Collection<Ref>,
        baseTemplate: BaseTemplateLocation?,
        variableStructureRef: VariableStructureRef?,
    ): List<EnrichedDisplayRule> {
        val resources = mutableListOf<EnrichedDisplayRule>()

        refs.forEach {
            when (it) {
                is DisplayRuleRef -> {
                    val model = displayRuleRepository.find(it.id)
                        ?: error("Unable to collect resource references because display rule '${it.id}' was not found.")

                    val resolvedModel = model.resolveTarget(displayRuleRepository::findOrFail)
                    if (!resolvedModel.internal && !resolvedModel.skip.skipped) {
                        resources.add(EnrichedDisplayRule(model, baseTemplate, variableStructureRef))
                    }
                }
                is DocumentObjectRef -> {
                    val model = documentObjectRepository.find(it.id)
                        ?: error("Unable to collect resource references because inner document object '${it.id}' was not found.")

                    resources.addAll(
                        collectExternalDisplayRules(
                            model.collectRefs(),
                            model.baseTemplate ?: baseTemplate,
                            model.variableStructureRef ?: variableStructureRef,
                        )
                    )
                }
                is ParagraphStyleRef, is AttachmentRef, is ImageRef, is TextStyleRef, is VariableRef, is VariableStructureRef, is BaseTemplateRef -> {}
            }
        }

        return resources
    }

    protected data class EnrichedDisplayRule(
        val rule: DisplayRule,
        val inheritedBaseTemplate: BaseTemplateLocation?,
        val inheritedVariableStructureRef: VariableStructureRef?,
    )
}

package com.quadient.migration.service.inspirebuilder

import com.quadient.migration.api.InspireOutput
import com.quadient.migration.api.ProjectConfig
import com.quadient.migration.api.dto.migrationmodel.Area
import com.quadient.migration.api.dto.migrationmodel.BaseTemplateRef
import com.quadient.migration.api.dto.migrationmodel.DisplayRuleRef
import com.quadient.migration.api.dto.migrationmodel.DocumentContent
import com.quadient.migration.api.dto.migrationmodel.DocumentObject
import com.quadient.migration.api.dto.migrationmodel.DocumentObjectRef
import com.quadient.migration.api.dto.migrationmodel.VariableStructure
import com.quadient.migration.api.repository.AttachmentRepository
import com.quadient.migration.api.repository.BaseTemplateRepository
import com.quadient.migration.api.repository.DisplayRuleRepository
import com.quadient.migration.api.repository.DocumentObjectRepository
import com.quadient.migration.api.repository.ImageRepository
import com.quadient.migration.api.repository.ParagraphStyleRepository
import com.quadient.migration.api.repository.TextStyleRepository
import com.quadient.migration.api.repository.VariableRepository
import com.quadient.migration.service.IcmDataCache
import com.quadient.migration.service.ResourcePathProvider
import com.quadient.migration.shared.DocumentObjectType
import com.quadient.wfdxml.WfdXmlBuilder
import com.quadient.wfdxml.api.layoutnodes.Flow
import com.quadient.wfdxml.api.layoutnodes.Flow.WebEditingType.SECTION
import com.quadient.wfdxml.api.layoutnodes.Image as WfdXmlImage
import com.quadient.wfdxml.api.layoutnodes.data.DataType
import com.quadient.wfdxml.api.layoutnodes.data.VariableKind
import com.quadient.wfdxml.api.module.Layout
import com.quadient.wfdxml.internal.layoutnodes.data.DataImpl

class InteractiveDocumentObjectBuilder(
    documentObjectRepository: DocumentObjectRepository,
    textStyleRepository: TextStyleRepository,
    paragraphStyleRepository: ParagraphStyleRepository,
    variableRepository: VariableRepository,
    variableStructureBuilder: InspireVariableStructureBuilder,
    displayRuleRepository: DisplayRuleRepository,
    imageRepository: ImageRepository,
    attachmentRepository: AttachmentRepository,
    projectConfig: ProjectConfig,
    resourcePathProvider: ResourcePathProvider,
    icmDataCache: IcmDataCache,
    baseTemplateRepository: BaseTemplateRepository,
    displayRuleBuilder: InspireDisplayRuleBuilder,
    private val baseTemplateContentResolver: BaseTemplateContentResolver,
) : InspireDocumentObjectBuilder(
    documentObjectRepository,
    textStyleRepository,
    paragraphStyleRepository,
    variableRepository,
    variableStructureBuilder,
    displayRuleRepository,
    imageRepository,
    attachmentRepository,
    projectConfig,
    resourcePathProvider,
    projectConfig.inspireOutput,
    icmDataCache,
    baseTemplateRepository,
    displayRuleBuilder,
) {
    private val mainFlowId = "Def.MainFlow"
    private val snippetBuilder = InteractiveSnippetBuilder(
        mainFlowId,
        variableRepository,
        displayRuleRepository,
        displayRuleBuilder,
    )


    override fun applyImageAlternateText(layout: Layout, image: WfdXmlImage, alternateText: String) {
        val name = "Alternate text variable for ${image.name}"
        val existing = getVariable(layout.data as DataImpl, name, "")
        if (existing != null) {
            return
        }
        val variable = layout.data.addVariable()
            .setName(name)
            .setKind(VariableKind.CALCULATED)
            .setDataType(DataType.STRING)
            .setScript("return ${toScriptStringLiteral(alternateText)};")
            .addCustomProperty("ValueWrapperVariable", true)
        val layoutRoot = layout.root ?: layout.addRoot()
        layoutRoot.addLockedWebNode(variable)

        image.setAlternateTextVariable(variable)
    }

    override fun buildDocumentObject(documentObject: DocumentObject): String {
        logger.debug("Starting to build document object '${documentObject.nameOrId()}'.")

        val builder = WfdXmlBuilder()
        val layout = builder.addLayout()
        if (documentObject.subject != null) {
            val root = layout.addRoot()
            root.setSubject(documentObject.subject)
        }


        val baseTemplatePath = resourcePathProvider.getBaseTemplateFullPath(documentObject.baseTemplate, baseTemplateRepository::findOrFail)
        val currentBaseTemplateData = icmDataCache.getOrLoadBaseTemplateData(baseTemplatePath)
            ?: error("Unable to deploy document object ${documentObject.id}. Base template '$baseTemplatePath' could not be loaded or does not exist. Check the detailed logs above.")
        val baseFlowNames = basePlacementFlowNames(documentObject)

        val languages = collectLanguages(documentObject)
        val variableStructure = variableStructureBuilder.initVariableStructure(layout, documentObject.variableStructureRef?.id)

        variableStructureBuilder.addPdfMetadataToPages(layout, documentObject, variableStructure)

        val interactiveFlowsWithContent = mutableMapOf<String, MutableList<DocumentContent>>()
        var usedSmsModel: DocumentObject? = null
        var usedEmailModel: DocumentObject? = null
        when (documentObject.type) {
            DocumentObjectType.Snippet -> return snippetBuilder.buildSnippet(
                documentObject,
                builder,
                layout,
                variableStructure
            )
            DocumentObjectType.Email, DocumentObjectType.Sms -> {
                throw IllegalStateException("Email and SMS document objects cannot be external")
            }

            else -> {
                documentObject.content.paragraphIfEmpty().forEach { documentContentPart ->
                    if (documentContentPart is DocumentObjectRef) {
                        val referencedModel = documentObjectRepository.findOrFail(documentContentPart.id)
                        when (referencedModel.type) {
                            DocumentObjectType.Page if referencedModel.internal == true -> {
                                for (pageContentPart in referencedModel.content.paragraphIfEmpty()) {
                                    mapContentItemToInteractiveFlow(
                                        documentObject,
                                        pageContentPart,
                                        currentBaseTemplateData,
                                        baseFlowNames,
                                        interactiveFlowsWithContent,
                                    )
                                }
                            }
                            DocumentObjectType.Email -> {
                                val bodyFlow = currentBaseTemplateData.emailFlowId
                                    ?: throw IllegalStateException("Base template '$baseTemplatePath' does not contain email interactive flow.")
                                usedEmailModel = referencedModel
                                for (pageContentPart in referencedModel.content.paragraphIfEmpty()) {
                                    interactiveFlowsWithContent
                                        .getOrPut(bodyFlow) { mutableListOf() }
                                        .add(pageContentPart)
                                }
                            }
                            DocumentObjectType.Sms -> {
                                val bodyFlow = currentBaseTemplateData.smsFlowId
                                    ?: throw IllegalStateException("Base template '$baseTemplatePath' does not contain SMS interactive flow.")
                                usedSmsModel = referencedModel
                                for (pageContentPart in referencedModel.content.paragraphIfEmpty()) {
                                    interactiveFlowsWithContent
                                        .getOrPut(bodyFlow) { mutableListOf() }
                                        .add(pageContentPart)
                                }
                            }
                            else -> {
                                interactiveFlowsWithContent.getOrPut(mainFlowId) { mutableListOf() }.add(documentContentPart)
                            }
                        }
                    } else {
                        mapContentItemToInteractiveFlow(
                            documentObject, documentContentPart, currentBaseTemplateData, baseFlowNames, interactiveFlowsWithContent,
                        )
                    }
                }
            }
        }

        val hasMultipleFlows = interactiveFlowsWithContent.size > 1

        if (usedSmsModel != null) {
            variableStructureBuilder.addSmsNumberToPages(layout, usedSmsModel, variableStructure)
        }

        if (usedEmailModel != null) {
            variableStructureBuilder.addEmailMetadataToPages(layout, usedEmailModel, variableStructure)
        }

        interactiveFlowsWithContent.forEach {
            val interactiveFlowText =
                layout.addFlow().setId(it.key).setType(Flow.Type.SIMPLE).setSectionFlow(true).setWebEditingType(SECTION)
                    .addParagraph().addText()

            val flowName = if (hasMultipleFlows && it.key != mainFlowId) {
                val interactiveFlowName =
                    currentBaseTemplateData.interactiveFlowNamesToIds.entries.firstOrNull { (_, id) -> id == it.key }?.key
                        ?: it.key
                "${documentObject.nameOrId()}_$interactiveFlowName"
            } else {
                documentObject.nameOrId()
            }

            val contentFlows = buildDocumentContentAsFlows(layout, variableStructure, it.value, flowName, languages)

            when (val ref = documentObject.displayRuleRef) {
                null -> contentFlows.forEach { contentFlow -> interactiveFlowText.appendFlow(contentFlow) }
                else -> interactiveFlowText.appendFlow(
                    contentFlows.toSingleFlow(layout, variableStructure, flowName, DisplayRuleRef(ref.id))
                )
            }
        }

        logger.debug("Successfully built document object '${documentObject.nameOrId()}'")
        return builder.buildLayoutDelta()
    }

    override fun buildDocumentObjectRef(
        documentModel: DocumentObject,
        layout: Layout,
        variableStructure: VariableStructure,
        documentObjectRef: DocumentObjectRef,
        languages: List<String>,
        isInline: Boolean,
    ): Flow {
        val isInternal = documentModel.internal == true

        val contentFlow = getFlowByName(layout, documentModel.nameOrId()) ?: if (isInternal) {
            buildDocumentContentAsSingleFlow(
                layout, variableStructure, documentModel.content, documentModel.nameOrId(), null, languages, isInline,
            )
        } else {
            layout.addFlow().setName(documentModel.nameOrId()).setType(Flow.Type.DIRECT_EXTERNAL)
                .setLocation(resourcePathProvider.getDocumentObjectPath(documentModel).toString())
        }

        val ownDisplayRuleId = if (isInternal) documentModel.displayRuleRef?.id else null
        val flow = wrapInDisplayRule(layout, variableStructure, ownDisplayRuleId, contentFlow)

        return wrapInDisplayRule(layout, variableStructure, documentObjectRef.displayRuleRef?.id, flow)
    }

    override fun shouldIncludeInternalDependency(documentObject: DocumentObject): Boolean {
        return documentObject.internal == true
                || documentObject.type == DocumentObjectType.Email
                || documentObject.type == DocumentObjectType.Sms
    }

    override fun resolveParagraphStyleName(name: String): String =
        icmDataCache.styleDefinitionData?.paragraphStyleDisplayNamesToNames?.get(name) ?: name

    override fun resolveTextStyleName(name: String): String =
        icmDataCache.styleDefinitionData?.textStyleDisplayNamesToNames?.get(name) ?: name

    override fun resolveTableStyleName(name: String): String =
        icmDataCache.styleDefinitionData?.tableStyleDisplayNamesToName?.get(name) ?: name

    private fun basePlacementFlowNames(documentObject: DocumentObject): Set<String> {
        val ref = documentObject.baseTemplate as? BaseTemplateRef ?: return emptySet()
        return baseTemplateContentResolver.basePlacementFlowNames(baseTemplateRepository.findOrFail(ref.id))
    }

    private fun mapContentItemToInteractiveFlow(
        documentObject: DocumentObject,
        contentItem: DocumentContent,
        baseTemplateData: IcmDataCache.BaseTemplateData,
        baseFlowNames: Set<String>,
        interactiveFlowsWithContent: MutableMap<String, MutableList<DocumentContent>>,
    ) {
        if (contentItem is Area && !contentItem.interactiveFlowName.isNullOrBlank()) {
            val flowName = contentItem.interactiveFlowName!!
            // before the flow lookup: a locked base area is not an interactive flow
            if (flowName in baseFlowNames) {
                if (output == InspireOutput.Evolve) {
                    error("Area content of '${documentObject.nameOrId()}' targets flow '$flowName', whose content placement " +
                        "is in the base template. Base template content placement is not supported for Evolve output.")
                }
                logger.debug("Skipping area content of '${documentObject.nameOrId()}' in flow '$flowName', the base template holds its content.")
                return
            }
            val interactiveFlowId = if (flowName.startsWith("Def.")) {
                flowName
            } else {
                baseTemplateData.interactiveFlowNamesToIds[flowName]
            }

            if (interactiveFlowId.isNullOrBlank()) {
                val errorMessage = "Failed to find interactive flow '$flowName' in the base template."
                logger.error(errorMessage)
                error(errorMessage)
            }

            interactiveFlowsWithContent.getOrPut(interactiveFlowId) { mutableListOf() }.addAll(contentItem.content)
        } else {
            interactiveFlowsWithContent.getOrPut(mainFlowId) { mutableListOf() }.add(contentItem)
        }
    }
}


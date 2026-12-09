package com.quadient.migration.service.deploy

import com.quadient.migration.api.dto.migrationmodel.builder.VariableStructureBuilder

import com.quadient.migration.api.InspireOutput
import com.quadient.migration.api.dto.migrationmodel.Attachment
import com.quadient.migration.api.dto.migrationmodel.AttachmentRef
import com.quadient.migration.api.dto.migrationmodel.DisplayRule
import com.quadient.migration.api.dto.migrationmodel.DisplayRuleRef
import com.quadient.migration.api.dto.migrationmodel.LiteralBaseTemplatePath
import com.quadient.migration.api.dto.migrationmodel.DocumentObject
import com.quadient.migration.api.dto.migrationmodel.Image
import com.quadient.migration.api.dto.migrationmodel.ImageRef
import com.quadient.migration.api.dto.migrationmodel.Paragraph
import com.quadient.migration.api.dto.migrationmodel.StringValue
import com.quadient.migration.api.dto.migrationmodel.VariableRef
import com.quadient.migration.api.dto.migrationmodel.builder.AttachmentBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.BaseTemplateBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.DisplayRuleBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.DocumentObjectBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.ImageBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.ParagraphStyleBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.TextStyleBuilder
import com.quadient.migration.api.repository.AttachmentRepository
import com.quadient.migration.api.repository.BaseTemplateRepository
import com.quadient.migration.api.repository.DisplayRuleRepository
import com.quadient.migration.api.repository.DocumentObjectRepository
import com.quadient.migration.api.repository.ImageRepository
import com.quadient.migration.api.repository.ParagraphStyleRepository
import com.quadient.migration.api.repository.StatusTrackingRepository
import com.quadient.migration.api.repository.TextStyleRepository
import com.quadient.migration.api.repository.VariableRepository
import com.quadient.migration.api.repository.VariableStructureRepository
import com.quadient.migration.data.Active
import com.quadient.migration.data.Deployed
import com.quadient.migration.data.Error
import com.quadient.migration.service.Storage
import com.quadient.migration.service.deploy.utility.DeploymentError
import com.quadient.migration.service.deploy.utility.DeploymentInfo
import com.quadient.migration.service.deploy.utility.DeploymentResult
import com.quadient.migration.service.deploy.utility.DeploymentWarning
import com.quadient.migration.service.deploy.utility.MetadataValidator
import com.quadient.migration.service.deploy.utility.InteractiveFileNameValidator
import com.quadient.migration.service.deploy.utility.MetadataValidatorImpl
import com.quadient.migration.service.deploy.utility.PostProcessImpl
import com.quadient.migration.service.deploy.utility.ConflictDetectorImpl
import com.quadient.migration.service.deploy.utility.ProgressReporterImpl
import com.quadient.migration.service.deploy.utility.PostProcessor
import com.quadient.migration.service.deploy.utility.DeployKind
import com.quadient.migration.service.deploy.utility.DeployTask
import com.quadient.migration.service.deploy.utility.ReportedBaseTemplate
import com.quadient.migration.service.deploy.utility.ResourceType
import com.quadient.migration.service.deploy.utility.ResultTrackerImpl
import com.quadient.migration.service.deploy.utility.ResultTracker
import com.quadient.migration.service.inspirebuilder.InteractiveDocumentObjectBuilder
import com.quadient.migration.service.InteractiveResourcePathProvider
import com.quadient.migration.service.deploy.utility.DeployOrderImpl
import com.quadient.migration.service.deploy.utility.RefInheritanceServiceImpl
import com.quadient.migration.service.inspirebuilder.BaseTemplateContentResolver
import com.quadient.migration.service.inspirebuilder.BaseAreaContent
import com.quadient.migration.service.inspirebuilder.InspireBaseTemplateBuilder
import com.quadient.migration.service.inspirebuilder.InspireVariableStructureBuilder
import com.quadient.migration.service.ipsclient.IpsClientException
import com.quadient.migration.service.ipsclient.IpsService
import com.quadient.migration.service.ipsclient.OperationResult
import com.quadient.migration.service.resolveTargetDir
import com.quadient.migration.shared.DocumentObjectType
import com.quadient.migration.shared.Function
import com.quadient.migration.shared.IcmPath
import com.quadient.migration.shared.ImageType
import com.quadient.migration.shared.Literal
import com.quadient.migration.shared.LiteralDataType
import com.quadient.migration.shared.IcmFileMetadata
import com.quadient.migration.shared.IcmMetadata
import com.quadient.migration.shared.MetadataPrimitive
import com.quadient.migration.shared.MetadataValue
import com.quadient.migration.shared.SkipOptions
import com.quadient.migration.shared.toIcmPath
import com.quadient.migration.tools.aActiveStatus
import com.quadient.migration.tools.aDeployedStatus
import com.quadient.migration.tools.aErrorStatus
import com.quadient.migration.tools.aProjectConfig
import com.quadient.migration.tools.model.aBlock
import com.quadient.migration.tools.model.aDocObj
import com.quadient.migration.tools.model.aDocumentObjectRef
import com.quadient.migration.tools.model.aAttachment
import com.quadient.migration.tools.model.aImage
import com.quadient.migration.tools.model.aParagraph
import com.quadient.migration.tools.model.aTemplate
import com.quadient.migration.tools.model.aText
import com.quadient.migration.tools.shouldBeEqualTo
import com.quadient.migration.tools.shouldBeEmpty
import com.quadient.migration.tools.shouldBeOfSize
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
import io.mockk.spyk
import io.mockk.verify
import io.mockk.verifyOrder
import kotlin.time.Clock
import org.jetbrains.exposed.v1.core.Op
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.uuid.Uuid

class InteractiveDeployClientTest {
    val metadataValidator = MetadataValidatorImpl()
    val pathValidator = InteractiveFileNameValidator()
    val documentObjectRepository = mockk<DocumentObjectRepository>()
    val imageRepository = mockk<ImageRepository>()
    val attachmentRepository = mockk<AttachmentRepository>()
    val textStyleRepository = mockk<TextStyleRepository>()
    val paragraphStyleRepository = mockk<ParagraphStyleRepository>()
    val displayRuleRepository = mockk<DisplayRuleRepository>()
    val variableRepository = mockk<VariableRepository>()
    val variableStructureRepository = mockk<VariableStructureRepository>()
    val baseTemplateRepository = mockk<BaseTemplateRepository>()
    val statusTrackingRepository = mockk<StatusTrackingRepository>()
    val documentObjectBuilder = mockk<InteractiveDocumentObjectBuilder>()
    val baseTemplateBuilder = mockk<InspireBaseTemplateBuilder>()
    val baseTemplateContentResolver = mockk<BaseTemplateContentResolver>()
    val ipsService = mockk<IpsService>()
    val storage = mockk<Storage>()
    val config = aProjectConfig(
        targetDefaultFolder = "defaultFolder",
        baseTemplatePath = "icm://Interactive/tenant/BaseTemplates/templ.wfd"
    )
    val tenant = config.interactiveTenant
    val postProcess = PostProcessImpl(ipsService, documentObjectRepository, imageRepository, attachmentRepository, displayRuleRepository, textStyleRepository, paragraphStyleRepository)
    val resourcePathProvider = mockk<InteractiveResourcePathProvider>()
    val conflictDetector = ConflictDetectorImpl(documentObjectRepository, imageRepository, attachmentRepository, displayRuleRepository, variableStructureRepository, statusTrackingRepository, resourcePathProvider, config.inspireOutput)
    val progressReporter = ProgressReporterImpl(documentObjectRepository, imageRepository, attachmentRepository, displayRuleRepository, documentObjectBuilder, statusTrackingRepository, resourcePathProvider, config.inspireOutput, baseTemplateContentResolver)
    val deployOrder = DeployOrderImpl(documentObjectRepository)
    val refInheritanceService = RefInheritanceServiceImpl(documentObjectRepository)

    private fun subject(selectedDocumentObjects: List<String> = emptyList(), output: InspireOutput = InspireOutput.Interactive) = InteractiveDeployClient(
        aProjectConfig(
            targetDefaultFolder = "defaultFolder",
            baseTemplatePath = "icm://Interactive/tenant/BaseTemplates/templ.wfd",
            selectedDocumentObjects = selectedDocumentObjects,
            output = output,
        ),
        resourcePathProvider,
        metadataValidator,
        pathValidator,
        postProcess,
        conflictDetector,
        progressReporter,
        deployOrder,
        refInheritanceService,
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
        baseTemplateBuilder,
        ipsService,
        storage,
        InspireVariableStructureBuilder(variableRepository, variableStructureRepository, config),
        baseTemplateContentResolver,
    )

    @BeforeEach
    fun setupAll() {
        every { documentObjectBuilder.shouldIncludeInternalDependency(any()) } answers {
            val documentObject = firstArg<DocumentObject>()
            (documentObject.internal ?: false) || documentObject.type == DocumentObjectType.Page
        }
        every { documentObjectBuilder.collectLanguages(any<DocumentObject>()) } returns emptyList()
        every { baseTemplateContentResolver.resolve(any()) } returns emptyList()
        every { ipsService.writeMetadata(any()) } just runs
        every { ipsService.setProductionApprovalState(any<List<IcmPath>>()) } returns OperationResult.Success
        every { documentObjectRepository.find(any()) } returns null
        every { documentObjectRepository.listAll() } returns emptyList()
        every { variableStructureRepository.findOrFail(any()) } answers {
            variableStructureRepository.listAll().first { it.id == firstArg<String>() }
        }
        every { statusTrackingRepository.listAll() } returns emptyList()
        every { resourcePathProvider.getBaseTemplateFullPath(any(), any()) } answers {
            InteractiveResourcePathProvider(config).getBaseTemplateFullPath(firstArg(), secondArg())
        }
        every { resourcePathProvider.getDocumentObjectFileName(any()) } answers { callOriginal() }
        every { resourcePathProvider.getImageFileName(any()) } answers { callOriginal() }
        every { resourcePathProvider.getAttachmentFileName(any()) } answers { callOriginal() }
        every { resourcePathProvider.getDisplayRuleFileName(any()) } answers { callOriginal() }
        every { resourcePathProvider.getBaseTemplateFileName(any()) } answers { callOriginal() }
    }

    @Test
    fun `data definitions deploy one jdd per structure and record failures independently`() {
        val first = VariableStructureBuilder("first").name("Customers").build()
        val second = VariableStructureBuilder("second").build()
        val third = VariableStructureBuilder("third").build()
        val realPaths = InteractiveResourcePathProvider(config.copy(sourceBaseTemplatePath = "icm://Custom/Source.wfd"))
        every { variableStructureRepository.listAll() } returns listOf(third, first, second)
        every { statusTrackingRepository.findLastEventRelevantToOutput(any(), ResourceType.VariableStructure, InspireOutput.Interactive) } returns Active()
        every { resourcePathProvider.getDataDefinitionPath(any()) } answers { realPaths.getDataDefinitionPath(firstArg()) }
        every { resourcePathProvider.getDataDefinitionSourceTemplatePath() } returns realPaths.getDataDefinitionSourceTemplatePath()
        every { statusTrackingRepository.deployed(any(), any<Uuid>(), any(), any(), any(), any(), any()) } returns aDeployedStatus("first")
        every { statusTrackingRepository.error(any(), any<Uuid>(), any(), any(), any(), any(), any(), any()) } returns aErrorStatus("second")
        every { ipsService.deployDataDefinition(any(), any(), realPaths.getDataDefinitionPath(first)) } returns OperationResult.Success
        every { ipsService.deployDataDefinition(any(), any(), realPaths.getDataDefinitionPath(second)) } returns OperationResult.Failure("export failed")
        every { ipsService.deployDataDefinition(any(), any(), realPaths.getDataDefinitionPath(third)) } throws
            Exception("unexpected export failure")

        val result = subject().deployDataDefinitions()

        result.deployed.shouldBeEqualTo(mutableListOf(DeploymentInfo("first", ResourceType.VariableStructure, realPaths.getDataDefinitionPath(first))))
        result.errors.shouldBeEqualTo(mutableListOf(
            DeploymentError("third", "unexpected export failure"),
            DeploymentError("second", "export failed"),
        ))
        verify { ipsService.deployDataDefinition(IcmPath.from("icm://Interactive/$tenant/Sources/SourceTemplate.wfd"), match { it.contains("Def.SystemVariables") }, realPaths.getDataDefinitionPath(first)) }
        verify(exactly = 0) { resourcePathProvider.getSourceBaseTemplatePath() }
        verify { ipsService.setProductionApprovalState(listOf(realPaths.getDataDefinitionPath(first))) }
    }

    @Test
    fun `already deployed data definitions are skipped`() {
        val structure = VariableStructureBuilder("deployed").name("Customers").build()
        val realPaths = InteractiveResourcePathProvider(config)
        val path = realPaths.getDataDefinitionPath(structure)
        every { variableStructureRepository.listAll() } returns listOf(structure)
        every { resourcePathProvider.getDataDefinitionPath(any()) } answers { realPaths.getDataDefinitionPath(firstArg()) }
        every { statusTrackingRepository.findLastEventRelevantToOutput(structure.id, ResourceType.VariableStructure, InspireOutput.Interactive) } returns
            Deployed(Uuid.random(), Clock.System.now(), InspireOutput.Interactive, path)

        val result = subject().deployDataDefinitions()

        result.deployed.shouldBeEmpty()
        result.errors.shouldBeEmpty()
        verify(exactly = 0) { resourcePathProvider.getDataDefinitionSourceTemplatePath() }
        verify(exactly = 0) { ipsService.deployDataDefinition(any(), any(), any()) }
    }

    @Test
    fun `deployDocumentObjects deploys external document objects as standalone jld files and approves them`() {
        // given
        mockBasicDocumentObjects()
        mockBasicSuccessfulIpsOperations()
        every { documentObjectBuilder.buildDocumentObject(any()) } returns "<xml />"
        every { documentObjectRepository.find(any()) } returns aBlock("99", internal = false)
        every { statusTrackingRepository.findLastEventRelevantToOutput(any(), any(), any()) } returns Active()
        every {
            statusTrackingRepository.deployed(
                any(), any<Uuid>(), any(), any(), any(), any(), any()
            )
        } returns aDeployedStatus("id")

        // when
        subject().deployDocumentObjects()

        // then
        verifyBasicIpsOperations(
            listOf(
                "icm://Interactive/$tenant/Blocks/defaultFolder/0.jld",
                "icm://Interactive/$tenant/Blocks/defaultFolder/1.jld",
                "icm://Interactive/$tenant/Templates/defaultFolder/2.jld"
            )
        )
        verify(exactly = 3) { documentObjectBuilder.buildDocumentObject(any()) }
    }

    @Test
    fun `deployDocumentObjects omits internal document object from direct deploy and approval`() {
        // given
        val externalBlock = mockDocumentObject(
            aBlock(
                "1", listOf(
                    Paragraph(
                        listOf(Paragraph.Text(listOf(StringValue("some text"), VariableRef("V_1")), null, null)),
                        null,
                        null
                    )
                ), internal = false
            )
        )
        mockDocumentObject(
            aBlock(
                "2", listOf(
                    Paragraph(
                        listOf(Paragraph.Text(listOf(StringValue("inner text"), VariableRef("V_2")), null, null)),
                        null,
                        null
                    )
                ), internal = true
            )
        )
        val template =
            mockDocumentObject(aTemplate("3", listOf(aDocumentObjectRef("1"), aDocumentObjectRef("2"))))

        every { documentObjectRepository.list(any<Op<Boolean>>()) } returns listOf(externalBlock, template)
        every { documentObjectBuilder.buildDocumentObject(any()) } returns "<xml />"
        every { documentObjectRepository.find(any()) } returns aBlock("99", internal = false)
        every { statusTrackingRepository.findLastEventRelevantToOutput(any(), any(), any()) } returns Active()
        every {
            statusTrackingRepository.deployed(
                any(), any<Uuid>(), any(), any(), any(), any(), any()
            )
        } returns aDeployedStatus("id")

        mockBasicSuccessfulIpsOperations()

        // when
        subject().deployDocumentObjects()

        // then
        verifyBasicIpsOperations(
            listOf(
                "icm://Interactive/$tenant/Blocks/defaultFolder/1.jld",
                "icm://Interactive/$tenant/Templates/defaultFolder/3.jld"
            )
        )
        verify(exactly = 2) { documentObjectBuilder.buildDocumentObject(any()) }
    }

    @Test
    fun `deployDocumentObjects keeps running even if deployment of one document object fails`() {
        // given
        mockBasicDocumentObjects()
        mockBasicSuccessfulIpsOperations()
        every {
            ipsService.deployJld(
                any(), any(), any(), any(), "icm://Interactive/$tenant/Blocks/defaultFolder/0.jld".toIcmPath()
            )
        } returns OperationResult.Failure("Problem")
        every { documentObjectBuilder.buildDocumentObject(any()) } returns "<xml />"
        every { documentObjectRepository.find(any()) } returns aBlock("99", internal = false)
        every { statusTrackingRepository.findLastEventRelevantToOutput(any(), any(), any()) } returns Active()
        every {
            statusTrackingRepository.deployed(
                any(), any<Uuid>(), any(), any(), any(), any(), any()
            )
        } returns aDeployedStatus("id")
        every {
            statusTrackingRepository.error(
                any(), any(), any(), any(), any(), any(), any(), any()
            )
        } returns aErrorStatus("id")

        // when
        subject().deployDocumentObjects()

        // then
        verify(exactly = 3) { ipsService.deployJld(any(), any(), any(), any(), any<IcmPath>()) }
        verify {
            ipsService.setProductionApprovalState(
                listOf(
                    "icm://Interactive/$tenant/Blocks/defaultFolder/1.jld".toIcmPath(),
                    "icm://Interactive/$tenant/Templates/defaultFolder/2.jld".toIcmPath()
                )
            )
        }
        verify(exactly = 3) { documentObjectBuilder.buildDocumentObject(any()) }
    }

    @Test
    fun `deployDocumentObjects omits unsupported document objects`() {
        // given
        val block = mockDocumentObject(
            aBlock(
                "1", listOf(
                    Paragraph(
                        listOf(Paragraph.Text(listOf(StringValue("some text"), VariableRef("V_1")), null, null)),
                        null,
                        null
                    )
                )
            )
        )
        mockDocumentObject(aBlock("2", skip = SkipOptions(true, null, null)))
        val template =
            mockDocumentObject(aTemplate("3", listOf(aDocumentObjectRef("1"), aDocumentObjectRef("2"))))

        every { documentObjectRepository.list(any<Op<Boolean>>()) } returns listOf(block, template)
        every { documentObjectBuilder.buildDocumentObject(any()) } returns "<xml />"
        every { documentObjectRepository.find(any()) } returns aBlock("99", internal = false)
        every { statusTrackingRepository.findLastEventRelevantToOutput(any(), any(), any()) } returns Active()
        every {
            statusTrackingRepository.deployed(
                any(), any<Uuid>(), any(), any(), any(), any(), any()
            )
        } returns aDeployedStatus("id")

        mockBasicSuccessfulIpsOperations()

        // when
        subject().deployDocumentObjects()

        // then
        verifyBasicIpsOperations(
            listOf(
                "icm://Interactive/$tenant/Blocks/defaultFolder/1.jld",
                "icm://Interactive/$tenant/Templates/defaultFolder/3.jld"
            )
        )
        verify(exactly = 2) { documentObjectBuilder.buildDocumentObject(any()) }
    }

    @Test
    fun `deployDocumentObjects deploys images, attachments and external display rules when used in document objects`() {
        // given
        val image = aImage("Bunny").mock()
        val attachment = aAttachment("Report").mock()
        val rule = DisplayRuleBuilder("R_1")
            .comparison { value("a").equals().value("b") }
            .internal(false)
            .metadata("other") { string("value") }
            .build()
            .mock()
        val block = mockDocumentObject(aBlock(id = "1", listOf(
            ImageRef(image.id),
            AttachmentRef(attachment.id),
            aParagraph(displayRuleRef = DisplayRuleRef(rule.id))
        )))

        every { documentObjectRepository.list(any<Op<Boolean>>()) } returns listOf(block)
        every { documentObjectBuilder.buildDocumentObject(any()) } returns "<xml />"
        every { ipsService.tryUpload(any<IcmPath>(), any()) } returns OperationResult.Success
        every { statusTrackingRepository.findLastEventRelevantToOutput(any(), any(), any()) } returns Active()
        every {
            statusTrackingRepository.deployed(
                any(), any<Uuid>(), any(), any(), any(), any(), any()
            )
        } returns aDeployedStatus("id")

        mockBasicSuccessfulIpsOperations()
        val expectedImageIcmPath = "icm://Interactive/$tenant/Resources/Images/defaultFolder/${image.sourcePath}"
        val expectedAttachmentIcmPath = "icm://Interactive/$tenant/Resources/Attachments/defaultFolder/${attachment.sourcePath}"

        // when
        val deploymentResult = subject().deployDocumentObjects()

        // then
        deploymentResult.deployed.size.shouldBeEqualTo(4)
        deploymentResult.errors.shouldBeEqualTo(emptyList())

        verify { ipsService.tryUpload(expectedImageIcmPath.toIcmPath(), any()) }
        verify { ipsService.tryUpload(expectedAttachmentIcmPath.toIcmPath(), any()) }
        verifyBasicIpsOperations(
            listOf(
                expectedImageIcmPath,
                expectedAttachmentIcmPath,
                "icm://Interactive/$tenant/Rules/defaultFolder/${rule.id}.jrd",
                "icm://Interactive/$tenant/Blocks/defaultFolder/${block.id}.jld",
            ), 1
        )
    }

    @Test
    fun `Images with unknown type or missing source path and attachments with missing source path or skip flag are omitted from deployment`() {
        // given
        val catImage = aImage("Cat", imageType = ImageType.Unknown).mock()
        val dogImage = aImage("Dog", sourcePath = null).mock()
        val missingAttachment = aAttachment("MissingDoc", sourcePath = null).mock()
        val skippedAttachment = aAttachment("SkippedDoc", skip = SkipOptions(true, null, "Not needed")).mock()

        val block = mockDocumentObject(
            aBlock(
                "1", listOf(
                    ImageRef(catImage.id),
                    ImageRef(dogImage.id),
                    AttachmentRef(missingAttachment.id),
                    AttachmentRef(skippedAttachment.id)
                )
            )
        )

        every { documentObjectRepository.list(any<Op<Boolean>>()) } returns listOf(block)
        every { documentObjectBuilder.buildDocumentObject(any()) } returns "<xml />"
        every { ipsService.upload(any<IcmPath>(), any()) } just runs
        every { statusTrackingRepository.findLastEventRelevantToOutput(any(), any(), any()) } returns Active()
        every {
            statusTrackingRepository.deployed(
                any(), any<Uuid>(), any(), any(), any(), any(), any()
            )
        } returns aDeployedStatus("id")
        every {
            statusTrackingRepository.error(
                any(), any(), any(), any(), any(), any(), any(), any()
            )
        } returns aErrorStatus("id")

        mockBasicSuccessfulIpsOperations()

        // when
        val deploymentResult = subject().deployDocumentObjects()

        // then
        deploymentResult.deployed.size.shouldBeEqualTo(1)
        deploymentResult.warnings.size.shouldBeEqualTo(4)
        deploymentResult.errors.shouldBeEqualTo(emptyList())

        verify(exactly = 0) { ipsService.upload(any<IcmPath>(), any()) }
        verifyBasicIpsOperations(listOf("icm://Interactive/$tenant/Blocks/defaultFolder/${block.id}.jld"))
    }

    @Test
    fun `Multiple times used image or attachment is deployed only once`() {
        // given
        val image = aImage("Bunny").mock()
        val attachment = aAttachment("Report").mock()
        val innerBlock = mockDocumentObject(aBlock("10", listOf(ImageRef(image.id), AttachmentRef(attachment.id)), internal = true))
        val block = mockDocumentObject(
            aBlock(
                "1", listOf(
                    aDocumentObjectRef(innerBlock.id),
                    aParagraph(aText(ImageRef(image.id))),
                    aParagraph(aText(AttachmentRef(attachment.id)))
                )
            )
        )

        every { documentObjectRepository.list(any<Op<Boolean>>()) } returns listOf(block)
        every { documentObjectRepository.find(innerBlock.id) } returns innerBlock
        every { documentObjectBuilder.buildDocumentObject(any()) } returns "<xml />"
        every { statusTrackingRepository.findLastEventRelevantToOutput(any(), any(), any()) } returns Active()
        every {
            statusTrackingRepository.deployed(
                any(), any<Uuid>(), any(), any(), any(), any(), any()
            )
        } returns aDeployedStatus("id")
        every { ipsService.tryUpload(any<IcmPath>(), any()) } returns OperationResult.Success

        mockBasicSuccessfulIpsOperations()
        val expectedImageIcmPath = "icm://Interactive/$tenant/Resources/Images/defaultFolder/${image.sourcePath}"
        val expectedAttachmentIcmPath = "icm://Interactive/$tenant/Resources/Attachments/defaultFolder/${attachment.sourcePath}"

        // when
        subject().deployDocumentObjects()

        // then
        verify(exactly = 1) { ipsService.tryUpload(expectedImageIcmPath.toIcmPath(), any()) }
        verify(exactly = 1) { ipsService.tryUpload(expectedAttachmentIcmPath.toIcmPath(), any()) }
        verifyBasicIpsOperations(
            listOf(
                expectedImageIcmPath,
                expectedAttachmentIcmPath,
                "icm://Interactive/$tenant/Blocks/defaultFolder/${block.id}.jld"
            ), 1
        )
    }

    @Test
    fun `deployStyles creates style definition from standard style definition and sets production approval state`() {
        // given
        val textStyle = TextStyleBuilder("ts1").build()
        val paragraphStyle = ParagraphStyleBuilder("ps1").build()
        val styleDefinitionMaster = "icm://Interactive/${config.interactiveTenant}/CompanyStyles/StyleDefinition.wfd".toIcmPath()
        val definitionPath =
            "icm://Interactive/${config.interactiveTenant}/CompanyStyles/defaultFolder/${config.name}Styles.jld".toIcmPath()

        every { resourcePathProvider.getStyleDefinitionPath() } returns definitionPath
        every { textStyleRepository.listAll() } returns listOf(textStyle)
        every { paragraphStyleRepository.listAll() } returns listOf(paragraphStyle)
        every { documentObjectBuilder.buildStyleLayoutDelta(any(), any()) } returns "<xml />"
        every { ipsService.fileExists(any<IcmPath>()) } returns true
        every { ipsService.deployStyleJld(any<IcmPath>(), any(), any<IcmPath>()) } returns OperationResult.Success
        every { ipsService.setProductionApprovalState(any<List<IcmPath>>()) } returns OperationResult.Success
        every {
            statusTrackingRepository.deployed(any(), any<Uuid>(), any(), any(), any(), any())
        } returns aDeployedStatus("id")

        // when
        subject().deployStyles()

        // then
        verify { ipsService.fileExists(styleDefinitionMaster) }
        verify { documentObjectBuilder.buildStyleLayoutDelta(listOf(textStyle), listOf(paragraphStyle)) }
        verify { ipsService.deployStyleJld(styleDefinitionMaster, "<xml />", definitionPath) }
        verify { ipsService.setProductionApprovalState(listOf(definitionPath)) }
        verify { statusTrackingRepository.deployed("ts1", any<Uuid>(), any(), ResourceType.TextStyle, definitionPath, config.inspireOutput) }
        verify { statusTrackingRepository.deployed("ps1", any<Uuid>(), any(), ResourceType.ParagraphStyle, definitionPath, config.inspireOutput) }
        verify(exactly = 0) { ipsService.xml2wfd(any(), any<IcmPath>()) }
    }

    @Test
    fun `deployStyles records error status when style jld deployment fails`() {
        // given
        val definitionPath =
            "icm://Interactive/${config.interactiveTenant}/CompanyStyles/defaultFolder/${config.name}Styles.jld".toIcmPath()

        every { resourcePathProvider.getStyleDefinitionPath() } returns definitionPath
        every { textStyleRepository.listAll() } returns listOf(TextStyleBuilder("ts1").build())
        every { paragraphStyleRepository.listAll() } returns listOf(ParagraphStyleBuilder("ps1").build())
        every { documentObjectBuilder.buildStyleLayoutDelta(any(), any()) } returns "<xml />"
        every { ipsService.fileExists(any<IcmPath>()) } returns true
        every { ipsService.deployStyleJld(any<IcmPath>(), any(), any<IcmPath>()) } returns OperationResult.Failure("Problem")
        every {
            statusTrackingRepository.error(any(), any<Uuid>(), any(), any(), any(), any(), any())
        } returns aErrorStatus("id")

        // when
        subject().deployStyles()

        // then
        verify { statusTrackingRepository.error("ts1", any<Uuid>(), any(), ResourceType.TextStyle, definitionPath, config.inspireOutput, "Problem") }
        verify { statusTrackingRepository.error("ps1", any<Uuid>(), any(), ResourceType.ParagraphStyle, definitionPath, config.inspireOutput, "Problem") }
        verify(exactly = 0) { ipsService.setProductionApprovalState(any<List<IcmPath>>()) }
    }

    @Test
    fun `deployStyles records error status when standard style definition does not exist`() {
        // given
        val definitionPath =
            "icm://Interactive/${config.interactiveTenant}/CompanyStyles/defaultFolder/${config.name}Styles.jld".toIcmPath()

        every { resourcePathProvider.getStyleDefinitionPath() } returns definitionPath
        every { textStyleRepository.listAll() } returns listOf(TextStyleBuilder("ts1").build())
        every { paragraphStyleRepository.listAll() } returns listOf(ParagraphStyleBuilder("ps1").build())
        every { ipsService.fileExists(any<IcmPath>()) } returns false
        every {
            statusTrackingRepository.error(any(), any<Uuid>(), any(), any(), any(), any(), any())
        } returns aErrorStatus("id")

        // when
        subject().deployStyles()

        // then
        val message = "Style definition master 'icm://Interactive/tenant/CompanyStyles/StyleDefinition.wfd' does not exist."
        verify { statusTrackingRepository.error("ts1", any<Uuid>(), any(), ResourceType.TextStyle, definitionPath, config.inspireOutput, message) }
        verify { statusTrackingRepository.error("ps1", any<Uuid>(), any(), ResourceType.ParagraphStyle, definitionPath, config.inspireOutput, message) }
        verify(exactly = 0) { ipsService.deployStyleJld(any<IcmPath>(), any(), any<IcmPath>()) }
        verify(exactly = 0) { ipsService.setProductionApprovalState(any<List<IcmPath>>()) }
    }

    @Test
    fun `deployStyles records error status when standard style definition existence check fails`() {
        // given
        val definitionPath =
            "icm://Interactive/${config.interactiveTenant}/CompanyStyles/defaultFolder/${config.name}Styles.jld".toIcmPath()

        every { resourcePathProvider.getStyleDefinitionPath() } returns definitionPath
        every { textStyleRepository.listAll() } returns listOf(TextStyleBuilder("ts1").build())
        every { paragraphStyleRepository.listAll() } returns emptyList()
        every { ipsService.fileExists(any<IcmPath>()) } throws IpsClientException("IPS unreachable")
        every {
            statusTrackingRepository.error(any(), any<Uuid>(), any(), any(), any(), any(), any())
        } returns aErrorStatus("id")

        // when
        subject().deployStyles()

        // then
        val message = "Failed to check existence of 'icm://Interactive/tenant/CompanyStyles/StyleDefinition.wfd': IPS unreachable"
        verify { statusTrackingRepository.error("ts1", any<Uuid>(), any(), ResourceType.TextStyle, definitionPath, config.inspireOutput, message) }
        verify(exactly = 0) { ipsService.deployStyleJld(any<IcmPath>(), any(), any<IcmPath>()) }
        verify(exactly = 0) { ipsService.setProductionApprovalState(any<List<IcmPath>>()) }
    }

    @Test
    fun `deployBaseTemplates uploads base templates and sets production approval state`() {
        // given
        val baseTemplate = BaseTemplateBuilder("BT_1").build()
        every { baseTemplateRepository.listAll() } returns listOf(baseTemplate)
        every { baseTemplateBuilder.buildBaseTemplate(baseTemplate) } returns "<xml />"
        every { ipsService.xml2wfd(any(), any<IcmPath>()) } returns OperationResult.Success
        every { ipsService.setProductionApprovalState(any<List<IcmPath>>()) } returns OperationResult.Success
        every { statusTrackingRepository.findLastEventRelevantToOutput(any(), any(), any()) } returns Active()
        every {
            statusTrackingRepository.deployed(any(), any<Uuid>(), any(), any(), any(), any())
        } returns aDeployedStatus("id")

        val targetPath = "icm://Interactive/BaseTemplates/BT_1.wfd".toIcmPath()
        every { resourcePathProvider.getBaseTemplatePath(baseTemplate) } returns targetPath

        // when
        val result = subject().deployBaseTemplates()

        // then
        result.deployed.shouldBeOfSize(1)
        verify { ipsService.xml2wfd(eq("<xml />"), eq(targetPath)) }
        verify { ipsService.setProductionApprovalState(eq(listOf(targetPath))) }
    }

    @Test
    fun `deployBaseTemplates deploys base content with warnings and then its external blocks`() {
        // given
        val baseTemplate = BaseTemplateBuilder("BT_1").build()
        val block = aBlock("B_1")
        val contents = listOf(BaseAreaContent("Footer", listOf(aDocumentObjectRef("B_1")), listOf("T_1"), listOf("ignored rule")))
        val targetPath = "icm://Interactive/BaseTemplates/BT_1.wfd".toIcmPath()
        every { baseTemplateRepository.listAll() } returns listOf(baseTemplate)
        every { baseTemplateContentResolver.resolve(baseTemplate) } returns contents
        every { baseTemplateBuilder.buildBaseTemplate(baseTemplate, contents) } returns "<xml />"
        every { documentObjectRepository.find("B_1") } returns block
        every { documentObjectRepository.findOrFail("B_1") } returns block
        every { resourcePathProvider.getBaseTemplatePath(baseTemplate) } returns targetPath
        every { ipsService.xml2wfd(any(), any<IcmPath>()) } returns OperationResult.Success
        every { statusTrackingRepository.findLastEventRelevantToOutput(any(), any(), any()) } returns Active()
        every {
            statusTrackingRepository.deployed(any(), any<Uuid>(), any(), any(), any(), any(), any(), any())
        } returns aDeployedStatus("id")
        val spy = spyk(subject())
        every { spy.deployDocumentObjectsInternal(any(), any(), any(), any(), any(), any()) } answers {
            secondArg<ResultTracker>().deploymentResult
        }

        // when
        val result = spy.deployBaseTemplates()

        // then
        result.warnings.shouldBeEqualTo(listOf(DeploymentWarning("BT_1", "ignored rule", deployed = true)))
        verify {
            statusTrackingRepository.deployed(
                "BT_1", any<Uuid>(), any(), ResourceType.BaseTemplate, targetPath, config.inspireOutput, any(), listOf("ignored rule"),
            )
        }
        verifyOrder {
            ipsService.xml2wfd("<xml />", targetPath)
            spy.deployDocumentObjectsInternal(listOf(block), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `progress report includes base templates and the deploy tasks handling each item`() {
        // given
        val baseTemplate = BaseTemplateBuilder("BT_1").build()
        val template = aTemplate("T_1", listOf(ImageRef("I_1")))
        val contents = listOf(BaseAreaContent("Footer", listOf(ImageRef("I_1"), ImageRef("I_2")), listOf("T_1"), emptyList()))
        every { baseTemplateContentResolver.resolve(baseTemplate) } returns contents
        every { imageRepository.find("I_1") } returns aImage("I_1")
        every { imageRepository.find("I_2") } returns aImage("I_2")
        every { resourcePathProvider.getDocumentObjectPath(any<DocumentObject>()) } returns "icm://T_1.jld".toIcmPath()
        every { resourcePathProvider.getImagePath(any()) } returns "icm://image.jpg".toIcmPath()
        every { resourcePathProvider.getBaseTemplatePath(baseTemplate) } returns "icm://BT_1.wfd".toIcmPath()
        every { statusTrackingRepository.findEventsRelevantToOutput(any(), any(), any()) } returns listOf(Active())
        every {
            statusTrackingRepository.findEventsRelevantToOutput("BT_1", ResourceType.BaseTemplate, any())
        } returns listOf(
            Deployed(Uuid.random(), Clock.System.now(), config.inspireOutput, "icm://BT_1.wfd".toIcmPath(), warnings = listOf("ignored rule"))
        )

        // when
        val report = progressReporter.createProgressReport(listOf(template), listOf(baseTemplate))

        // then
        val baseTemplateItem = report.items[Pair("BT_1", ResourceType.BaseTemplate)] as ReportedBaseTemplate
        baseTemplateItem.contents.shouldBeEqualTo(contents)
        baseTemplateItem.deployKind.shouldBeEqualTo(DeployKind.Keep)
        baseTemplateItem.lastStatus.warnings.shouldBeEqualTo(listOf("ignored rule"))
        baseTemplateItem.deployTasks.toList().shouldBeEqualTo(listOf(DeployTask.DeployBaseTemplates))
        report.items[Pair("T_1", ResourceType.DocumentObject)]!!.deployTasks.toList()
            .shouldBeEqualTo(listOf(DeployTask.DeployDocumentObjects))
        report.items[Pair("I_1", ResourceType.Image)]!!.deployTasks.toList()
            .shouldBeEqualTo(listOf(DeployTask.DeployBaseTemplates, DeployTask.DeployDocumentObjects))
        report.items[Pair("I_2", ResourceType.Image)]!!.deployTasks.toList()
            .shouldBeEqualTo(listOf(DeployTask.DeployBaseTemplates))
    }

    @Test
    fun `deployBaseTemplates reports a failed build without deploying its resources and continues`() {
        // given
        val failing = BaseTemplateBuilder("BT_1").build()
        val other = BaseTemplateBuilder("BT_2").build()
        val failingPath = "icm://Interactive/BaseTemplates/BT_1.wfd".toIcmPath()
        val otherPath = "icm://Interactive/BaseTemplates/BT_2.wfd".toIcmPath()
        val contents = listOf(BaseAreaContent("Footer", listOf(ImageRef("I_1")), listOf("T_1"), emptyList()))
        every { baseTemplateRepository.listAll() } returns listOf(failing, other)
        every { baseTemplateContentResolver.resolve(failing) } returns contents
        every { baseTemplateBuilder.buildBaseTemplate(failing, contents) } throws IllegalArgumentException("duplicate flow names")
        every { baseTemplateBuilder.buildBaseTemplate(other) } returns "<xml />"
        every { resourcePathProvider.getBaseTemplatePath(failing) } returns failingPath
        every { resourcePathProvider.getBaseTemplatePath(other) } returns otherPath
        every { ipsService.xml2wfd(any(), any<IcmPath>()) } returns OperationResult.Success
        every { statusTrackingRepository.findLastEventRelevantToOutput(any(), any(), any()) } returns Active()
        every {
            statusTrackingRepository.error(any(), any<Uuid>(), any(), any(), any(), any(), any())
        } returns aErrorStatus("BT_1")
        every {
            statusTrackingRepository.deployed(any(), any<Uuid>(), any(), any(), any(), any(), any(), any())
        } returns aDeployedStatus("BT_2")

        // when
        val result = subject().deployBaseTemplates()

        // then
        result.errors.single().message.shouldBeEqualTo("Failed to build base template 'BT_1': duplicate flow names")
        verify(exactly = 0) { statusTrackingRepository.findLastEventRelevantToOutput("I_1", ResourceType.Image, any()) }
        verify(exactly = 0) { ipsService.xml2wfd(any(), failingPath) }
        verify { ipsService.xml2wfd("<xml />", otherPath) }
    }

    @Test
    fun `deployBaseTemplates does not set production approval state when upload fails`() {
        // given
        val baseTemplate = BaseTemplateBuilder("BT_1").build()
        every { baseTemplateRepository.listAll() } returns listOf(baseTemplate)
        every { baseTemplateBuilder.buildBaseTemplate(baseTemplate) } returns "<xml />"
        every { ipsService.xml2wfd(any(), any<IcmPath>()) } returns OperationResult.Failure("Problem")
        every { ipsService.setProductionApprovalState(any<List<IcmPath>>()) } returns OperationResult.Success
        every { resourcePathProvider.getBaseTemplatePath(baseTemplate) } returns "icm://Interactive/BaseTemplates/BT_1.wfd".toIcmPath()
        every { statusTrackingRepository.findLastEventRelevantToOutput(any(), any(), any()) } returns Active()
        every {
            statusTrackingRepository.error(any(), any<Uuid>(), any(), any(), any(), any(), any())
        } returns aDeployedStatus("id")

        // when
        val result = subject().deployBaseTemplates()

        // then
        result.errors.shouldBeOfSize(1)
        verify { ipsService.setProductionApprovalState(eq(emptyList<IcmPath>())) }
    }

    @Test
    fun `deploy list of document objects validates that no document objects are unsupported`() {
        val spy = spyk(subject(listOf("1", "2", "3")))
        every { spy.deployDocumentObjectsInternal(any(), any(), any(), any(), any(), any()) } returns DeploymentResult(
            Uuid.random()
        )
        every { documentObjectRepository.list(any<Op<Boolean>>()) } returns listOf(
            aBlock(id = "1", skip = SkipOptions(true, null, null)),
            aBlock(id = "2", type = DocumentObjectType.Block),
            aBlock(id = "3", skip = SkipOptions(true, null, null)),
        )

        val ex = assertThrows<IllegalArgumentException> { spy.deployDocumentObjects() }

        assertEquals("The following document objects are skipped: [1, 3]. ", ex.message)
        verify(exactly = 1) { documentObjectRepository.list(any<Op<Boolean>>()) }
    }

    @Test
    fun `deploy list of document objects validates that no document objects are `() {
        val spy = spyk(subject(listOf("1", "2", "3")))
        every { spy.deployDocumentObjectsInternal(any(), any(), any(), any(), any(), any()) } returns DeploymentResult(
            Uuid.random()
        )
        every { documentObjectRepository.list(any<Op<Boolean>>()) } returns listOf(
            aBlock(id = "1", internal = true),
            aBlock(id = "2", internal = true),
            aBlock(id = "3", internal = false),
        )

        val ex = assertThrows<IllegalArgumentException> { spy.deployDocumentObjects() }

        assertEquals("The following document objects are internal: [1, 2]. ", ex.message)
        verify(exactly = 1) { documentObjectRepository.list(any<Op<Boolean>>()) }
    }

    @Test
    fun `deploy list of document objects validates that no document are missing`() {
        val spy = spyk(subject(listOf("1", "2", "3")))
        every { spy.deployDocumentObjectsInternal(any(), any(), any(), any(), any(), any()) } returns DeploymentResult(
            Uuid.random()
        )
        every { documentObjectRepository.list(any<Op<Boolean>>()) } returns listOf(
            aBlock(id = "1"),
        )

        val ex = assertThrows<IllegalArgumentException> { spy.deployDocumentObjects() }

        assertEquals("The following document objects were not found: [2, 3]. ", ex.message)
        verify(exactly = 1) { documentObjectRepository.list(any<Op<Boolean>>()) }
    }

    @Test
    fun `deploy list of document objects has all kinds of problems`() {
        val spy = spyk(subject(listOf("1", "2", "3", "5", "6", "7", "8")))
        every { spy.deployDocumentObjectsInternal(any(), any(), any(), any(), any(), any()) } returns DeploymentResult(
            Uuid.random()
        )
        every { documentObjectRepository.list(any<Op<Boolean>>()) } returns listOf(
            aBlock(id = "1"),
            aBlock(id = "2", internal = true),
            aBlock(id = "3"),
            aBlock(id = "5"),
            aBlock(id = "6", skip = SkipOptions(true, null, null)),
            aBlock(id = "7"),
        )

        val ex = assertThrows<IllegalArgumentException> { spy.deployDocumentObjects() }

        assertEquals(
            "The following document objects were not found: [8]. The following document objects are skipped: [6]. The following document objects are internal: [2]. ",
            ex.message
        )
        verify(exactly = 1) { documentObjectRepository.list(any<Op<Boolean>>()) }
    }

    @Test
    fun `deploy list of document objects filters out Email and Sms type document objects`() {
        val spy = spyk(subject(listOf("1", "2", "3")))
        every { spy.deployDocumentObjectsInternal(any(), any(), any(), any(), any(), any()) } returns DeploymentResult(
            Uuid.random()
        )
        every { documentObjectRepository.list(any<Op<Boolean>>()) } returns listOf(
            aBlock(id = "1", type = DocumentObjectType.Email),
            aBlock(id = "2", type = DocumentObjectType.Sms),
            aBlock(id = "3", type = DocumentObjectType.Block),
        )

        spy.deployDocumentObjects()

        verify(exactly = 1) { documentObjectRepository.list(any<Op<Boolean>>()) }
        verify {
            spy.deployDocumentObjectsInternal(match { docObjects ->
                docObjects.size == 1 && docObjects.single().id == "3"
            }, any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `external page objects are included in deploy list`() {
        val spy = spyk(subject(listOf("1", "2", "3", "4")))
        every { spy.deployDocumentObjectsInternal(any(), any(), any(), any(), any(), any()) } returns DeploymentResult(
            Uuid.random()
        )
        every { documentObjectRepository.list(any<Op<Boolean>>()) } returns listOf(
            aBlock(id = "1", type = DocumentObjectType.Block),
            aBlock(id = "2", type = DocumentObjectType.Page, internal = false),
            aBlock(id = "3", type = DocumentObjectType.Template),
            aBlock(id = "4", type = DocumentObjectType.Section),
        )

        spy.deployDocumentObjects()

        verify(exactly = 1) { documentObjectRepository.list(any<Op<Boolean>>()) }
        verify {
            spy.deployDocumentObjectsInternal(match { docObjects ->
                docObjects.size == 4 && docObjects.map { it.id }.containsAll(listOf("1", "2", "3", "4"))
            }, any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `deploy list of document objects excludes internal pages but includes their transitive external dependencies`() {
        val spy = spyk(subject(listOf("template1")))
        every { spy.deployDocumentObjectsInternal(any(), any(), any(), any(), any(), any()) } returns DeploymentResult(
            Uuid.random()
        )

        val block3 = aDocObj("block3", DocumentObjectType.Block)
        val block2 = aDocObj("block2", DocumentObjectType.Block, internal = true, content = listOf(aDocumentObjectRef(block3.id)))
        val block1 = aDocObj("block1", DocumentObjectType.Block)
        val page = aDocObj("page1", DocumentObjectType.Page, internal = true, content = listOf(aDocumentObjectRef(block1.id), aDocumentObjectRef(block2.id)))
        val template = aDocObj("template1", DocumentObjectType.Template, content = listOf(aDocumentObjectRef(page.id)))

        every { documentObjectRepository.list(any<Op<Boolean>>()) } returns listOf(template)
        every { documentObjectRepository.findOrFail("page1") } returns page
        every { documentObjectRepository.findOrFail("block1") } returns block1
        every { documentObjectRepository.findOrFail("block2") } returns block2
        every { documentObjectRepository.findOrFail("block3") } returns block3
        every { documentObjectRepository.find("4") } returns null

        spy.deployDocumentObjects(false)

        verify {
            spy.deployDocumentObjectsInternal(match { docObjects ->
                val ids = docObjects.map { it.id }
                ids.containsAll(listOf("template1", "block1", "block3"))
                    && !ids.contains("page1")
                    && !ids.contains("block2")
            }, any(), any(), any(), any(), any())
        }
    }


    @Test
    fun `deploy list of document objects without dependencies`() {
        val toDeploy = listOf("1", "2", "3")
        val spy = spyk(subject(toDeploy))
        every { spy.deployDocumentObjectsInternal(any(), any(), any(), any(), any(), any()) } returns DeploymentResult(
            Uuid.random()
        )
        val docObjects = listOf(
            aBlock(id = "1", content = listOf(aDocumentObjectRef("4"))),
            aBlock(id = "2", content = listOf(aDocumentObjectRef("5"))),
            aBlock(id = "3", content = listOf(aDocumentObjectRef("6"))),
        )
        every { documentObjectRepository.list(any<Op<Boolean>>()) } returns docObjects
        every { documentObjectRepository.find("4") } returns null

        spy.deployDocumentObjects(true)

        verify(exactly = 1) { documentObjectRepository.list(any<Op<Boolean>>()) }
        verify { spy.deployDocumentObjectsInternal(docObjects, any(), any(), any(), any(), any()) }
    }

    @Test
    fun `deploy list of document objects with recursive dependencies, deduplicates them and skips internal dependencies`() {
        val toDeploy = listOf("1", "2", "3")
        val spy = spyk(subject(toDeploy))
        every { spy.deployDocumentObjectsInternal(any(), any(), any(), any(), any(), any()) } returns DeploymentResult(
            Uuid.random()
        )
        val docObjects = listOf(
            aBlock(id = "1", content = listOf(aDocumentObjectRef("4"))),
            aBlock(id = "2", content = listOf(aDocumentObjectRef("5"))),
            aBlock(id = "3", content = listOf(aDocumentObjectRef("6"))),
        )
        val dependencies = listOf(
            aBlock(id = "4"),
            aBlock(id = "5", content = listOf(aDocumentObjectRef("7"))),
            aBlock(id = "6", content = listOf(aDocumentObjectRef("7"))),
            aBlock(id = "7", content = listOf(aDocumentObjectRef("8"))),
            aBlock(id = "8", internal = true),
        )
        every { documentObjectRepository.list(any<Op<Boolean>>()) } returns docObjects
        for (dependency in dependencies) {
            every { documentObjectRepository.findOrFail(dependency.id) } returns dependency
        }

        spy.deployDocumentObjects()

        verify(exactly = 1) { documentObjectRepository.list(any<Op<Boolean>>()) }
        verify {
            spy.deployDocumentObjectsInternal(match { docObjects ->
                docObjects.size == 7 && docObjects.map { it.id }.containsAll(listOf("1", "2", "3", "4", "5", "6", "7"))
            }, any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `deploy list of document objects with dependencies when dependency is not found`() {
        val toDeploy = listOf("1")
        val spy = spyk(subject(toDeploy))
        every { spy.deployDocumentObjectsInternal(any(), any(), any(), any(), any(), any()) } returns DeploymentResult(
            Uuid.random()
        )
        val docObjects = listOf(
            aBlock(id = "1", content = listOf(aDocumentObjectRef("4"))),
        )
        every { documentObjectRepository.list(any<Op<Boolean>>()) } returns docObjects
        every { documentObjectRepository.findOrFail(any()) } throws IllegalArgumentException("not found")

        val ex = assertThrows<IllegalArgumentException> { spy.deployDocumentObjects() }

        assertEquals("not found", ex.message)
        verify(exactly = 1) { documentObjectRepository.list(any<Op<Boolean>>()) }
        verify(exactly = 1) { documentObjectRepository.findOrFail(any()) }
    }

    @Test
    fun `deployDocumentObjects continues deployment when there is exception during document build`() {
        // given
        val innerBlock = mockObj(aDocObj("B_2"))
        val block = mockObj(aDocObj("B_1", DocumentObjectType.Block, listOf(aDocumentObjectRef(innerBlock.id))))
        val template = mockObj(aDocObj("T_1", DocumentObjectType.Template, listOf(aDocumentObjectRef(block.id))))

        mockBasicSuccessfulIpsOperations()
        every { statusTrackingRepository.findLastEventRelevantToOutput(any(), any(), any()) } returns Active()
        every {
            statusTrackingRepository.deployed(
                any(), any<Uuid>(), any(), any(), any(), any(), any()
            )
        } returns aDeployedStatus("id")
        every { documentObjectRepository.find(template.id) } returns template
        every { documentObjectBuilder.buildDocumentObject(innerBlock) } throws IllegalStateException("Not found")
        every { documentObjectRepository.list(any<Op<Boolean>>()) } returns listOf(template, block, innerBlock)
        every {
            documentObjectBuilder.buildDocumentObject(
                block
            )
        } throws IllegalStateException("Inner block not found")
        every { statusTrackingRepository.error("B_1", any(), any(), any(), any(), any(), any(), any()) } returns aErrorStatus("B_1")
        every { statusTrackingRepository.error("B_2", any(), any(), any(), any(), any(), any(), any()) } returns aErrorStatus("B_2")

        // when
        val result = subject().deployDocumentObjects()

        // then
        result.deployed.shouldBeEqualTo(
            listOf(
                DeploymentInfo(
                    "T_1", ResourceType.DocumentObject, "icm://${template.nameOrId()}".toIcmPath()
                )
            )
        )
        result.errors.shouldBeEqualTo(listOf(DeploymentError("B_2", "Not found"), DeploymentError("B_1", "Inner block not found")))

        verify(exactly = 1) { ipsService.deployJld(any<IcmPath>(), any(), any(), any(), "icm://${template.nameOrId()}".toIcmPath()) }
    }

    @Test
    fun `document object using non-default languages has them registered in the uploaded jld`() {
        // given
        val template = DocumentObjectBuilder("T_1", DocumentObjectType.Template).build()
        val targetPath = "icm://T_1.jld".toIcmPath()
        val uploadedJld = slot<ByteArray>()
        every { documentObjectBuilder.collectLanguages(template) } returns listOf("en_us", "es")
        every { ipsService.extractJld(any(), any(), "<xml/>") } returns
            """{"InteractivePlusJsonDefinition":{"CustomProperties":{"Languages":["en_us"]}}}""".toByteArray()
        every { ipsService.tryUpload(targetPath, capture(uploadedJld)) } returns OperationResult.Success

        // when
        val result = subject().uploadDocumentObject(template, targetPath, "<xml/>")

        // then
        result.shouldBeEqualTo(OperationResult.Success)
        verify(exactly = 0) { ipsService.deployJld(any<IcmPath>(), any(), any(), any(), any<IcmPath>()) }
        uploadedJld.captured.toString(Charsets.UTF_8).shouldBeEqualTo(
            """{"InteractivePlusJsonDefinition":{"CustomProperties":{"Languages":["en_us","es"]}}}"""
        )
    }

    @Test
    fun `document object using only default language is extracted directly to target path`() {
        // given
        val template = DocumentObjectBuilder("T_1", DocumentObjectType.Template).build()
        val targetPath = "icm://T_1.jld".toIcmPath()
        every { documentObjectBuilder.collectLanguages(template) } returns listOf("en_us")
        every { ipsService.deployJld(any<IcmPath>(), any(), any(), any(), targetPath) } returns OperationResult.Success

        // when
        val result = subject().uploadDocumentObject(template, targetPath, "<xml/>")

        // then
        result.shouldBeEqualTo(OperationResult.Success)
        verify(exactly = 0) { ipsService.extractJld(any(), any(), any()) }
        verify(exactly = 0) { ipsService.tryUpload(any<IcmPath>(), any()) }
    }

    @Test
    fun `document object upload fails when jld extraction fails`() {
        // given
        val template = DocumentObjectBuilder("T_1", DocumentObjectType.Template).build()
        val targetPath = "icm://T_1.jld".toIcmPath()
        every { documentObjectBuilder.collectLanguages(template) } returns listOf("en_us", "es")
        every { ipsService.extractJld(any(), any(), any()) } throws IpsClientException("IPS deploy failed")

        // when
        val result = subject().uploadDocumentObject(template, targetPath, "<xml/>")

        // then
        result.shouldBeEqualTo(OperationResult.Failure("IPS deploy failed"))
        verify(exactly = 0) { ipsService.tryUpload(any<IcmPath>(), any()) }
    }

    @Nested
    inner class AddLanguagesToJld {
        private fun registeredLanguages(jld: String) =
            Json.parseToJsonElement(jld).jsonObject["InteractivePlusJsonDefinition"]!!.jsonObject["CustomProperties"]!!
                .jsonObject["Languages"]!!.jsonArray.map { it.jsonPrimitive.content }

        @Test
        fun `appends missing languages after the detected ones`() {
            val jld = """{"InteractivePlusJsonDefinition":{"Type":"Template","Nodes":[],"CustomProperties":{"Languages":["en_us"]}}}"""

            val result = subject().addLanguagesToJld(jld, listOf("en_us", "de", "es"))

            registeredLanguages(result).shouldBeEqualTo(listOf("en_us", "de", "es"))
        }

        @Test
        fun `creates custom properties when they are missing and keeps other content intact`() {
            val jld = """{"InteractivePlusJsonDefinition":{"Type":"Template","Nodes":[{"Width":0.00338666666666667,"Script":"a < b"}]}}"""

            val result = subject().addLanguagesToJld(jld, listOf("en_us", "es"))

            result.shouldBeEqualTo(
                """{"InteractivePlusJsonDefinition":{"Type":"Template","Nodes":[{"Width":0.00338666666666667,"Script":"a < b"}],"CustomProperties":{"Languages":["en_us","es"]}}}"""
            )
        }

        @Test
        fun `keeps other custom properties`() {
            val jld = """{"InteractivePlusJsonDefinition":{"CustomProperties":{"Other":true,"Languages":["en_us"]}}}"""

            val result = subject().addLanguagesToJld(jld, listOf("es"))

            result.shouldBeEqualTo("""{"InteractivePlusJsonDefinition":{"CustomProperties":{"Other":true,"Languages":["en_us","es"]}}}""")
        }

        @Test
        fun `returns original jld when all languages are already registered`() {
            val jld = """{ "InteractivePlusJsonDefinition": { "CustomProperties": { "Languages": ["en_us", "es"] } } }"""

            subject().addLanguagesToJld(jld, listOf("es", "en_us")).shouldBeEqualTo(jld)
        }

        @Test
        fun `handles byte order mark`() {
            val jld = "﻿" + """{"InteractivePlusJsonDefinition":{}}"""

            registeredLanguages(subject().addLanguagesToJld(jld, listOf("es"))).shouldBeEqualTo(listOf("es"))
        }

        @Test
        fun `fails when the jld has no interactive definition`() {
            assertThrows<IllegalArgumentException> { subject().addLanguagesToJld("""{"Other":{}}""", listOf("es")) }
        }
    }

    @Test
    fun `display rules are deployed correctly`() {
        DisplayRuleBuilder("skipped")
            .comparison { value("a").equals().value(Function.UpperCase(Literal("", LiteralDataType.String))) }
            .internal(false)
            .build()
            .mock()
        val ruleWithFunction = DisplayRuleBuilder("withFunction")
            .comparison { value("a").equals().value(Function.UpperCase(Literal("", LiteralDataType.String))) }
            .internal(false)
            .build()
            .mock()
        val ruleWithInvalidMetadata = DisplayRuleBuilder("invalidMetadata")
            .comparison { value("a").equals().value("b") }
            .metadata("Brand") { string("value") }
            .internal(false)
            .build()
            .mock()
        val validRule = DisplayRuleBuilder("valid")
            .comparison { value("a").equals().value("b") }
            .internal(false)
            .build()
            .mock()
        val failedUpload = DisplayRuleBuilder("failed")
            .comparison { value("a").equals().value("b") }
            .internal(false)
            .build()
            .mock()
        val withTargetId = DisplayRuleBuilder("withTargetId")
            .targetId("targetRule")
            .internal(false)
            .build()
            .mock()
        DisplayRuleBuilder("targetRule")
            .comparison { value("a").equals().value("b") }
            .internal(false)
            .build()
            .mock()
        val block = mockObj(aDocObj("B_1", DocumentObjectType.Block, listOf(
            aParagraph(displayRuleRef = DisplayRuleRef(ruleWithFunction.id)),
            aParagraph(displayRuleRef = DisplayRuleRef(ruleWithInvalidMetadata.id)),
            aParagraph(displayRuleRef = DisplayRuleRef(validRule.id)),
            aParagraph(displayRuleRef = DisplayRuleRef(failedUpload.id)),
            aParagraph(displayRuleRef = DisplayRuleRef(withTargetId.id)),
        )))
        val template = mockObj(aDocObj("T_1", DocumentObjectType.Template, listOf(aDocumentObjectRef(block.id))))
        mockBasicSuccessfulIpsOperations()
        every { statusTrackingRepository.findLastEventRelevantToOutput(any(), any(), any()) } returns Active()
        every { statusTrackingRepository.findLastEventRelevantToOutput("skipped", any(), any()) } returns Deployed(Uuid.random(), Clock.System.now(), InspireOutput.Interactive, "".toIcmPath())
        every { statusTrackingRepository.deployed( any(), any<Uuid>(), any(), any(), any(), any(), any() ) } returns aDeployedStatus("id")
        every { statusTrackingRepository.error( any(), any<Uuid>(), any(), any(), any(), any(), any(), any() ) } returns aDeployedStatus("id")
        every { documentObjectRepository.find(template.id) } returns template
        every { documentObjectRepository.list(any<Op<Boolean>>()) } returns listOf(template, block)
        every { ipsService.tryUpload("icm://Interactive/tenant/Rules/defaultFolder/valid.jrd".toIcmPath(), any()) } returns OperationResult.Success
        every { ipsService.tryUpload("icm://Interactive/tenant/Rules/defaultFolder/failed.jrd".toIcmPath(), any()) } returns OperationResult.Failure("oops")
        every { ipsService.tryUpload("icm://Interactive/tenant/Rules/defaultFolder/targetRule.jrd".toIcmPath(), any()) } returns OperationResult.Success

        val result = subject().deployDocumentObjects()

        result.warnings.shouldBeEqualTo(listOf(
            DeploymentWarning(
                "withFunction",
                "External display rule 'withFunction' contains functions. Will fallback to internal display rule"
            )
        ))
        result.errors.shouldBeEqualTo(listOf(
            DeploymentError(
                "invalidMetadata",
                "Metadata of display rule 'invalidMetadata' contains invalid keys: [Brand]"
            ),
            DeploymentError("failed", "oops")
        ))
        result.deployed.shouldBeEqualTo(listOf(
            DeploymentInfo("valid", ResourceType.DisplayRule, "icm://Interactive/tenant/Rules/defaultFolder/valid.jrd".toIcmPath()),
            DeploymentInfo(
                "targetRule",
                ResourceType.DisplayRule,
                "icm://Interactive/tenant/Rules/defaultFolder/targetRule.jrd".toIcmPath()
            ),
            DeploymentInfo("B_1", ResourceType.DocumentObject, "icm://B_1name".toIcmPath()),
            DeploymentInfo("T_1", ResourceType.DocumentObject, "icm://T_1name".toIcmPath())
        ))
    }

    @Test
    fun `skipped external display rules and rules targeting them are not deployed`() {
        val skippedRule = DisplayRuleBuilder("skipped")
            .comparison { value("a").equals().value("b") }
            .internal(false)
            .skip("Placeholder")
            .build()
            .mock()
        DisplayRuleBuilder("skippedTarget")
            .comparison { value("a").equals().value("b") }
            .internal(false)
            .skip()
            .build()
            .mock()
        val ruleTargetingSkipped = DisplayRuleBuilder("targetingSkipped")
            .targetId("skippedTarget")
            .internal(false)
            .build()
            .mock()
        val block = mockObj(
            DocumentObjectBuilder("B_1", DocumentObjectType.Block)
                .paragraph { string("Skipped rule").displayRuleRef(skippedRule.id) }
                .paragraph { string("Rule targeting skipped rule").displayRuleRef(ruleTargetingSkipped.id) }
                .build()
        )
        val template = mockObj(DocumentObjectBuilder("T_1", DocumentObjectType.Template).documentObjectRef(block.id).build())
        mockBasicSuccessfulIpsOperations()
        every { statusTrackingRepository.findLastEventRelevantToOutput(any(), any(), any()) } returns Active()
        every { statusTrackingRepository.deployed(any(), any<Uuid>(), any(), any(), any(), any(), any()) } returns aDeployedStatus("id")
        every { documentObjectRepository.list(any<Op<Boolean>>()) } returns listOf(template, block)

        val result = subject().deployDocumentObjects()

        result.errors.shouldBeEmpty()
        result.deployed.shouldBeEqualTo(listOf(
            DeploymentInfo("B_1", ResourceType.DocumentObject, "icm://B_1".toIcmPath()),
            DeploymentInfo("T_1", ResourceType.DocumentObject, "icm://T_1".toIcmPath())
        ))
        verify(exactly = 0) { ipsService.tryUpload(any<IcmPath>(), any()) }
    }

    @Test
    fun `display rule deployment fails gracefully when its base template cannot be resolved`() {
        // given
        val ruleWithMissingBaseTemplate = DisplayRuleBuilder("ruleWithMissingBaseTemplate")
            .comparison { value("a").equals().value("b") }
            .baseTemplateRef("missingBaseTemplate")
            .internal(false)
            .build()
            .mock()
        every { baseTemplateRepository.findOrFail("missingBaseTemplate") } throws
                IllegalStateException("Record 'missingBaseTemplate' not found in 'BaseTemplateTable'.")

        val block = mockObj(
            aDocObj(
                "B_1", DocumentObjectType.Block,
                listOf(aParagraph(displayRuleRef = DisplayRuleRef(ruleWithMissingBaseTemplate.id)))
            )
        )
        val template = mockObj(aDocObj("T_1", DocumentObjectType.Template, listOf(aDocumentObjectRef(block.id))))
        mockBasicSuccessfulIpsOperations()
        every { statusTrackingRepository.findLastEventRelevantToOutput(any(), any(), any()) } returns Active()
        every {
            statusTrackingRepository.deployed(any(), any<Uuid>(), any(), any(), any(), any(), any())
        } returns aDeployedStatus("id")
        every {
            statusTrackingRepository.error(any(), any<Uuid>(), any(), any(), any(), any(), any(), any())
        } returns aErrorStatus("ruleWithMissingBaseTemplate")
        every { documentObjectRepository.list(any<Op<Boolean>>()) } returns listOf(template, block)

        // when
        val result = subject().deployDocumentObjects()

        // then: the missing base template is reported as a display rule error but deployment
        // of the remaining document objects still proceeds instead of aborting.
        result.errors.shouldBeEqualTo(listOf(
            DeploymentError(
                "ruleWithMissingBaseTemplate", "Record 'missingBaseTemplate' not found in 'BaseTemplateTable'."
            )
        ))
        result.deployed.shouldBeEqualTo(listOf(
            DeploymentInfo("B_1", ResourceType.DocumentObject, "icm://B_1name".toIcmPath()),
            DeploymentInfo("T_1", ResourceType.DocumentObject, "icm://T_1name".toIcmPath())
        ))
    }

    @Test
    fun `deployDocumentObjects deploys a standalone block inheriting baseTemplate from its ancestor template`() {
        // given
        val block = mockObj(aDocObj("B_1", DocumentObjectType.Block, internal = false))
        val localSubject = subject(listOf(block.id))
        val template = mockObj(
            aDocObj(
                "T_1", DocumentObjectType.Template,
                content = listOf(aDocumentObjectRef(block.id)),
                internal = false,
                baseTemplate = "icm://Interactive/tenant/BaseTemplates/inherited.wfd",
            )
        )
        every { documentObjectRepository.list(any<Op<Boolean>>()) } returns listOf(block)
        every { documentObjectRepository.listAll() } returns listOf(block, template)
        every { documentObjectBuilder.buildDocumentObject(any()) } answers { firstArg<DocumentObject>().id }
        every { resourcePathProvider.getDocumentObjectPath(any()) } answers { "icm://${firstArg<DocumentObject>().id}".toIcmPath() }
        mockBasicSuccessfulIpsOperations()
        every { statusTrackingRepository.findLastEventRelevantToOutput(any(), any(), any()) } returns Active()
        every {
            statusTrackingRepository.deployed(any(), any<Uuid>(), any(), any(), any(), any(), any())
        } returns aDeployedStatus("id")

        // when
        localSubject.deployDocumentObjects(true)

        // then
        verify {
            documentObjectBuilder.buildDocumentObject(
                withArg { it.baseTemplate.shouldBeEqualTo(LiteralBaseTemplatePath("icm://Interactive/tenant/BaseTemplates/inherited.wfd")) }
            )
        }
    }

    @Test
    fun `deployDocumentObjects deploys an external display rule inheriting baseTemplate from the document object that introduced it`() {
        // given
        val rule = DisplayRuleBuilder("R_1")
            .comparison { value("a").equals().value("b") }
            .internal(false)
            .build()
            .mock()
        val block = mockObj(
            aDocObj(
                "B_1", DocumentObjectType.Block,
                content = listOf(aParagraph(displayRuleRef = DisplayRuleRef(rule.id))),
                internal = false,
                baseTemplate = "icm://Interactive/tenant/BaseTemplates/inherited.wfd",
            )
        )
        every { documentObjectRepository.list(any<Op<Boolean>>()) } returns listOf(block)
        every { documentObjectRepository.listAll() } returns listOf(block)
        every { documentObjectBuilder.buildDocumentObject(any()) } returns "<xml />"
        every { resourcePathProvider.getDocumentObjectPath(any()) } answers { "icm://${firstArg<DocumentObject>().id}".toIcmPath() }
        every { resourcePathProvider.getDisplayRulePath(any()) } returns "icm://Interactive/$tenant/Rules/defaultFolder/${rule.id}.jrd".toIcmPath()
        every { ipsService.tryUpload(any<IcmPath>(), any()) } returns OperationResult.Success
        mockBasicSuccessfulIpsOperations()
        every { statusTrackingRepository.findLastEventRelevantToOutput(any(), any(), any()) } returns Active()
        every {
            statusTrackingRepository.deployed(any(), any<Uuid>(), any(), any(), any(), any(), any())
        } returns aDeployedStatus("id")

        // when
        subject().deployDocumentObjects()

        // then
        verify {
            ipsService.tryUpload(
                "icm://Interactive/$tenant/Rules/defaultFolder/${rule.id}.jrd".toIcmPath(),
                withArg {
                    String(it).contains("map://interactive/BaseTemplates/inherited.wfd").shouldBeEqualTo(true)
                }
            )
        }
    }

    private fun mockBasicDocumentObjects() {
        val blocks = List(2) {
            mockDocumentObject(
                aBlock(
                    it.toString(), listOf(
                        Paragraph(
                            listOf(
                                Paragraph.Text(
                                    listOf(StringValue("some text $it"), VariableRef("some var $it")), null, null
                                )
                            ), null, null
                        )
                    )
                )
            )
        }
        val templates = List(1) {
            mockDocumentObject(aTemplate((it + 2).toString(), listOf(aDocumentObjectRef("$it"))))
        }
        every { documentObjectRepository.list(any<Op<Boolean>>()) } returns blocks + templates
    }

    private fun mockDocumentObject(documentObject: DocumentObject): DocumentObject {
        val interactiveFolder = documentObject.type.toInteractiveFolder()

        val dir = resolveTargetDir(config.defaultTargetFolder, documentObject.targetFolder?.let { IcmPath.from(it) })
        every { resourcePathProvider.getDocumentObjectPath(documentObject) } returns "icm://Interactive/$tenant/$interactiveFolder/$dir/${documentObject.nameOrId()}.jld".toIcmPath()
        every { documentObjectRepository.find(documentObject.id) } returns documentObject
        every { documentObjectRepository.findOrFail(documentObject.id) } returns documentObject

        return documentObject
    }

    private fun Image.mock(success: Boolean = true): Image {
        val image = this
        val sourcePath = image.sourcePath
        val dir = resolveTargetDir(config.defaultTargetFolder)
        every { resourcePathProvider.getImagePath(image) } returns "icm://Interactive/$tenant/Resources/Images/$dir/${image.sourcePath}".toIcmPath()

        every { imageRepository.find(image.id) } returns if (success) {
            image
        } else {
            null
        }
        if (!sourcePath.isNullOrBlank()) {
            every { storage.read(sourcePath) } returns ByteArray(10)
        }

        return image
    }

    private fun DisplayRule.mock(success: Boolean = true): DisplayRule {
        val displayRule = this
        val dir = resolveTargetDir(config.defaultTargetFolder)
        every { resourcePathProvider.getDisplayRulePath(displayRule) } returns IcmPath.from("icm://Interactive/$tenant/Rules/$dir/${displayRule.nameOrId()}.jrd")

        every { displayRuleRepository.find(displayRule.id) } returns if (success) {
            displayRule
        } else {
            null
        }

        if (success) {
            every { displayRuleRepository.findOrFail(displayRule.id) } returns displayRule
        }

        return displayRule
    }

    private fun Attachment.mock(success: Boolean = true): Attachment {
        val attachment = this
        val sourcePath = attachment.sourcePath
        val dir = resolveTargetDir(config.defaultTargetFolder)
        every { resourcePathProvider.getAttachmentPath(attachment) } returns "icm://Interactive/$tenant/Resources/Attachments/$dir/${attachment.sourcePath}".toIcmPath()

        every { attachmentRepository.find(attachment.id) } returns if (success) {
            attachment
        } else {
            null
        }
        if (!sourcePath.isNullOrBlank()) {
            every { storage.read(sourcePath) } returns ByteArray(10)
        }

        return attachment
    }

    private fun mockBasicSuccessfulIpsOperations() {
        every {
            ipsService.deployJld(any(), any(), any(), any(), any<IcmPath>())
        } returns OperationResult.Success
        every { ipsService.setProductionApprovalState(any<List<IcmPath>>()) } returns OperationResult.Success
    }

    private fun verifyBasicIpsOperations(expectedOutputPaths: List<String>, deployCount: Int? = null) {
        val deployCountValue = deployCount ?: expectedOutputPaths.size
        verify(exactly = deployCountValue) { ipsService.deployJld(any(), any(), any(), any(), any<IcmPath>()) }
        verify { ipsService.setProductionApprovalState(expectedOutputPaths.map { it.toIcmPath() }) }
    }

    private fun mockObj(documentObject: DocumentObject): DocumentObject {
        every { documentObjectRepository.find(documentObject.id) } returns documentObject
        every { documentObjectRepository.findOrFail(documentObject.id) } returns documentObject

        if (!(documentObject.internal ?: false)) {
            val xml = "<xml>${documentObject.nameOrId()}</xml>"
            val outputPath = "icm://${documentObject.nameOrId()}"

            every { documentObjectBuilder.buildDocumentObject(documentObject) } returns xml
            every { resourcePathProvider.getDocumentObjectPath(documentObject) } returns outputPath.toIcmPath()
        }
        return documentObject
    }

    @Nested
    inner class StatusTrackingTests {
        @BeforeEach
        fun setup() {
            every { documentObjectBuilder.buildDocumentObject(any()) } returns ""
            every {
                statusTrackingRepository.deployed(
                    any(), any<Uuid>(), any(), any(), any(), any(), any()
                )
            } returns aDeployedStatus("id")
            every {
                statusTrackingRepository.error(
                    any(), any(), any(), any(), any(), any(), any(), any()
                )
            } returns aErrorStatus("id")
            every { statusTrackingRepository.active(any(), any()) } returns aActiveStatus("id")
            every { resourcePathProvider.getDocumentObjectPath(any()) } returns "icm://path".toIcmPath()
            every { ipsService.setProductionApprovalState(any<List<IcmPath>>()) } returns OperationResult.Success
            every { ipsService.tryUpload(any<IcmPath>(), any()) } returns OperationResult.Success
            every { ipsService.deployJld(any(), any(), any(), any(), any<IcmPath>()) } returns OperationResult.Success
            every { imageRepository.find(any()) } returns null
        }

        @Test
        fun `deployDocumentObjects does not do anything when all objects are deployed`() {
            // given
            val docObjects = listOf(
                aDocObj("D_1", content = listOf(ImageRef("I_1"))),
                aDocObj("D_2", content = listOf(ImageRef("I_2"))),
                aDocObj("D_3", content = listOf(ImageRef("I_3"))),
            )
            givenObjectIsDeployed("D_1")
            givenObjectIsDeployed("I_1")
            givenObjectIsDeployed("D_2")
            givenObjectIsDeployed("I_2")
            givenObjectIsDeployed("D_3")
            givenObjectIsDeployed("I_3")

            // when
            runDeploy(docObjects)

            // then
            verify(exactly = 0) { documentObjectBuilder.buildDocumentObject(any()) }
            verify(exactly = 3) { imageRepository.find(any()) }
        }

        @Test
        fun `deployDocumentObjects skips deployed but deploys active and error`() {
            // given
            val docObjects = listOf(
                aDocObj("D_1", content = listOf(ImageRef("I_1"))),
                aDocObj("D_2", content = listOf(ImageRef("I_2"))),
                aDocObj("D_3", content = listOf(ImageRef("I_3"))),
            )
            aImage("I_1").mock()
            aImage("I_2").mock()
            givenObjectIsDeployed("D_1")
            givenObjectIsError("I_1")
            givenObjectIsError("D_2")
            givenObjectIsActive("I_2")
            givenObjectIsActive("D_3")
            givenObjectIsDeployed("I_3")
            every { ipsService.xml2wfd(any(), any<IcmPath>()) } returns OperationResult.Success


            // when
            runDeploy(docObjects)

            // then
            verify(exactly = 2) { documentObjectBuilder.buildDocumentObject(any()) }
            verify(exactly = 1) {
                statusTrackingRepository.deployed(
                    "D_2", any<Uuid>(), any(), any(), any(), any(), any()
                )
            }
            verify(exactly = 1) {
                statusTrackingRepository.deployed(
                    "D_3", any<Uuid>(), any(), any(), any(), any(), any()
                )
            }
            verify(exactly = 1) {
                statusTrackingRepository.deployed(
                    "I_1", any<Uuid>(), any(), any(), any(), any(), any()
                )
            }
            verify(exactly = 1) {
                statusTrackingRepository.deployed(
                    "I_2", any<Uuid>(), any(), any(), any(), any(), any()
                )
            }
        }

        @Test
        fun `deployDocumentObjects records errors`() {
            // given
            val docObjects = listOf(aDocObj("D_1", content = listOf(ImageRef("I_1"))))
            givenObjectIsActive("D_1")
            givenObjectIsActive("I_1")
            aImage("I_1").mock(success = false)
            every { ipsService.deployJld(any(), any(), any(), any(), any<IcmPath>()) } returns OperationResult.Failure("oops")

            // when
            runDeploy(docObjects)

            // then
            verify(exactly = 1) { documentObjectBuilder.buildDocumentObject(any()) }
            verify(exactly = 1) {
                statusTrackingRepository.error(
                    "D_1", any(), any(), any(), any(), any(), "oops", any()
                )
            }
            verify(exactly = 1) {
                statusTrackingRepository.error(
                    "I_1", any(), any(), any(), any(), any(), any(), any()
                )
            }
        }

        @Test
        fun `deployDocumentObjects disallows system metadata`() {
            var count = 0
            for (key in MetadataValidator.DISALLOWED_METADATA) {
                // given
                val docObjects = listOf(aDocObj("D_1", metadata = listOf(IcmMetadata(key, listOf(MetadataPrimitive.Str("value"))))))
                givenObjectIsActive("D_1")

                // when
                val result = runDeploy(docObjects)

                // then
                assertEquals(
                    listOf(DeploymentError("D_1", "Metadata of document object 'D_1' contains invalid keys: [${key}]")),
                    result.errors
                )

                count++
            }

            assertEquals(MetadataValidator.DISALLOWED_METADATA.size, count)
        }

        @Test
        fun `deployDocumentObjects reports path separator in name as forbidden character`() {
            // given
            val docObjects = listOf(DocumentObjectBuilder("D_1", DocumentObjectType.Block).name("folder/block").build())
            givenObjectIsActive("D_1")

            // when
            val result = runDeploy(docObjects)

            // then
            assertEquals(
                listOf(DeploymentError("D_1", "File name 'folder/block.jld' of 'DocumentObject' 'D_1' contains forbidden characters: ['/']")),
                result.errors
            )
            verify(exactly = 0) { ipsService.deployJld(any(), any(), any(), any(), any<IcmPath>()) }
        }

        @Test
        fun `deployDocumentObjects allows other metadata`() {
            // given
            val docObjects = listOf(aDocObj("D_1", metadata = listOf(IcmMetadata("other", listOf(MetadataPrimitive.Str("value"))))))
            givenObjectIsActive("D_1")

            // when
            val result = runDeploy(docObjects)

            // then
            assertEquals(listOf(DeploymentInfo("D_1", ResourceType.DocumentObject, "icm://path".toIcmPath())), result.deployed)
        }

        @Test
        fun `deployImages disallows system metadata`() {
            var count = 0
            for (key in MetadataValidator.IMAGE_DISALLOWED_METADATA) {
                // given
                val docObjects = listOf(aDocObj("D_1", content = listOf(ImageRef("I_1"))))
                givenObjectIsActive("D_1")
                givenObjectIsActive("I_1")
                aImage("I_1", metadata = listOf(IcmMetadata(key, listOf(MetadataPrimitive.Str("value"))))).mock()

                // when
                val result = runDeploy(docObjects)

                // then
                assertEquals(
                    listOf(DeploymentError("I_1", "Metadata of image 'I_1' contains invalid keys: [${key}]")),
                    result.errors
                )

                count++
            }

            assertEquals(MetadataValidator.IMAGE_DISALLOWED_METADATA.size, count)
        }

        @Test
        fun `deployImages allows Subject metadata`() {
            // given
            val docObjects = listOf(aDocObj("D_1", content = listOf(ImageRef("I_1"))))
            givenObjectIsActive("D_1")
            givenObjectIsActive("I_1")
            aImage("I_1", metadata = listOf(IcmMetadata("other", listOf(MetadataPrimitive.Str("value"))))).mock()

            // when
            val result = runDeploy(docObjects)

            // then
            assertEquals(
                listOf(
                    DeploymentInfo(
                        "I_1",
                        ResourceType.Image,
                        "icm://Interactive/tenant/Resources/Images/defaultFolder/Image_I_1.jpg".toIcmPath()
                    ),
                    DeploymentInfo("D_1", ResourceType.DocumentObject, "icm://path".toIcmPath()),
                ), result.deployed
            )
        }

        @Test
        fun `deployDisplayRules disallows system metadata`() {
            var count = 0
            for (key in MetadataValidator.DISALLOWED_METADATA) {
                // given
                val docObjects = listOf(aDocObj("D_1", content = listOf(aParagraph(displayRuleRef = DisplayRuleRef("R_1")))))
                DisplayRuleBuilder("R_1")
                    .comparison { value("a").equals().value("b") }
                    .internal(false)
                    .metadata(key) { string("value") }
                    .build()
                    .mock()
                givenObjectIsActive("D_1")
                givenObjectIsActive("R_1")

                // when
                val result = runDeploy(docObjects)

                // then
                assertEquals(
                    listOf(DeploymentError("R_1", "Metadata of display rule 'R_1' contains invalid keys: [${key}]")),
                    result.errors
                )

                count++
            }

            assertEquals(MetadataValidator.DISALLOWED_METADATA.size, count)
        }

        @Test
        fun `deployDisplayRules allows other metadata`() {
            // given
            val docObjects = listOf(aDocObj("D_1", content = listOf(aParagraph(displayRuleRef = DisplayRuleRef("R_1")))))
            DisplayRuleBuilder("R_1")
                .comparison { value("a").equals().value("b") }
                .internal(false)
                .metadata("other") { string("value") }
                .build()
                .mock()
            givenObjectIsActive("D_1")
            givenObjectIsActive("R_1")

            // when
            val result = runDeploy(docObjects)

            // then
            assertEquals(
                listOf(
                    DeploymentInfo(
                        "R_1",
                        ResourceType.DisplayRule,
                        "icm://Interactive/tenant/Rules/defaultFolder/R_1.jrd".toIcmPath()
                    ),
                    DeploymentInfo("D_1", ResourceType.DocumentObject, "icm://path".toIcmPath()),
                ), result.deployed
            )

        }

        private fun givenObjectIsActive(id: String) {
            every {
                statusTrackingRepository.findLastEventRelevantToOutput(id, any(), any())
            } returns Active()
        }

        private fun givenObjectIsError(id: String) {
            every {
                statusTrackingRepository.findLastEventRelevantToOutput(id, any(), any())
            } returns Error(
                output = InspireOutput.Designer,
                deploymentId = Uuid.random(),
                timestamp = Clock.System.now(),
                icmPath = "icm://path".toIcmPath(),
                error = "oops"
            )
        }

        private fun givenObjectIsDeployed(id: String) {
            every {
                statusTrackingRepository.findLastEventRelevantToOutput(id, any(), any())
            } returns Deployed(
                output = InspireOutput.Designer,
                deploymentId = Uuid.random(),
                timestamp = Clock.System.now(),
                icmPath = "icm://path".toIcmPath()
            )
        }
    }

    private fun runDeploy(documentObjects: List<DocumentObject>): DeploymentResult {
        val localSubject = subject()
        return localSubject.deployDocumentObjectsInternal(
            documentObjects,
            ResultTrackerImpl(statusTrackingRepository, InspireOutput.Interactive),
            localSubject::uploadDocumentObject,
            localSubject::uploadImage,
            localSubject::uploadAttachment,
            localSubject::uploadDisplayRule
        )
    }

    @Nested
    inner class MetadataPostProcessorTest {
        private val metadataPostProcessor: PostProcessor = subject().clearPostProcessors().first()

        private fun aDeploymentResult(vararg infos: DeploymentInfo) = DeploymentResult(
            deploymentId = Uuid.random(),
            deployed = infos.toMutableList(),
        )

        @Test
        fun `post processor calls writeMetadata with empty list when deployed objects have no metadata`() {
            val doc = DocumentObjectBuilder("doc1", DocumentObjectType.Template).build()
            every { documentObjectRepository.find("doc1") } returns doc

            val result = aDeploymentResult(DeploymentInfo("doc1", ResourceType.DocumentObject, "icm://path/doc1.jld".toIcmPath()))
            metadataPostProcessor(result)

            verify { ipsService.writeMetadata(emptyList()) }
        }

        @Test
        fun `post processor writes metadata for DocumentObject with IcmMetadata`() {
            val targetPath = "icm://path/doc1.jld".toIcmPath()
            val doc = DocumentObjectBuilder("doc1", DocumentObjectType.Template)
                .metadata("myKey") { string("value1") }
                .build()
            every { documentObjectRepository.find("doc1") } returns doc

            val result = aDeploymentResult(DeploymentInfo("doc1", ResourceType.DocumentObject, targetPath))
            metadataPostProcessor(result)

            verify {
                ipsService.writeMetadata(listOf(
                    IcmFileMetadata(targetPath.toString(), mapOf(
                        "myKey" to MetadataValue(listOf(MetadataPrimitive.Str("value1")))
                    ))
                ))
            }
        }

        @Test
        fun `post processor writes metadata for Image with IcmMetadata`() {
            val targetPath = "icm://path/img1.jpg".toIcmPath()
            val img = ImageBuilder("img1")
                .metadata("Subject") { string("landscape") }
                .build()
            every { imageRepository.find("img1") } returns img

            val result = aDeploymentResult(DeploymentInfo("img1", ResourceType.Image, targetPath))
            metadataPostProcessor(result)

            verify {
                ipsService.writeMetadata(listOf(
                    IcmFileMetadata(targetPath.toString(), mapOf(
                        "Subject" to MetadataValue(listOf(MetadataPrimitive.Str("landscape")))
                    ))
                ))
            }
        }

        @Test
        fun `post processor writes metadata for Attachment with IcmMetadata`() {
            val targetPath = "icm://path/att1.pdf".toIcmPath()
            val att = AttachmentBuilder("att1")
                .metadata("Category") { string("report") }
                .build()
            every { attachmentRepository.find("att1") } returns att

            val result = aDeploymentResult(DeploymentInfo("att1", ResourceType.Attachment, targetPath))
            metadataPostProcessor(result)

            verify {
                ipsService.writeMetadata(listOf(
                    IcmFileMetadata(targetPath.toString(), mapOf(
                        "Category" to MetadataValue(listOf(MetadataPrimitive.Str("report")))
                    ))
                ))
            }
        }

        @Test
        fun `post processor writes metadata for DisplayRule with IcmMetadata`() {
            val targetPath = "icm://path/rule1.jrd".toIcmPath()
            val rule = DisplayRuleBuilder("rule1")
                .metadata("other") { string("value") }
                .build()
            every { displayRuleRepository.find("rule1") } returns rule

            val result = aDeploymentResult(DeploymentInfo("rule1", ResourceType.DisplayRule, targetPath))
            metadataPostProcessor(result)

            verify {
                ipsService.writeMetadata(listOf(
                    IcmFileMetadata(targetPath.toString(), mapOf(
                        "other" to MetadataValue(listOf(MetadataPrimitive.Str("value")))
                    ))
                ))
            }
        }

        @Test
        fun `post processor skips TextStyle and ParagraphStyle resources`() {
            val result = aDeploymentResult(
                DeploymentInfo("ts1", ResourceType.TextStyle, "icm://path/ts1".toIcmPath()),
                DeploymentInfo("ps1", ResourceType.ParagraphStyle, "icm://path/ps1".toIcmPath()),
            )
            metadataPostProcessor(result)

            verify { ipsService.writeMetadata(emptyList()) }
            result.warnings.shouldBeEmpty()
        }

        @Test
        fun `post processor adds warning and skips metadata when repository returns null`() {
            every { documentObjectRepository.find("doc1") } returns null

            val result = aDeploymentResult(DeploymentInfo("doc1", ResourceType.DocumentObject, "icm://path/doc1.jld".toIcmPath()))
            metadataPostProcessor(result)

            verify { ipsService.writeMetadata(emptyList()) }
            result.warnings.shouldBeOfSize(1)
        }

        @Test
        fun `post processor writes categorization as prefixed metadata fields`() {
            val targetPath = "icm://path/doc1.jld".toIcmPath()
            val doc = DocumentObjectBuilder("doc1", DocumentObjectType.Template)
                .categorization("MyCat") { string("fieldA", "valueA") }
                .build()
            every { documentObjectRepository.find("doc1") } returns doc

            val result = aDeploymentResult(DeploymentInfo("doc1", ResourceType.DocumentObject, targetPath))
            metadataPostProcessor(result)

            verify {
                ipsService.writeMetadata(listOf(
                    IcmFileMetadata(targetPath.toString(), mapOf(
                        "MyCat_fieldA" to MetadataValue(listOf(MetadataPrimitive.Str("valueA"))),
                        "Assigned Categorizations" to MetadataValue(listOf(MetadataPrimitive.Str("MyCat")))
                    ))
                ))
            }
        }

        @Test
        fun `post processor includes all categorization names in Assigned Categorizations`() {
            val targetPath = "icm://path/doc1.jld".toIcmPath()
            val doc = DocumentObjectBuilder("doc1", DocumentObjectType.Template)
                .categorization("CatA") { string("field1", "v1") }
                .categorization("CatB") { string("field2", "v2") }
                .build()
            every { documentObjectRepository.find("doc1") } returns doc

            val result = aDeploymentResult(DeploymentInfo("doc1", ResourceType.DocumentObject, targetPath))
            metadataPostProcessor(result)

            verify {
                ipsService.writeMetadata(listOf(
                    IcmFileMetadata(targetPath.toString(), mapOf(
                        "CatA_field1" to MetadataValue(listOf(MetadataPrimitive.Str("v1"))),
                        "CatB_field2" to MetadataValue(listOf(MetadataPrimitive.Str("v2"))),
                        "Assigned Categorizations" to MetadataValue(listOf(MetadataPrimitive.Str("CatA"), MetadataPrimitive.Str("CatB")))
                    ))
                ))
            }
        }

        @Test
        fun `post processor combines IcmMetadata and categorization in single writeMetadata call`() {
            val targetPath = "icm://path/doc1.jld".toIcmPath()
            val doc = DocumentObjectBuilder("doc1", DocumentObjectType.Template)
                .metadata("myKey") { string("myValue") }
                .categorization("MyCat") { string("field1", "val1") }
                .build()
            every { documentObjectRepository.find("doc1") } returns doc

            val result = aDeploymentResult(DeploymentInfo("doc1", ResourceType.DocumentObject, targetPath))
            metadataPostProcessor(result)

            verify {
                ipsService.writeMetadata(listOf(
                    IcmFileMetadata(targetPath.toString(), mapOf(
                        "myKey" to MetadataValue(listOf(MetadataPrimitive.Str("myValue"))),
                        "MyCat_field1" to MetadataValue(listOf(MetadataPrimitive.Str("val1"))),
                        "Assigned Categorizations" to MetadataValue(listOf(MetadataPrimitive.Str("MyCat")))
                    ))
                ))
            }
        }

        @Test
        fun `post processor writes metadata for all deployed items in a single writeMetadata call`() {
            val path1 = "icm://path/doc1.jld".toIcmPath()
            val path2 = "icm://path/img1.jpg".toIcmPath()
            val doc = DocumentObjectBuilder("doc1", DocumentObjectType.Template)
                .metadata("key1") { string("val1") }
                .build()
            val img = ImageBuilder("img1")
                .metadata("Subject") { string("portrait") }
                .build()
            every { documentObjectRepository.find("doc1") } returns doc
            every { imageRepository.find("img1") } returns img

            val result = aDeploymentResult(
                DeploymentInfo("doc1", ResourceType.DocumentObject, path1),
                DeploymentInfo("img1", ResourceType.Image, path2),
            )
            metadataPostProcessor(result)

            verify {
                ipsService.writeMetadata(listOf(
                    IcmFileMetadata(path1.toString(), mapOf("key1" to MetadataValue(listOf(MetadataPrimitive.Str("val1"))))),
                    IcmFileMetadata(path2.toString(), mapOf("Subject" to MetadataValue(listOf(MetadataPrimitive.Str("portrait")))))
                ))
            }
        }
    }

}

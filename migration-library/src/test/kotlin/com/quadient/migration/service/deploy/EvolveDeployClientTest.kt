package com.quadient.migration.service.deploy

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.quadient.migration.api.EvolveConfig
import com.quadient.migration.api.InspireConfig
import com.quadient.migration.api.MigConfig
import com.quadient.migration.api.ProjectConfig
import com.quadient.migration.api.dto.migrationmodel.BaseTemplate
import com.quadient.migration.api.dto.migrationmodel.DocumentObject
import com.quadient.migration.api.dto.migrationmodel.builder.AttachmentBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.BaseTemplateBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.DisplayRuleBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.DocumentObjectBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.EmailObjectBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.ImageBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.ParagraphStyleBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.SmsObjectBuilder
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
import com.quadient.migration.service.Storage
import com.quadient.migration.service.deploy.utility.EvolveFileNameValidator
import com.quadient.migration.service.deploy.utility.MetadataValidatorImpl
import com.quadient.migration.service.deploy.utility.PostProcessImpl
import com.quadient.migration.service.deploy.utility.ConflictDetectorImpl
import com.quadient.migration.service.deploy.utility.DeploymentError
import com.quadient.migration.service.deploy.utility.ProgressReporterImpl
import com.quadient.migration.service.deploy.utility.ResourceType
import com.quadient.migration.service.inspirebuilder.InteractiveDocumentObjectBuilder
import com.quadient.migration.service.InteractiveResourcePathProvider
import com.quadient.migration.service.deploy.utility.DeployOrderImpl
import com.quadient.migration.service.deploy.utility.RefInheritanceServiceImpl
import com.quadient.migration.service.inspirebuilder.BaseTemplateChannelModels
import com.quadient.migration.service.inspirebuilder.BaseTemplateContentResolver
import com.quadient.migration.service.inspirebuilder.InspireBaseTemplateBuilder
import com.quadient.migration.service.inspirebuilder.InspireVariableStructureBuilder
import com.quadient.migration.service.ipsclient.IpsClientException
import com.quadient.migration.service.ipsclient.IpsService
import com.quadient.migration.service.ipsclient.OperationResult
import com.quadient.migration.service.ipsclient.Version
import com.quadient.migration.shared.ContentPlacement
import com.quadient.migration.shared.DocumentObjectType
import com.quadient.migration.shared.IcmPath
import com.quadient.migration.shared.Position
import com.quadient.migration.shared.Size
import com.quadient.migration.shared.toIcmPath
import com.quadient.migration.tools.aDeployedStatus
import com.quadient.migration.tools.aErrorStatus
import com.quadient.migration.tools.aProjectConfig
import com.quadient.migration.tools.shouldBeEmpty
import com.quadient.migration.tools.shouldBeEqualTo
import com.quadient.migration.tools.shouldBeOfSize
import com.quadient.migration.tools.shouldBeOfInstance
import com.quadient.migration.tools.shouldStartWith
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.mockk.verifyOrder
import org.jetbrains.exposed.v1.core.Op
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.slf4j.LoggerFactory
import kotlin.uuid.Uuid

class EvolveDeployClientTest {
    val metadataValidator = MetadataValidatorImpl()
    val pathValidator = EvolveFileNameValidator()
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
    val ipsService = mockk<IpsService>()
    val storage = mockk<Storage>()
    val caClient = mockk<CaApiClient>()
    val resourcePathProvider = mockk<InteractiveResourcePathProvider>()
    val postProcess = mockk<PostProcessImpl>(relaxed = true)
    val inspireVariableStructureBuilder = mockk<InspireVariableStructureBuilder>()

    val evolveConfig = EvolveConfig(
        apiRetryDelayMs = 0L,
        contentAuthorApiKey = "test-api-key",
        companyUrl = "http://localhost:8080",
        holder = "testHolder",
        holderType = "testHolderType",
        publishBlockActionId = "publishBlock",
        publishTemplateActionId = "publishTemplate",
        publishRuleActionId = "publishRule",
        publishStyleDefinitionActionId = "publishStyleDefinition",
        publishBaseTemplateActionId = "publishBaseTemplate",
    )

    val migConfig = MigConfig(inspireConfig = InspireConfig(evolveConfig = evolveConfig))

    val projectConfig = aProjectConfig(
        baseTemplatePath = "icm://Interactive/tenant/BaseTemplates/templ.wfd",
        interactiveTenant = "tenant",
        targetDefaultFolder = "defaultFolder"
    )

    val deployOrder = DeployOrderImpl(documentObjectRepository)
    val refInheritanceService = RefInheritanceServiceImpl(documentObjectRepository)

    val conflictDetector = ConflictDetectorImpl(documentObjectRepository, imageRepository, attachmentRepository, displayRuleRepository, variableStructureRepository, statusTrackingRepository, resourcePathProvider, projectConfig.inspireOutput)
    val progressReporter = ProgressReporterImpl(documentObjectRepository, imageRepository, attachmentRepository, displayRuleRepository, documentObjectBuilder, statusTrackingRepository, resourcePathProvider, projectConfig.inspireOutput, BaseTemplateContentResolver(documentObjectRepository, baseTemplateRepository))

    private fun createSubject(
        projectConfig: ProjectConfig = this.projectConfig,
        migConfig: MigConfig = this.migConfig,
    ) = EvolveDeployClient(
        projectConfig,
        migConfig,
        caClient,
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
        inspireVariableStructureBuilder,
        BaseTemplateContentResolver(documentObjectRepository, baseTemplateRepository),
    )

    private val subject = createSubject()

    private val jld = byteArrayOf(1, 2, 3)
    private val draftGuid = "draft-guid-123"
    private val ruleGuid = "rule-guid-456"
    private val baseTemplatePath = "icm://Interactive/tenant/BaseTemplates/templ.wfd".toIcmPath()
    private val styleDefinitionPath = "icm://Interactive/tenant/CompanyStyles/defaultFolder/nameStyles.jld".toIcmPath()
    private val styleDefinitionBaseTemplatePath = "icm://Interactive/StandardPackage/CompanyStyles/StyleDefinition.wfd".toIcmPath()
    private val styleDefinitionBaseTemplateWfd = byteArrayOf(7, 8, 9)
    private val styleDraftResult = DraftJsonIpsResult(
        draft = CreateDraftResult(guid = draftGuid, url = "http://example.com"),
        result = CreateIcmObjectResult(valid = true)
    )

    @BeforeEach
    fun setup() {
        every { documentObjectBuilder.shouldIncludeInternalDependency(any()) } answers {
            val documentObject = firstArg<com.quadient.migration.api.dto.migrationmodel.DocumentObject>()
            (documentObject.internal ?: false) || documentObject.type == DocumentObjectType.Page
        }
        every { ipsService.extractJld(any(), any(), any()) } returns jld
        every { ipsService.download(any<String>()) } returns jld
        every { ipsService.delete(any<String>()) } returns true
        every { ipsService.listDependencies(any<IcmPath>()) } returns emptyList()
        every { ipsService.setProductionApprovalState(any<List<IcmPath>>()) } returns OperationResult.Success
        every { caClient.targetVersion } returns null
        every { resourcePathProvider.getBaseTemplateFullPath(any(), any()) } answers {
            InteractiveResourcePathProvider(projectConfig).getBaseTemplateFullPath(firstArg(), secondArg())
        }
        every { resourcePathProvider.getDocumentObjectFileName(any()) } answers { callOriginal() }
        every { resourcePathProvider.getImageFileName(any()) } answers { callOriginal() }
        every { resourcePathProvider.getAttachmentFileName(any()) } answers { callOriginal() }
        every { resourcePathProvider.getDisplayRuleFileName(any()) } answers { callOriginal() }
        every { resourcePathProvider.getBaseTemplateFileName(any()) } answers { callOriginal() }
    }

    @Test
    fun `deployStyles creates and publishes style definition draft from standard style definition`() {
        mockStylesToDeploy()
        val memoryLocation = slot<String>()
        every { ipsService.deployStyleJld(any<String>(), any(), capture(memoryLocation)) } returns OperationResult.Success

        subject.deployStyles()

        memoryLocation.captured.shouldStartWith("memory://")
        verifyOrder {
            caClient.downloadFile(styleDefinitionBaseTemplatePath)
            ipsService.tryUpload(styleDefinitionBaseTemplatePath, styleDefinitionBaseTemplateWfd)
            ipsService.setProductionApprovalState(listOf(styleDefinitionBaseTemplatePath))
            ipsService.deployStyleJld(styleDefinitionBaseTemplatePath.toString(), "<delta/>", memoryLocation.captured)
            ipsService.download(memoryLocation.captured)
            caClient.createStyleDefinitionDraft("nameStyles", projectConfig.defaultTargetFolder, jld)
            caClient.executeAction("publishStyleDefinition", draftGuid, ObjectType.CompanyStyleDraft)
        }
        verify { ipsService.delete(memoryLocation.captured) }
        verify { statusTrackingRepository.deployed("ts1", any<Uuid>(), any(), ResourceType.TextStyle, styleDefinitionPath, projectConfig.inspireOutput) }
        verify { statusTrackingRepository.deployed("ps1", any<Uuid>(), any(), ResourceType.ParagraphStyle, styleDefinitionPath, projectConfig.inspireOutput) }
        verify(exactly = 0) { statusTrackingRepository.error(any(), any<Uuid>(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `deployStyles records error status when standard style definition download fails`() {
        mockStylesToDeploy()
        every { caClient.downloadFile(styleDefinitionBaseTemplatePath) } returns HttpResult.Failure(StringErrorWithStatus(404, "File not found"))

        subject.deployStyles()

        val message = "Failed to download '$styleDefinitionBaseTemplatePath' from Evolve: status='404' message=File not found"
        verify { statusTrackingRepository.error("ts1", any<Uuid>(), any(), ResourceType.TextStyle, styleDefinitionPath, projectConfig.inspireOutput, message) }
        verify { statusTrackingRepository.error("ps1", any<Uuid>(), any(), ResourceType.ParagraphStyle, styleDefinitionPath, projectConfig.inspireOutput, message) }
        verify(exactly = 0) { ipsService.tryUpload(any<IcmPath>(), any()) }
        verify(exactly = 0) { ipsService.setProductionApprovalState(any<List<IcmPath>>()) }
        verify(exactly = 0) { ipsService.deployStyleJld(any<String>(), any(), any<String>()) }
        verify(exactly = 0) { caClient.createStyleDefinitionDraft(any(), any(), any()) }
    }

    @Test
    fun `deployStyles records error status and deletes memory location when style JLD deployment fails`() {
        mockStylesToDeploy()
        every { ipsService.deployStyleJld(any<String>(), any(), any<String>()) } returns OperationResult.Failure("IPS failure")

        subject.deployStyles()

        verify { statusTrackingRepository.error("ts1", any<Uuid>(), any(), ResourceType.TextStyle, styleDefinitionPath, projectConfig.inspireOutput, "IPS failure") }
        verify { ipsService.delete(match<String> { it.startsWith("memory://") }) }
        verify(exactly = 0) { caClient.createStyleDefinitionDraft(any(), any(), any()) }
    }

    @Test
    fun `deployStyles records error status when createStyleDefinitionDraft fails`() {
        mockStylesToDeploy()
        val error = ApiBadRequestException(status = 400, title = "Bad Request", detail = "Invalid style definition")
        every { caClient.createStyleDefinitionDraft(any(), any(), any()) } returns HttpResult.Failure(error)

        subject.deployStyles()

        verify { statusTrackingRepository.error("ts1", any<Uuid>(), any(), ResourceType.TextStyle, styleDefinitionPath, projectConfig.inspireOutput, "CA API error 400: Bad Request - Invalid style definition") }
        verify(exactly = 0) { caClient.executeAction(any(), any(), any()) }
    }

    @Test
    fun `deployStyles records error status when executeAction fails`() {
        mockStylesToDeploy()
        val error = ApiBadRequestException(status = 500, title = "Server Error", detail = "Action failed")
        every { caClient.executeAction(any(), any(), any()) } returns HttpResult.Failure(error)

        subject.deployStyles()

        verify { statusTrackingRepository.error("ts1", any<Uuid>(), any(), ResourceType.TextStyle, styleDefinitionPath, projectConfig.inspireOutput, "CA API error 500: Server Error - Action failed") }
        verify(exactly = 0) { statusTrackingRepository.deployed(any(), any<Uuid>(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `deployStyles throws when publishStyleDefinitionActionId is not set`() {
        val configWithoutPublishId = MigConfig(inspireConfig = InspireConfig(evolveConfig = evolveConfig.copy(publishStyleDefinitionActionId = null)))

        val exception = assertThrows<IllegalStateException> { createSubject(migConfig = configWithoutPublishId).deployStyles() }

        exception.message.shouldBeEqualTo("publishStyleDefinitionActionId must be set in migration-config to deploy styles to Evolve output")
        verify(exactly = 0) { caClient.downloadFile(any<IcmPath>()) }
        verify(exactly = 0) { caClient.createStyleDefinitionDraft(any(), any(), any()) }
    }

    @Test
    fun `deployStyles throws when styleDefinitionPath is configured`() {
        val configWithStylePath = aProjectConfig(
            baseTemplatePath = "icm://Interactive/tenant/BaseTemplates/templ.wfd",
            interactiveTenant = "tenant",
            targetDefaultFolder = "defaultFolder",
            styleDefinitionPath = "icm://Interactive/tenant/CompanyStyles/Custom.jld".toIcmPath(),
        )

        val exception = assertThrows<IllegalStateException> { createSubject(projectConfig = configWithStylePath).deployStyles() }

        exception.message.shouldBeEqualTo("Configured styleDefinitionPath 'icm://Interactive/tenant/CompanyStyles/Custom.jld' is not supported for Evolve output")
        verify(exactly = 0) { caClient.downloadFile(any<IcmPath>()) }
        verify(exactly = 0) { caClient.createStyleDefinitionDraft(any(), any(), any()) }
    }

    private fun mockStylesToDeploy() {
        every { resourcePathProvider.getStyleDefinitionPath() } returns styleDefinitionPath
        every { textStyleRepository.listAll() } returns listOf(TextStyleBuilder("ts1").build())
        every { paragraphStyleRepository.listAll() } returns listOf(ParagraphStyleBuilder("ps1").build())
        every { documentObjectBuilder.buildStyleLayoutDelta(any(), any()) } returns "<delta/>"
        every { caClient.downloadFile(styleDefinitionBaseTemplatePath) } returns HttpResult.Success(styleDefinitionBaseTemplateWfd)
        every { ipsService.tryUpload(styleDefinitionBaseTemplatePath, styleDefinitionBaseTemplateWfd) } returns OperationResult.Success
        every { ipsService.deployStyleJld(any<String>(), any(), any<String>()) } returns OperationResult.Success
        every { caClient.createStyleDefinitionDraft(any(), any(), any()) } returns HttpResult.Success(styleDraftResult)
        every { caClient.executeAction(any(), any(), any()) } returns HttpResult.Success(Unit)
        every { statusTrackingRepository.deployed(any(), any<Uuid>(), any(), any(), any(), any(), any()) } returns aDeployedStatus("id")
        every { statusTrackingRepository.error(any(), any<Uuid>(), any(), any(), any(), any(), any(), any()) } returns aErrorStatus("id")
    }

    @Test
    fun `deployBaseTemplates creates and publishes base template draft with mapped structure`() {
        val baseTemplate = BaseTemplateBuilder("BT_1")
            .name("Letter")
            .addPage {
                name("First")
                pageSize(Size.ofMillimeters(210), Size.ofMillimeters(297))
                addArea("Header") { position(mmPosition(10, 10, 190, 30)) }
                addArea("Body") {
                    position(mmPosition(10, 50, 190, 200))
                    flowToNextPage(true)
                }
            }
            .addPage { addArea("Overflow") }
            .build()
        mockBaseTemplatesToDeploy(baseTemplate)

        val result = subject.deployBaseTemplates()

        val expectedStructure = BaseTemplateStructure(
            print = BaseTemplateStructurePrint(
                units = BaseTemplateUnits.Millimeters,
                pageOrder = BaseTemplateStructurePageOrder.Static,
                pages = listOf(
                    BaseTemplateStructurePage(
                        displayName = "First",
                        width = 210.0,
                        height = 297.0,
                        areas = listOf(
                            BaseTemplateStructureArea.Text(
                                displayName = "Header", x = 10.0, y = 10.0, width = 190.0, height = 30.0,
                                documentArea = true, contentId = "Header", flowingToNextPage = false,
                            ),
                            BaseTemplateStructureArea.Text(
                                displayName = "Body", x = 10.0, y = 50.0, width = 190.0, height = 200.0,
                                main = true, documentArea = true, contentId = "Body", flowingToNextPage = true,
                            ),
                        ),
                    ),
                    BaseTemplateStructurePage(
                        displayName = "Page 2",
                        width = 210.0,
                        height = 297.0,
                        areas = listOf(
                            BaseTemplateStructureArea.Text(
                                displayName = "Overflow", x = 15.0, y = 15.0, width = 180.0, height = 267.0,
                                documentArea = true, contentId = "Overflow", flowingToNextPage = false,
                            ),
                        ),
                    ),
                ),
            )
        )
        result.errors.shouldBeEmpty()
        result.deployed.shouldBeOfSize(1)
        verifyOrder {
            caClient.createBaseTemplateDraft("Letter", "defaultFolder".toIcmPath(), expectedStructure, styleDefinitionPath, null)
            caClient.executeAction("publishBaseTemplate", draftGuid, ObjectType.BaseTemplateDraft)
        }
        verify { statusTrackingRepository.deployed("BT_1", any<Uuid>(), any(), ResourceType.BaseTemplate, letterBaseTemplatePath, projectConfig.inspireOutput) }
    }

    @Test
    fun `deployBaseTemplates places area without position 15mm from custom page edges`() {
        val baseTemplate = BaseTemplateBuilder("BT_1")
            .name("Letter")
            .addPage {
                name("First")
                pageSize(Size.ofMillimeters(216), Size.ofMillimeters(279))
                addArea("Body")
            }
            .build()
        mockBaseTemplatesToDeploy(baseTemplate)

        val result = subject.deployBaseTemplates()

        val expectedStructure = BaseTemplateStructure(
            print = BaseTemplateStructurePrint(
                units = BaseTemplateUnits.Millimeters,
                pageOrder = BaseTemplateStructurePageOrder.Static,
                pages = listOf(
                    BaseTemplateStructurePage(
                        displayName = "First",
                        width = 216.0,
                        height = 279.0,
                        areas = listOf(
                            BaseTemplateStructureArea.Text(
                                displayName = "Body", x = 15.0, y = 15.0, width = 186.0, height = 249.0,
                                main = true, documentArea = true, contentId = "Body", flowingToNextPage = false,
                            ),
                        ),
                    ),
                ),
            )
        )
        result.errors.shouldBeEmpty()
        verify { caClient.createBaseTemplateDraft("Letter", "defaultFolder".toIcmPath(), expectedStructure, styleDefinitionPath, null) }
    }

    @Test
    fun `deployBaseTemplates uses area name as display name and keeps interactive flow name as content id`() {
        val baseTemplate = BaseTemplateBuilder("BT_1")
            .name("Letter")
            .addPage {
                name("First")
                pageSize(Size.ofMillimeters(210), Size.ofMillimeters(297))
                addArea("Body") {
                    name("Main body")
                    position(mmPosition(10, 50, 190, 200))
                }
            }
            .build()
        mockBaseTemplatesToDeploy(baseTemplate)

        val result = subject.deployBaseTemplates()

        val expectedStructure = BaseTemplateStructure(
            print = BaseTemplateStructurePrint(
                units = BaseTemplateUnits.Millimeters,
                pageOrder = BaseTemplateStructurePageOrder.Static,
                pages = listOf(
                    BaseTemplateStructurePage(
                        displayName = "First",
                        width = 210.0,
                        height = 297.0,
                        areas = listOf(
                            BaseTemplateStructureArea.Text(
                                displayName = "Main body", x = 10.0, y = 50.0, width = 190.0, height = 200.0,
                                main = true, documentArea = true, contentId = "Body", flowingToNextPage = false,
                            ),
                        ),
                    ),
                ),
            )
        )
        result.errors.shouldBeEmpty()
        verify { caClient.createBaseTemplateDraft("Letter", "defaultFolder".toIcmPath(), expectedStructure, styleDefinitionPath, null) }
    }

    @Test
    fun `deployBaseTemplates omits style definition when it is not deployed in Evolve`() {
        mockBaseTemplatesToDeploy(aLetterBaseTemplate())
        every { caClient.fileExists(styleDefinitionPath) } returns HttpResult.Success(false)

        val result = subject.deployBaseTemplates()

        result.errors.shouldBeEmpty()
        verify { caClient.createBaseTemplateDraft("Letter", "defaultFolder".toIcmPath(), any(), null, null) }
    }

    @Test
    fun `deployBaseTemplates records error and does not publish when createBaseTemplateDraft fails`() {
        mockBaseTemplatesToDeploy(aLetterBaseTemplate())
        val error = ApiBadRequestException(status = 400, title = "Bad Request", detail = "Invalid structure")
        every { caClient.createBaseTemplateDraft(any(), any(), any(), any(), any()) } returns HttpResult.Failure(error)

        val result = subject.deployBaseTemplates()

        val message = "Failed to deploy base template 'Letter' to $letterBaseTemplatePath: CA API error 400: Bad Request - Invalid structure"
        result.errors.shouldBeEqualTo(mutableListOf(DeploymentError("BT_1", message)))
        verify { statusTrackingRepository.error("BT_1", any<Uuid>(), any(), ResourceType.BaseTemplate, letterBaseTemplatePath, projectConfig.inspireOutput, message) }
        verify(exactly = 0) { caClient.executeAction(any(), any(), any()) }
    }

    @Test
    fun `deployBaseTemplates records error when publish action fails`() {
        mockBaseTemplatesToDeploy(aLetterBaseTemplate())
        val error = ApiBadRequestException(status = 500, title = "Server Error", detail = "Action failed")
        every { caClient.executeAction(any(), any(), any()) } returns HttpResult.Failure(error)

        val result = subject.deployBaseTemplates()

        result.errors.shouldBeEqualTo(
            mutableListOf(
                DeploymentError("BT_1", "Failed to deploy base template 'Letter' to $letterBaseTemplatePath: CA API error 500: Server Error - Action failed")
            )
        )
        result.deployed.shouldBeEmpty()
    }

    @Test
    fun `deployBaseTemplates records error when target folder is absolute`() {
        val baseTemplate = BaseTemplateBuilder("BT_1").name("Letter").targetFolder("icm://Interactive/tenant/BaseTemplates")
            .addPage { addArea("Body") }
            .build()
        mockBaseTemplatesToDeploy(baseTemplate)

        val result = subject.deployBaseTemplates()

        result.errors.single().message.shouldBeEqualTo(
            "Failed to deploy base template 'Letter' to icm://Interactive/tenant/BaseTemplates/Letter.wfd: " +
                "TargetFolder 'icm://Interactive/tenant/BaseTemplates' for base template 'BT_1' cannot be absolute for Evolve output"
        )
        verify(exactly = 0) { caClient.createBaseTemplateDraft(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `deployBaseTemplates records error when base template has no areas`() {
        mockBaseTemplatesToDeploy(BaseTemplateBuilder("BT_1").name("Letter").addPage { name("Empty") }.build())

        val result = subject.deployBaseTemplates()

        result.errors.single().message.shouldBeEqualTo(
            "Failed to deploy base template 'Letter' to $letterBaseTemplatePath: Base template 'BT_1' must contain at least one area to be deployed to Evolve output"
        )
        verify(exactly = 0) { caClient.createBaseTemplateDraft(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `deployBaseTemplates records error when an area has base template content placement`() {
        mockBaseTemplatesToDeploy(BaseTemplateBuilder("BT_1").name("Letter").addPage {
            addArea("Body")
            addArea("Footer") { contentPlacement(ContentPlacement.BaseTemplateLocked) }
        }.build())

        val result = subject.deployBaseTemplates()

        result.errors.single().message.shouldBeEqualTo(
            "Failed to deploy base template 'Letter' to $letterBaseTemplatePath: Base template content placement is not " +
                "supported for Evolve output. Set the content placement of flow(s) 'Footer' to Template."
        )
        verify(exactly = 0) { caClient.createBaseTemplateDraft(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `deployBaseTemplates throws when publishBaseTemplateActionId is not set`() {
        val configWithoutPublishId = MigConfig(inspireConfig = InspireConfig(evolveConfig = evolveConfig.copy(publishBaseTemplateActionId = null)))

        val exception = assertThrows<IllegalStateException> { createSubject(migConfig = configWithoutPublishId).deployBaseTemplates() }

        exception.message.shouldBeEqualTo("publishBaseTemplateActionId must be set in migration-config to deploy base templates to Evolve output")
        verify(exactly = 0) { caClient.createBaseTemplateDraft(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `deployBaseTemplates warns that email and sms channels are skipped when base template needs them`() {
        val baseTemplate = aLetterBaseTemplate()
        mockBaseTemplatesToDeploy(baseTemplate)
        every { baseTemplateBuilder.findChannelModels(baseTemplate) } returns BaseTemplateChannelModels(
            email = EmailObjectBuilder("Email_1").build(),
            sms = SmsObjectBuilder("Sms_1").build(),
        )

        val (result, warnings) = captureWarnings { subject.deployBaseTemplates() }

        result.errors.shouldBeEmpty()
        result.deployed.shouldBeOfSize(1)
        warnings.shouldBeEqualTo(
            listOf("Base template 'Letter' should contain Email and SMS channels, but base template channels are not supported in Evolve output. Skipping Email and SMS channels.")
        )
    }

    @Test
    fun `deployBaseTemplates warns that sms channel is skipped when base template needs it`() {
        val baseTemplate = aLetterBaseTemplate()
        mockBaseTemplatesToDeploy(baseTemplate)
        every { baseTemplateBuilder.findChannelModels(baseTemplate) } returns BaseTemplateChannelModels(
            email = null,
            sms = SmsObjectBuilder("Sms_1").build(),
        )

        val (result, warnings) = captureWarnings { subject.deployBaseTemplates() }

        result.deployed.shouldBeOfSize(1)
        warnings.shouldBeEqualTo(
            listOf("Base template 'Letter' should contain SMS channel, but base template channels are not supported in Evolve output. Skipping SMS channel.")
        )
    }

    @Test
    fun `deployBaseTemplates does not warn about channels when base template does not need them`() {
        mockBaseTemplatesToDeploy(aLetterBaseTemplate())

        val (result, warnings) = captureWarnings { subject.deployBaseTemplates() }

        result.deployed.shouldBeOfSize(1)
        warnings.shouldBeEmpty()
    }

    private fun <T> captureWarnings(block: () -> T): Pair<T, List<String>> {
        val logger = LoggerFactory.getLogger(EvolveDeployClient::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        try {
            val result = block()
            return result to appender.list.filter { it.level == Level.WARN }.map { it.formattedMessage }
        } finally {
            logger.detachAppender(appender)
        }
    }

    private val letterBaseTemplatePath = "icm://Interactive/tenant/BaseTemplates/defaultFolder/Letter.wfd".toIcmPath()

    private fun aLetterBaseTemplate() = BaseTemplateBuilder("BT_1").name("Letter").addPage { addArea("Body") }.build()

    private fun mmPosition(x: Int, y: Int, width: Int, height: Int) =
        Position(Size.ofMillimeters(x), Size.ofMillimeters(y), Size.ofMillimeters(width), Size.ofMillimeters(height))

    private fun mockBaseTemplatesToDeploy(vararg baseTemplates: BaseTemplate) {
        every { baseTemplateRepository.listAll() } returns baseTemplates.toList()
        every { resourcePathProvider.getBaseTemplatePath(any<BaseTemplate>()) } answers {
            InteractiveResourcePathProvider(projectConfig).getBaseTemplatePath(firstArg<BaseTemplate>())
        }
        every { resourcePathProvider.getStyleDefinitionPath() } returns styleDefinitionPath
        every { caClient.fileExists(styleDefinitionPath) } returns HttpResult.Success(true)
        every { caClient.createBaseTemplateDraft(any(), any(), any(), any(), any()) } returns
            HttpResult.Success(CreateDraftResult(guid = draftGuid, url = "http://example.com"))
        every { caClient.executeAction(any(), any(), any()) } returns HttpResult.Success(Unit)
        every { baseTemplateBuilder.findChannelModels(any()) } returns BaseTemplateChannelModels(null, null)
        every { statusTrackingRepository.findLastEventRelevantToOutput(any(), any(), any()) } returns Active()
        every { statusTrackingRepository.deployed(any(), any<Uuid>(), any(), any(), any(), any(), any()) } returns aDeployedStatus("id")
        every { statusTrackingRepository.error(any(), any<Uuid>(), any(), any(), any(), any(), any(), any()) } returns aErrorStatus("id")
    }

    @Test
    fun `deployDocumentObjects copies base template from Evolve to local ICM once before building`() {
        val baseTemplateWfd = byteArrayOf(4, 5, 6)
        mockDocumentObjectsToDeploy(
            DocumentObjectBuilder("T1", DocumentObjectType.Template).build(),
            DocumentObjectBuilder("T2", DocumentObjectType.Template).build(),
        )
        every { caClient.downloadFile(baseTemplatePath) } returns HttpResult.Success(baseTemplateWfd)
        every { ipsService.tryUpload(baseTemplatePath, baseTemplateWfd) } returns OperationResult.Success

        val result = subject.deployDocumentObjects()

        result.errors.shouldBeEqualTo(mutableListOf())
        verify(exactly = 1) { caClient.downloadFile(baseTemplatePath) }
        verifyOrder {
            ipsService.tryUpload(baseTemplatePath, baseTemplateWfd)
            documentObjectBuilder.buildDocumentObject(any())
        }
    }

    @Test
    fun `deployDocumentObjects records error and skips JLD deployment when base template copy fails`() {
        mockDocumentObjectsToDeploy(DocumentObjectBuilder("T1", DocumentObjectType.Template).build())
        every { caClient.downloadFile(baseTemplatePath) } returns HttpResult.Failure(StringErrorWithStatus(404, "File not found"))

        val result = subject.deployDocumentObjects()

        result.errors.shouldBeEqualTo(
            mutableListOf(DeploymentError("T1", "Failed to download '$baseTemplatePath' from Evolve: status='404' message=File not found"))
        )
        verify(exactly = 0) { ipsService.tryUpload(any<IcmPath>(), any()) }
        verify(exactly = 0) { ipsService.extractJld(any(), any(), any()) }
        verify(exactly = 0) { ipsService.listDependencies(any<IcmPath>()) }
        verify(exactly = 0) { ipsService.setProductionApprovalState(any<List<IcmPath>>()) }
    }

    @Test
    fun `deployDocumentObjects copies deduplicated base template dependencies to local ICM`() {
        val customBaseTemplatePath = "icm://Interactive/tenant/BaseTemplates/custom.wfd".toIcmPath()
        val image = "icm://Interactive/tenant/Images/logo.jpg".toIcmPath()
        val font = "icm://Interactive/tenant/Fonts/arial.ttf".toIcmPath()
        val flow = "icm://Interactive/tenant/Flows/footer.wfd".toIcmPath()
        mockDocumentObjectsToDeploy(
            DocumentObjectBuilder("T1", DocumentObjectType.Template).build(),
            DocumentObjectBuilder("T2", DocumentObjectType.Template).baseTemplatePath(customBaseTemplatePath.toString()).build(),
        )
        every { caClient.downloadFile(any<IcmPath>()) } answers { HttpResult.Success(firstArg<IcmPath>().toString().toByteArray()) }
        every { ipsService.tryUpload(any<IcmPath>(), any()) } returns OperationResult.Success
        every { ipsService.listDependencies(baseTemplatePath) } returns listOf(image.toString(), font.toString())
        every { ipsService.listDependencies(customBaseTemplatePath) } returns listOf("vcs://Interactive/tenant/Images/logo.jpg", flow.toString())

        val result = subject.deployDocumentObjects()

        result.errors.shouldBeEqualTo(mutableListOf())
        verify(exactly = 1) { caClient.downloadFile(image) }
        verify(exactly = 1) { caClient.downloadFile(font) }
        verify(exactly = 1) { caClient.downloadFile(flow) }
        verifyOrder {
            ipsService.tryUpload(image, any())
            ipsService.tryUpload(font, any())
            ipsService.tryUpload(flow, any())
            documentObjectBuilder.buildDocumentObject(any())
        }
    }

    @Test
    fun `deployDocumentObjects records error and skips JLD deployment when base template dependency copy fails`() {
        val image = "icm://Interactive/tenant/Images/logo.jpg".toIcmPath()
        mockDocumentObjectsToDeploy(DocumentObjectBuilder("T1", DocumentObjectType.Template).build())
        every { caClient.downloadFile(baseTemplatePath) } returns HttpResult.Success(byteArrayOf(4, 5, 6))
        every { caClient.downloadFile(image) } returns HttpResult.Failure(StringErrorWithStatus(404, "File not found"))
        every { ipsService.tryUpload(baseTemplatePath, any()) } returns OperationResult.Success
        every { ipsService.listDependencies(baseTemplatePath) } returns listOf(image.toString())

        val result = subject.deployDocumentObjects()

        result.errors.shouldBeEqualTo(
            mutableListOf(DeploymentError("T1", "Failed to download '$image' from Evolve: status='404' message=File not found"))
        )
        verify(exactly = 0) { ipsService.extractJld(any(), any(), any()) }
    }

    @Test
    fun `deployDocumentObjects sets production approval state on copied base templates and dependencies in local ICM`() {
        val customBaseTemplatePath = "icm://Interactive/tenant/BaseTemplates/custom.wfd".toIcmPath()
        val image = "icm://Interactive/tenant/Images/logo.jpg".toIcmPath()
        val font = "icm://Interactive/tenant/Fonts/arial.ttf".toIcmPath()
        val flow = "icm://Interactive/tenant/Flows/footer.wfd".toIcmPath()
        mockDocumentObjectsToDeploy(
            DocumentObjectBuilder("T1", DocumentObjectType.Template).build(),
            DocumentObjectBuilder("T2", DocumentObjectType.Template).baseTemplatePath(customBaseTemplatePath.toString()).build(),
        )
        every { caClient.downloadFile(any<IcmPath>()) } answers { HttpResult.Success(firstArg<IcmPath>().toString().toByteArray()) }
        every { ipsService.tryUpload(any<IcmPath>(), any()) } returns OperationResult.Success
        every { ipsService.listDependencies(baseTemplatePath) } returns listOf(image.toString(), font.toString())
        every { ipsService.listDependencies(customBaseTemplatePath) } returns listOf(image.toString(), flow.toString())

        val result = subject.deployDocumentObjects()

        result.errors.shouldBeEqualTo(mutableListOf())
        verify(exactly = 1) { ipsService.setProductionApprovalState(any<List<IcmPath>>()) }
        verifyOrder {
            ipsService.tryUpload(flow, any())
            ipsService.setProductionApprovalState(listOf(baseTemplatePath, customBaseTemplatePath, image, font, flow))
            documentObjectBuilder.buildDocumentObject(any())
        }
    }

    @Test
    fun `deployDocumentObjects does not approve files whose copy failed`() {
        val image = "icm://Interactive/tenant/Images/logo.jpg".toIcmPath()
        mockDocumentObjectsToDeploy(DocumentObjectBuilder("T1", DocumentObjectType.Template).build())
        every { caClient.downloadFile(baseTemplatePath) } returns HttpResult.Success(byteArrayOf(4, 5, 6))
        every { caClient.downloadFile(image) } returns HttpResult.Failure(StringErrorWithStatus(404, "File not found"))
        every { ipsService.tryUpload(baseTemplatePath, any()) } returns OperationResult.Success
        every { ipsService.listDependencies(baseTemplatePath) } returns listOf(image.toString())

        subject.deployDocumentObjects()

        verify(exactly = 1) { ipsService.setProductionApprovalState(listOf(baseTemplatePath)) }
    }

    @Test
    fun `deployDocumentObjects continues deployment when setting production approval state fails`() {
        mockDocumentObjectsToDeploy(DocumentObjectBuilder("T1", DocumentObjectType.Template).build())
        every { caClient.downloadFile(baseTemplatePath) } returns HttpResult.Success(byteArrayOf(4, 5, 6))
        every { ipsService.tryUpload(baseTemplatePath, any()) } returns OperationResult.Success
        every { ipsService.setProductionApprovalState(any<List<IcmPath>>()) } returns OperationResult.Failure("IPS failure")

        val result = subject.deployDocumentObjects()

        result.errors.shouldBeEqualTo(mutableListOf())
        verify(exactly = 1) { ipsService.extractJld(baseTemplatePath, any(), any()) }
    }

    @Test
    fun `deployDocumentObjects records error and skips JLD deployment when listing base template dependencies fails`() {
        mockDocumentObjectsToDeploy(DocumentObjectBuilder("T1", DocumentObjectType.Template).build())
        every { caClient.downloadFile(baseTemplatePath) } returns HttpResult.Success(byteArrayOf(4, 5, 6))
        every { ipsService.tryUpload(baseTemplatePath, any()) } returns OperationResult.Success
        every { ipsService.listDependencies(baseTemplatePath) } throws IpsClientException("IPS failure")

        val result = subject.deployDocumentObjects()

        result.errors.shouldBeEqualTo(
            mutableListOf(DeploymentError("T1", "Failed to list dependencies of base template '$baseTemplatePath': IPS failure"))
        )
        verify(exactly = 0) { ipsService.extractJld(any(), any(), any()) }
    }

    @Test
    fun `validateConflicts does not copy base template to local ICM`() {
        mockDocumentObjectsToDeploy(DocumentObjectBuilder("T1", DocumentObjectType.Template).build())
        every { statusTrackingRepository.listAll() } returns emptyList()

        subject.validateConflicts()

        verify(exactly = 0) { caClient.downloadFile(any<IcmPath>()) }
        verify(exactly = 0) { ipsService.tryUpload(any<IcmPath>(), any()) }
    }

    private fun mockDocumentObjectsToDeploy(vararg documentObjects: DocumentObject) {
        val draftResult = DraftJsonIpsResult(
            draft = CreateDraftResult(guid = draftGuid, url = "http://example.com"),
            result = CreateIcmObjectResult(valid = true)
        )
        every { documentObjectRepository.list(any<Op<Boolean>>()) } returns documentObjects.toList()
        every { documentObjectRepository.listAll() } returns documentObjects.toList()
        every { documentObjectRepository.find(any()) } answers { documentObjects.find { it.id == firstArg<String>() } }
        every { statusTrackingRepository.findLastEventRelevantToOutput(any(), any(), any()) } returns Active()
        every { statusTrackingRepository.deployed(any(), any<Uuid>(), any(), any(), any(), any(), any()) } returns aDeployedStatus("id")
        every { statusTrackingRepository.error(any(), any<Uuid>(), any(), any(), any(), any(), any(), any()) } returns aErrorStatus("id")
        every { documentObjectBuilder.buildDocumentObject(any()) } returns "<xml/>"
        every { resourcePathProvider.getDocumentObjectPath(any()) } answers {
            "icm://Interactive/tenant/Templates/${firstArg<DocumentObject>().id}.jld".toIcmPath()
        }
        every { caClient.createTemplateDraft(any(), any(), any(), any()) } returns HttpResult.Success(draftResult)
        every { caClient.executeAction(any(), any(), any()) } returns HttpResult.Success(Unit)
    }

    @Test
    fun `uploadImage delegates to caClient and returns Success`() {
        val image = ImageBuilder("img1").build()
        val targetPath = "icm://path/to/img1.jpg".toIcmPath()
        val data = byteArrayOf(1, 2, 3)
        every { caClient.uploadResource(targetPath, data) } returns HttpResult.Success(Unit)
        every { ipsService.tryUpload(targetPath, data) } returns OperationResult.Success

        val result = subject.uploadImage(image, targetPath, data)

        result.shouldBeOfInstance<OperationResult.Success>()
        verify { caClient.uploadResource(targetPath, data) }
    }

    @Test
    fun `uploadImage returns Failure when caClient returns Failure`() {
        val image = ImageBuilder("img1").build()
        val targetPath = "icm://path/to/img1.jpg".toIcmPath()
        val data = byteArrayOf(1, 2, 3)
        val error = ApiBadRequestException(status = 400, title = "Bad Request", detail = "Invalid image")
        every { caClient.uploadResource(targetPath, data) } returns HttpResult.Failure(error)
        every { ipsService.tryUpload(targetPath, data) } returns OperationResult.Success

        val result = subject.uploadImage(image, targetPath, data)

        result.shouldBeOfInstance<OperationResult.Failure>()
        (result as OperationResult.Failure).message.shouldBeEqualTo("CA API error 400: Bad Request - Invalid image")
    }

    @Test
    fun `uploadImage returns Failure when caClient returns Exception`() {
        val image = ImageBuilder("img1").build()
        val targetPath = "icm://path/to/img1.jpg".toIcmPath()
        val data = byteArrayOf(1, 2, 3)
        every { caClient.uploadResource(targetPath, data) } returns HttpResult.Exception(RuntimeException("connection refused"))
        every { ipsService.tryUpload(targetPath, data) } returns OperationResult.Success

        val result = subject.uploadImage(image, targetPath, data)

        result.shouldBeOfInstance<OperationResult.Failure>()
        (result as OperationResult.Failure).message.shouldBeEqualTo("connection refused")
    }

    @Test
    fun `uploadAttachment delegates to caClient and returns Success`() {
        val attachment = AttachmentBuilder("att1").build()
        val targetPath = "icm://path/to/att1.pdf".toIcmPath()
        val data = byteArrayOf(4, 5, 6)
        every { caClient.uploadResource(targetPath, data) } returns HttpResult.Success(Unit)

        val result = subject.uploadAttachment(attachment, targetPath, data)

        result.shouldBeOfInstance<OperationResult.Success>()
        verify { caClient.uploadResource(targetPath, data) }
    }

    @Test
    fun `uploadAttachment returns Failure when caClient returns Failure`() {
        val attachment = AttachmentBuilder("att1").build()
        val targetPath = "icm://path/to/att1.pdf".toIcmPath()
        val data = byteArrayOf(4, 5, 6)
        val error = ApiBadRequestException(status = 500, title = "Internal Server Error", detail = "Something went wrong")
        every { caClient.uploadResource(targetPath, data) } returns HttpResult.Failure(error)

        val result = subject.uploadAttachment(attachment, targetPath, data)

        result.shouldBeOfInstance<OperationResult.Failure>()
        (result as OperationResult.Failure).message.shouldBeEqualTo("CA API error 500: Internal Server Error - Something went wrong")
    }

    @Test
    fun `uploadDocumentObject for Template creates template draft and executes publish action`() {
        val template = DocumentObjectBuilder("T1", DocumentObjectType.Template).build()
        val targetPath = "icm://Interactive/tenant/T1.jld".toIcmPath()
        val draftResult = DraftJsonIpsResult(
            draft = CreateDraftResult(guid = draftGuid, url = "http://example.com"),
            result = CreateIcmObjectResult(valid = true)
        )
        every { caClient.createTemplateDraft(any(), any(), any(), any()) } returns HttpResult.Success(draftResult)
        every { caClient.executeAction(evolveConfig.publishTemplateActionId, draftGuid, ObjectType.TemplateDraft) } returns HttpResult.Success(Unit)

        val result = subject.uploadDocumentObject(template, targetPath, "<xml/>")

        result.shouldBeOfInstance<OperationResult.Success>()
        verify { caClient.createTemplateDraft(template.nameOrId(), any(), baseTemplatePath, jld) }
        verify { caClient.executeAction(evolveConfig.publishTemplateActionId, draftGuid, ObjectType.TemplateDraft) }
    }

    @Test
    fun `uploadDocumentObject for Page creates template draft and executes publish template action`() {
        val page = DocumentObjectBuilder("P1", DocumentObjectType.Page).build()
        val targetPath = "icm://Interactive/tenant/P1.jld".toIcmPath()
        val draftResult = DraftJsonIpsResult(
            draft = CreateDraftResult(guid = draftGuid, url = "http://example.com"),
            result = CreateIcmObjectResult(valid = true)
        )
        every { caClient.createTemplateDraft(any(), any(), any(), any()) } returns HttpResult.Success(draftResult)
        every { caClient.executeAction(evolveConfig.publishTemplateActionId, draftGuid, ObjectType.TemplateDraft) } returns HttpResult.Success(Unit)

        val result = subject.uploadDocumentObject(page, targetPath, "<xml/>")

        result.shouldBeOfInstance<OperationResult.Success>()
        verify { caClient.createTemplateDraft(page.nameOrId(), any(), baseTemplatePath, jld) }
        verify { caClient.executeAction(evolveConfig.publishTemplateActionId, draftGuid, ObjectType.TemplateDraft) }
    }

    @Test
    fun `uploadDocumentObject for Block creates block draft and executes publish block action`() {
        val block = DocumentObjectBuilder("B1", DocumentObjectType.Block).build()
        val targetPath = "icm://Interactive/tenant/B1.jld".toIcmPath()
        val draftResult = DraftJsonIpsResult(
            draft = CreateDraftResult(guid = draftGuid, url = "http://example.com"),
            result = CreateIcmObjectResult(valid = true)
        )
        every { caClient.createBlockDraft(any(), any(), any(), any()) } returns HttpResult.Success(draftResult)
        every { caClient.executeAction(evolveConfig.publishBlockActionId, draftGuid, ObjectType.BlockDraft) } returns HttpResult.Success<Unit, ApiBadRequestException>(Unit)

        val result = subject.uploadDocumentObject(block, targetPath, "<xml/>")

        result.shouldBeOfInstance<OperationResult.Success>()
        verify { caClient.createBlockDraft(block.nameOrId(), any(), baseTemplatePath, jld) }
        verify { caClient.executeAction(evolveConfig.publishBlockActionId, draftGuid, ObjectType.BlockDraft) }
    }

    @Test
    fun `uploadDocumentObject for Snippet returns Failure`() {
        val snippet = DocumentObjectBuilder("S1", DocumentObjectType.Snippet).build()
        val targetPath = "icm://Interactive/tenant/S1.jld".toIcmPath()

        val result = subject.uploadDocumentObject(snippet, targetPath, "<xml/>")

        result.shouldBeOfInstance<OperationResult.Failure>()
        (result as OperationResult.Failure).message.shouldBeEqualTo("Snippets are not currently supported in Evolve output")
    }

    @Test
    fun `uploadDocumentObject returns Failure when IPS JLD extraction fails`() {
        val block = DocumentObjectBuilder("B1", DocumentObjectType.Block).build()
        val targetPath = "icm://Interactive/tenant/B1.jld".toIcmPath()
        every { ipsService.extractJld(any(), any(), any()) } throws IpsClientException("IPS deploy failed")

        val result = subject.uploadDocumentObject(block, targetPath, "<xml/>")

        result.shouldBeOfInstance<OperationResult.Failure>()
        (result as OperationResult.Failure).message.shouldBeEqualTo("IPS deploy failed")
    }

    @Test
    fun `uploadDocumentObject for Template returns Failure when createTemplateDraft fails`() {
        val template = DocumentObjectBuilder("T1", DocumentObjectType.Template).build()
        val targetPath = "icm://Interactive/tenant/T1.jld".toIcmPath()
        val error = ApiBadRequestException(status = 422, title = "Unprocessable", detail = "Invalid template")
        every { caClient.createTemplateDraft(any(), any(), any(), any()) } returns HttpResult.Failure(error)

        val result = subject.uploadDocumentObject(template, targetPath, "<xml/>")

        result.shouldBeOfInstance<OperationResult.Failure>()
        (result as OperationResult.Failure).message.shouldBeEqualTo("CA API error 422: Unprocessable - Invalid template")
    }

    @Test
    fun `uploadDocumentObject for Block returns Failure when createBlockDraft fails`() {
        val block = DocumentObjectBuilder("B1", DocumentObjectType.Block).build()
        val targetPath = "icm://Interactive/tenant/B1.jld".toIcmPath()
        val error = ApiBadRequestException(status = 400, title = "Bad Request", detail = "Invalid block")
        every { caClient.createBlockDraft(any(), any(), any(), any()) } returns HttpResult.Failure(error)

        val result = subject.uploadDocumentObject(block, targetPath, "<xml/>")

        result.shouldBeOfInstance<OperationResult.Failure>()
        (result as OperationResult.Failure).message.shouldBeEqualTo("CA API error 400: Bad Request - Invalid block")
    }

    @Test
    fun `uploadDocumentObject for Template returns Failure when executeAction fails`() {
        val template = DocumentObjectBuilder("T1", DocumentObjectType.Template).build()
        val targetPath = "icm://Interactive/tenant/T1.jld".toIcmPath()
        val draftResult = DraftJsonIpsResult(
            draft = CreateDraftResult(guid = draftGuid, url = "http://example.com"),
            result = CreateIcmObjectResult(valid = true)
        )
        every { caClient.createTemplateDraft(any(), any(), any(), any()) } returns HttpResult.Success(draftResult)
        val error = ApiBadRequestException(status = 500, title = "Server Error", detail = "Action failed")
        every { caClient.executeAction(any(), any(), any()) } returns HttpResult.Failure(error)

        val result = subject.uploadDocumentObject(template, targetPath, "<xml/>")

        result.shouldBeOfInstance<OperationResult.Failure>()
        (result as OperationResult.Failure).message.shouldBeEqualTo("CA API error 500: Server Error - Action failed")
    }

    @Test
    fun `uploadDocumentObject for Block uses custom baseTemplate when set on document object`() {
        val customBaseTemplate = "icm://Interactive/tenant/BaseTemplates/custom.wfd"
        val block = DocumentObjectBuilder("B1", DocumentObjectType.Block).baseTemplatePath(customBaseTemplate).build()
        val targetPath = "icm://Interactive/tenant/B1.jld".toIcmPath()
        val draftResult = DraftJsonIpsResult(
            draft = CreateDraftResult(guid = draftGuid, url = "http://example.com"),
            result = CreateIcmObjectResult(valid = true)
        )
        every { caClient.createBlockDraft(any(), any(), any(), any()) } returns HttpResult.Success(draftResult)
        every { caClient.executeAction(any(), any(), any()) } returns HttpResult.Success(Unit)

        subject.uploadDocumentObject(block, targetPath, "<xml/>")

        verify { caClient.createBlockDraft(any(), any(), customBaseTemplate.toIcmPath(), any()) }
    }

    @Test
    fun `uploadDocumentObject for Template returns Failure when targetFolder is absolute`() {
        val template = DocumentObjectBuilder("T1", DocumentObjectType.Template).targetFolder("icm://absolute/path").build()
        val targetPath = "icm://Interactive/tenant/T1.jld".toIcmPath()

        val result = subject.uploadDocumentObject(template, targetPath, "<xml/>")

        result.shouldBeOfInstance<OperationResult.Failure>()
        (result as OperationResult.Failure).message.shouldStartWith("TargetFolder")
    }

    @Test
    fun `uploadDocumentObject for Block returns Failure when targetFolder is absolute`() {
        val block = DocumentObjectBuilder("B1", DocumentObjectType.Block).targetFolder("icm://absolute/path").build()
        val targetPath = "icm://Interactive/tenant/B1.jld".toIcmPath()

        val result = subject.uploadDocumentObject(block, targetPath, "<xml/>")

        result.shouldBeOfInstance<OperationResult.Failure>()
        (result as OperationResult.Failure).message.shouldStartWith("TargetFolder")
    }

    @Test
    fun `uploadDocumentObject for Template uses defaultTargetFolder when no specific targetFolder`() {
        val template = DocumentObjectBuilder("T1", DocumentObjectType.Template).build()
        val targetPath = "icm://Interactive/tenant/T1.jld".toIcmPath()
        val draftResult = DraftJsonIpsResult(
            draft = CreateDraftResult(guid = draftGuid, url = "http://example.com"),
            result = CreateIcmObjectResult(valid = true)
        )
        every { caClient.createTemplateDraft(any(), any(), any(), any()) } returns HttpResult.Success(draftResult)
        every { caClient.executeAction(any(), any(), any()) } returns HttpResult.Success(Unit)

        subject.uploadDocumentObject(template, targetPath, "<xml/>")

        verify { caClient.createTemplateDraft(any(), projectConfig.defaultTargetFolder, any(), any()) }
    }

    @Test
    fun `uploadDisplayRule creates rule draft and executes publish rule action`() {
        val rule = DisplayRuleBuilder("R1").name("RuleOne").build()
        val targetPath = "icm://path/to/R1.jrd".toIcmPath()
        val data = byteArrayOf(10, 20, 30)
        val draftResult = CreateDraftWithVFFResult(guid = ruleGuid, url = "http://example.com/rule")
        every { caClient.createRuleDraft(any(), any(), any(), any()) } returns HttpResult.Success(draftResult)
        every { caClient.executeAction(evolveConfig.publishRuleActionId, ruleGuid, ObjectType.RuleDraft) } returns HttpResult.Success<Unit, ApiBadRequestException>(Unit)

        val result = subject.uploadDisplayRule(rule, targetPath, data)

        result.shouldBeOfInstance<OperationResult.Success>()
        verify { caClient.createRuleDraft(rule.nameOrId(), any(), any(), data) }
        verify { caClient.executeAction(evolveConfig.publishRuleActionId, ruleGuid, ObjectType.RuleDraft) }
    }

    @Test
    fun `uploadDisplayRule returns Failure when createRuleDraft fails`() {
        val rule = DisplayRuleBuilder("R1").build()
        val targetPath = "icm://path/to/R1.jrd".toIcmPath()
        val data = byteArrayOf(10, 20, 30)
        val error = ApiBadRequestException(status = 400, title = "Bad Request", detail = "Invalid rule")
        every { caClient.createRuleDraft(any(), any(), any(), any()) } returns HttpResult.Failure(error)

        val result = subject.uploadDisplayRule(rule, targetPath, data)

        result.shouldBeOfInstance<OperationResult.Failure>()
        (result as OperationResult.Failure).message.shouldBeEqualTo("CA API error 400: Bad Request - Invalid rule")
    }

    @Test
    fun `uploadDisplayRule returns Failure when executeAction fails`() {
        val rule = DisplayRuleBuilder("R1").build()
        val targetPath = "icm://path/to/R1.jrd".toIcmPath()
        val data = byteArrayOf(10, 20, 30)
        val draftResult = CreateDraftWithVFFResult(guid = ruleGuid, url = "http://example.com/rule")
        every { caClient.createRuleDraft(any(), any(), any(), any()) } returns HttpResult.Success(draftResult)
        val error = ApiBadRequestException(status = 503, title = "Service Unavailable", detail = "Try later")
        every { caClient.executeAction(any(), any(), any()) } returns HttpResult.Failure(error)

        val result = subject.uploadDisplayRule(rule, targetPath, data)

        result.shouldBeOfInstance<OperationResult.Failure>()
        (result as OperationResult.Failure).message.shouldBeEqualTo("CA API error 503: Service Unavailable - Try later")
    }

    @Test
    fun `uploadDisplayRule returns Failure when targetFolder is absolute`() {
        val rule = DisplayRuleBuilder("R1").targetFolder("icm://absolute/path").build()
        val targetPath = "icm://path/to/R1.jrd".toIcmPath()
        val data = byteArrayOf(10, 20, 30)

        val result = subject.uploadDisplayRule(rule, targetPath, data)

        result.shouldBeOfInstance<OperationResult.Failure>()
        (result as OperationResult.Failure).message.shouldStartWith("TargetFolder")
    }

    @Test
    fun `uploadDisplayRule uses defaultTargetFolder when no specific targetFolder`() {
        val rule = DisplayRuleBuilder("R1").build()
        val targetPath = "icm://path/to/R1.jrd".toIcmPath()
        val data = byteArrayOf(10, 20, 30)
        val draftResult = CreateDraftWithVFFResult(guid = ruleGuid, url = "http://example.com/rule")
        every { caClient.createRuleDraft(any(), any(), any(), any()) } returns HttpResult.Success(draftResult)
        every { caClient.executeAction(any(), any(), any()) } returns HttpResult.Success(Unit)

        subject.uploadDisplayRule(rule, targetPath, data)

        verify { caClient.createRuleDraft(any(), projectConfig.defaultTargetFolder, any(), any()) }
    }

    @Test
    fun `uploadDisplayRule returns Failure on network Exception`() {
        val rule = DisplayRuleBuilder("R1").build()
        val targetPath = "icm://path/to/R1.jrd".toIcmPath()
        val data = byteArrayOf(10, 20, 30)
        every { caClient.createRuleDraft(any(), any(), any(), any()) } returns HttpResult.Exception(RuntimeException("network failure"))

        val result = subject.uploadDisplayRule(rule, targetPath, data)

        result.shouldBeOfInstance<OperationResult.Failure>()
        (result as OperationResult.Failure).message.shouldBeEqualTo("network failure")
    }

    @Test
    fun `uploadDisplayRule returns Failure instead of throwing when base template cannot be resolved`() {
        val rule = DisplayRuleBuilder("R1").baseTemplateRef("missingBaseTemplate").build()
        val targetPath = "icm://path/to/R1.jrd".toIcmPath()
        val data = byteArrayOf(10, 20, 30)
        every { baseTemplateRepository.findOrFail("missingBaseTemplate") } throws
                IllegalStateException("Record 'missingBaseTemplate' not found in 'BaseTemplateTable'.")

        val result = subject.uploadDisplayRule(rule, targetPath, data)

        result.shouldBeOfInstance<OperationResult.Failure>()
        (result as OperationResult.Failure).message.shouldBeEqualTo("Record 'missingBaseTemplate' not found in 'BaseTemplateTable'.")
        verify(exactly = 0) { caClient.createRuleDraft(any(), any(), any(), any()) }
    }

    @Nested
    inner class CategorizationTest {

        @BeforeEach
        fun setup() {
            every { caClient.targetVersion } returns Version(26, 6, 0, 0)
        }

        @Test
        fun `categorization is skipped when targetVersion is null`() {
            every { caClient.targetVersion } returns null
            val img = ImageBuilder("img1").categorization("Cat") { string("key", "val") }.build()
            val targetPath = "icm://path/img1.jpg".toIcmPath()
            val data = byteArrayOf(1, 2, 3)
            every { ipsService.tryUpload(targetPath, data) } returns OperationResult.Success
            every { caClient.uploadResource(targetPath, data) } returns HttpResult.Success(Unit)

            subject.uploadImage(img, targetPath, data)

            verify(exactly = 0) { caClient.setCategorization(any()) }
        }

        @Test
        fun `categorization is skipped when targetVersion is less than 26_6_0_0`() {
            every { caClient.targetVersion } returns Version(26, 5, 9, 9)
            val img = ImageBuilder("img1").categorization("Cat") { string("key", "val") }.build()
            val targetPath = "icm://path/img1.jpg".toIcmPath()
            val data = byteArrayOf(1, 2, 3)
            every { ipsService.tryUpload(targetPath, data) } returns OperationResult.Success
            every { caClient.uploadResource(targetPath, data) } returns HttpResult.Success(Unit)

            subject.uploadImage(img, targetPath, data)

            verify(exactly = 0) { caClient.setCategorization(any()) }
        }

        @Test
        fun `categorization is skipped when DocumentObject has no categorization metadata`() {
            val doc = DocumentObjectBuilder("doc1", DocumentObjectType.Template).build()
            val targetPath = "icm://path/doc1.jld".toIcmPath()
            val draftResult = DraftJsonIpsResult(
                draft = CreateDraftResult(guid = draftGuid, url = "http://example.com"),
                result = CreateIcmObjectResult(valid = true)
            )
            every { caClient.createTemplateDraft(any(), any(), any(), any()) } returns HttpResult.Success(draftResult)
            every { caClient.executeAction(any(), any(), any()) } returns HttpResult.Success(Unit)

            subject.uploadDocumentObject(doc, targetPath, "<xml/>")

            verify(exactly = 0) { caClient.setCategorization(any()) }
        }

        @Test
        fun `setCategorization is called for DocumentObject with categorization`() {
            val targetPath = "icm://Interactive/tenant/defaultFolder/doc1.jld".toIcmPath()
            val doc = DocumentObjectBuilder("doc1", DocumentObjectType.Template)
                .categorization("MyCat") { string("fieldA", "value1") }
                .build()
            val draftResult = DraftJsonIpsResult(
                draft = CreateDraftResult(guid = draftGuid, url = "http://example.com"),
                result = CreateIcmObjectResult(valid = true)
            )
            every { caClient.createTemplateDraft(any(), any(), any(), any()) } returns HttpResult.Success(draftResult)
            every { caClient.executeAction(any(), any(), any()) } returns HttpResult.Success(Unit)
            every { caClient.setCategorization(any()) } returns HttpResult.Success(Unit)

            subject.uploadDocumentObject(doc, targetPath, "<xml/>")

            verify {
                caClient.setCategorization(
                    CategorizationUpdateDto(
                        path = targetPath.toString(),
                        categorizations = listOf(
                            CategorizationDto("MyCat", null, listOf(CategorizationFieldDto("fieldA", listOf("value1"))))
                        )
                    )
                )
            }
        }

        @Test
        fun `setCategorization is called for Image with categorization`() {
            val targetPath = "icm://path/img1.jpg".toIcmPath()
            val img = ImageBuilder("img1")
                .categorization("ImgCat") { string("color", "red") }
                .build()
            val data = byteArrayOf(1, 2, 3)
            every { ipsService.tryUpload(targetPath, data) } returns OperationResult.Success
            every { caClient.uploadResource(targetPath, data) } returns HttpResult.Success(Unit)
            every { caClient.setCategorization(any()) } returns HttpResult.Success(Unit)

            subject.uploadImage(img, targetPath, data)

            verify {
                caClient.setCategorization(
                    CategorizationUpdateDto(
                        path = targetPath.toString(),
                        categorizations = listOf(
                            CategorizationDto("ImgCat", null, listOf(CategorizationFieldDto("color", listOf("red"))))
                        )
                    )
                )
            }
        }

        @Test
        fun `setCategorization is called for Attachment with categorization`() {
            val targetPath = "icm://path/att1.pdf".toIcmPath()
            val att = AttachmentBuilder("att1")
                .categorization("AttCat") { bool("active", true) }
                .build()
            val data = byteArrayOf(4, 5, 6)
            every { caClient.uploadResource(targetPath, data) } returns HttpResult.Success(Unit)
            every { caClient.setCategorization(any()) } returns HttpResult.Success(Unit)

            subject.uploadAttachment(att, targetPath, data)

            verify {
                caClient.setCategorization(
                    CategorizationUpdateDto(
                        path = targetPath.toString(),
                        categorizations = listOf(
                            CategorizationDto("AttCat", null, listOf(CategorizationFieldDto("active", listOf("true"))))
                        )
                    )
                )
            }
        }

        @Test
        fun `setCategorization is called for DisplayRule with categorization`() {
            val targetPath = "icm://path/rule1.jrd".toIcmPath()
            val rule = DisplayRuleBuilder("rule1")
                .categorization("RuleCat") { string("type", "discount") }
                .build()
            val data = byteArrayOf(10, 20, 30)
            every { caClient.createRuleDraft(any(), any(), any(), any()) } returns HttpResult.Success(CreateDraftWithVFFResult(guid = ruleGuid, url = "http://example.com/rule"))
            every { caClient.executeAction(any(), any(), any()) } returns HttpResult.Success(Unit)
            every { caClient.setCategorization(any()) } returns HttpResult.Success(Unit)

            subject.uploadDisplayRule(rule, targetPath, data)

            verify {
                caClient.setCategorization(
                    CategorizationUpdateDto(
                        path = targetPath.toString(),
                        categorizations = listOf(
                            CategorizationDto("RuleCat", null, listOf(CategorizationFieldDto("type", listOf("discount"))))
                        )
                    )
                )
            }
        }

        @Test
        fun `categorization is skipped for resources without categorization metadata`() {
            val img = ImageBuilder("img1").build()
            val targetPath = "icm://path/img1.jpg".toIcmPath()
            val data = byteArrayOf(1, 2, 3)
            every { ipsService.tryUpload(targetPath, data) } returns OperationResult.Success
            every { caClient.uploadResource(targetPath, data) } returns HttpResult.Success(Unit)

            subject.uploadImage(img, targetPath, data)

            verify(exactly = 0) { caClient.setCategorization(any()) }
        }

        @Test
        fun `categorization is skipped when DocumentObject has no categorization metadata and upload succeeds`() {
            val doc = DocumentObjectBuilder("doc1", DocumentObjectType.Template).build()
            val targetPath = "icm://path/doc1.jld".toIcmPath()
            val draftResult = DraftJsonIpsResult(
                draft = CreateDraftResult(guid = draftGuid, url = "http://example.com"),
                result = CreateIcmObjectResult(valid = true)
            )
            every { caClient.createTemplateDraft(any(), any(), any(), any()) } returns HttpResult.Success(draftResult)
            every { caClient.executeAction(any(), any(), any()) } returns HttpResult.Success(Unit)

            subject.uploadDocumentObject(doc, targetPath, "<xml/>")

            verify(exactly = 0) { caClient.setCategorization(any()) }
        }

        @Test
        fun `setCategorization is called once per uploaded item with categorization`() {
            val path1 = "icm://path/doc1.jld".toIcmPath()
            val path2 = "icm://path/doc2.jld".toIcmPath()
            val doc1 = DocumentObjectBuilder("doc1", DocumentObjectType.Template)
                .categorization("Cat") { string("key", "val1") }
                .build()
            val doc2 = DocumentObjectBuilder("doc2", DocumentObjectType.Template)
                .categorization("Cat") { string("key", "val2") }
                .build()
            val draftResult = DraftJsonIpsResult(
                draft = CreateDraftResult(guid = draftGuid, url = "http://example.com"),
                result = CreateIcmObjectResult(valid = true)
            )
            every { caClient.createTemplateDraft(any(), any(), any(), any()) } returns HttpResult.Success(draftResult)
            every { caClient.executeAction(any(), any(), any()) } returns HttpResult.Success(Unit)
            every { caClient.setCategorization(any()) } returns HttpResult.Success(Unit)

            subject.uploadDocumentObject(doc1, path1, "<xml/>")
            subject.uploadDocumentObject(doc2, path2, "<xml/>")

            verify(exactly = 2) { caClient.setCategorization(any()) }
        }

        @Test
        fun `setCategorization is called with all categorizations for the same object`() {
            val targetPath = "icm://path/doc1.jld".toIcmPath()
            val doc = DocumentObjectBuilder("doc1", DocumentObjectType.Template)
                .categorization("CatA") { string("fieldA", "valueA") }
                .categorization("CatB") { string("fieldB", "valueB") }
                .build()
            val draftResult = DraftJsonIpsResult(
                draft = CreateDraftResult(guid = draftGuid, url = "http://example.com"),
                result = CreateIcmObjectResult(valid = true)
            )
            every { caClient.createTemplateDraft(any(), any(), any(), any()) } returns HttpResult.Success(draftResult)
            every { caClient.executeAction(any(), any(), any()) } returns HttpResult.Success(Unit)
            every { caClient.setCategorization(any()) } returns HttpResult.Success(Unit)

            subject.uploadDocumentObject(doc, targetPath, "<xml/>")

            verify {
                caClient.setCategorization(
                    CategorizationUpdateDto(
                        path = targetPath.toString(),
                        categorizations = listOf(
                            CategorizationDto("CatA", null, listOf(CategorizationFieldDto("fieldA", listOf("valueA")))),
                            CategorizationDto("CatB", null, listOf(CategorizationFieldDto("fieldB", listOf("valueB")))),
                        )
                    )
                )
            }
        }
    }
}

package com.quadient.migration.service.deploy

import com.quadient.migration.api.InspireOutput
import com.quadient.migration.api.dto.migrationmodel.StatusTracking
import com.quadient.migration.api.repository.StatusTrackingRepository
import com.quadient.migration.api.dto.migrationmodel.DocumentObject
import com.quadient.migration.data.StatusEvent
import com.quadient.migration.api.dto.migrationmodel.builder.DocumentObjectBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.ParagraphStyleBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.TextStyleBuilder
import com.quadient.migration.api.repository.AttachmentRepository
import com.quadient.migration.api.repository.BaseTemplateRepository
import com.quadient.migration.api.repository.DisplayRuleRepository
import com.quadient.migration.api.repository.DocumentObjectRepository
import com.quadient.migration.api.repository.ImageRepository
import com.quadient.migration.api.repository.ParagraphStyleRepository
import com.quadient.migration.api.repository.TextStyleRepository
import com.quadient.migration.api.repository.VariableRepository
import com.quadient.migration.api.repository.VariableStructureRepository
import com.quadient.migration.service.Storage
import com.quadient.migration.service.deploy.utility.DeployKind
import com.quadient.migration.service.deploy.utility.DeploymentInfo
import com.quadient.migration.service.deploy.utility.DeploymentResult
import com.quadient.migration.service.deploy.utility.LastStatus
import com.quadient.migration.service.deploy.utility.DesignerFileNameValidator
import com.quadient.migration.service.deploy.utility.MetadataValidatorImpl
import com.quadient.migration.service.deploy.utility.PostProcessImpl
import com.quadient.migration.service.deploy.utility.ConflictDetectorImpl
import com.quadient.migration.service.deploy.utility.ProgressReporterImpl
import com.quadient.migration.service.deploy.utility.ProgressReportItem
import com.quadient.migration.service.deploy.utility.ResourceType
import com.quadient.migration.service.inspirebuilder.DesignerDocumentObjectBuilder
import com.quadient.migration.service.DesignerResourcePathProvider
import com.quadient.migration.service.deploy.utility.DeployOrderImpl
import com.quadient.migration.service.deploy.utility.RefInheritanceServiceImpl
import com.quadient.migration.service.ipsclient.IpsService
import com.quadient.migration.shared.IcmFileMetadata
import com.quadient.migration.shared.DocumentObjectType.Block
import com.quadient.migration.shared.IcmMetadata
import com.quadient.migration.shared.MetadataPrimitive
import com.quadient.migration.shared.MetadataValue
import com.quadient.migration.shared.toIcmPath
import com.quadient.migration.tools.aActiveStatusEvent
import com.quadient.migration.tools.aDeployedStatus
import com.quadient.migration.tools.aDeployedStatusEvent
import com.quadient.migration.tools.aErrorStatusEvent
import com.quadient.migration.tools.aProjectConfig
import com.quadient.migration.tools.model.aAttachment
import com.quadient.migration.tools.model.aImage
import com.quadient.migration.tools.shouldBeEqualTo
import com.quadient.migration.tools.shouldBeNull
import com.quadient.migration.tools.shouldNotBeNull
import com.quadient.migration.tools.shouldStartWith
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.time.Clock
import kotlin.time.Instant
import org.jetbrains.exposed.v1.core.Op
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

class DeployClientTest {
    val metadataValidator = MetadataValidatorImpl()
    val pathValidator = DesignerFileNameValidator()
    val documentObjectRepository = mockk<DocumentObjectRepository>()
    val imageRepository = mockk<ImageRepository>()
    val attachmentRepository = mockk<AttachmentRepository>()
    val textStyleRepository = mockk<TextStyleRepository>()
    val paragraphStyleRepository = mockk<ParagraphStyleRepository>()
    val statusTrackingRepository = mockk<StatusTrackingRepository>()
    val documentObjectBuilder = mockk<DesignerDocumentObjectBuilder>()
    val displayRuleRepository = mockk<DisplayRuleRepository>()
    val variableRepository = mockk<VariableRepository>()
    val variableStructureRepository = mockk<VariableStructureRepository>()
    val baseTemplateRepository = mockk<BaseTemplateRepository>()
    val ipsService = mockk<IpsService>()
    val storage = mockk<Storage>()
    val projectConfig = aProjectConfig(output = InspireOutput.Designer)
    val postProcess = PostProcessImpl(ipsService, documentObjectRepository, imageRepository, attachmentRepository, displayRuleRepository, textStyleRepository, paragraphStyleRepository)
    val resourcePathProvider = DesignerResourcePathProvider(projectConfig)
    val conflictDetector = ConflictDetectorImpl(documentObjectRepository, imageRepository, attachmentRepository, displayRuleRepository, variableStructureRepository, statusTrackingRepository, resourcePathProvider, InspireOutput.Designer)
    val progressReporter = ProgressReporterImpl(documentObjectRepository, imageRepository, attachmentRepository, displayRuleRepository, documentObjectBuilder, statusTrackingRepository, resourcePathProvider, InspireOutput.Designer, mockk())
    val deployOrder = DeployOrderImpl(documentObjectRepository)
    val refInheritanceService = RefInheritanceServiceImpl(documentObjectRepository)

    private val subject = DesignerDeployClient(
        projectConfig,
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
        ipsService,
        storage
    )

    @BeforeEach
    fun setup() {
        every { documentObjectBuilder.getProperty("projectConfig") } returns aProjectConfig()
        every { documentObjectBuilder.shouldIncludeInternalDependency(any()) } answers { callOriginal() }
    }

    @Test
    fun `write metadata post processor`() {
        val doc1 = DocumentObjectBuilder("doc1", Block)
            .metadata(IcmMetadata("docMeta", listOf(MetadataPrimitive.Str("v1"))))
            .build()
        val doc2 = DocumentObjectBuilder("doc2", Block)
            .metadata(IcmMetadata("docMeta", listOf(MetadataPrimitive.Str("v2"))))
            .build()
        val img1 = aImage(id = "img2", metadata = listOf(IcmMetadata("imgMeta", listOf(MetadataPrimitive.Str("v3")))))
        val img2 = aImage(id = "img2", metadata = listOf(IcmMetadata("imgMeta", listOf(MetadataPrimitive.Str("v4")))))

        every { documentObjectRepository.find("doc1") } returns doc1
        every { documentObjectRepository.find("doc2") } returns doc2
        every { imageRepository.find("img1") } returns img1
        every { imageRepository.find("img2") } returns img2
        every { ipsService.writeMetadata(any()) } returns Unit

        val deploymentResult = DeploymentResult(Uuid.random()).apply {
            deployed.add(DeploymentInfo("doc1", ResourceType.DocumentObject, "icm://doc1.wfd".toIcmPath()))
            deployed.add(DeploymentInfo("doc2", ResourceType.DocumentObject, "icm://doc2.wfd".toIcmPath()))
            deployed.add(DeploymentInfo("img1", ResourceType.Image, "icm://img1.png".toIcmPath()))
            deployed.add(DeploymentInfo("img2", ResourceType.Image, "icm://img2.png".toIcmPath()))
        }

        subject.postProcessors[0](deploymentResult)

        //path=icm://doc1.wfd, metadata={docMeta=MetadataValue(values=[Str(value=v1)], system=false)}), IcmFileMetadata(path=icm://doc2.wfd, metadata={docMeta=MetadataValue(values=[Str(value=v2)], system=false)}), IcmFileMetadata(path=icm://img1.png, metadata={imgMeta=MetadataValue(values=[Str(value=v3)], system=false)}), IcmFileMetadata(path=icm://img2.png, metadata={imgMeta=MetadataValue(values=[Str(value=v4)], system=false)})]
        verify {
            ipsService.writeMetadata(
                listOf(
                    IcmFileMetadata(
                        path = "icm://doc1.wfd",
                        metadata = mapOf(
                            "docMeta" to MetadataValue(
                                listOf(MetadataPrimitive.Str("v1")),
                                system = false
                            )
                        )
                    ),
                    IcmFileMetadata(
                        path = "icm://doc2.wfd",
                        metadata = mapOf(
                            "docMeta" to MetadataValue(
                                listOf(MetadataPrimitive.Str("v2")),
                                system = false
                            )
                        )
                    ),
                    IcmFileMetadata(
                        path = "icm://img1.png",
                        metadata = mapOf(
                            "imgMeta" to MetadataValue(
                                listOf(MetadataPrimitive.Str("v3")),
                                system = false
                            )
                        )
                    ),
                    IcmFileMetadata(
                        path = "icm://img2.png",
                        metadata = mapOf(
                            "imgMeta" to MetadataValue(
                                listOf(MetadataPrimitive.Str("v4")),
                                system = false
                            )
                        )
                    ),
                )
            )
        }
    }

    @Test
    fun `progress report before first deploy`() {
        every { statusTrackingRepository.listAll() } returns emptyList()

        givenNewExternalDocumentObject("1", deps = listOf("2"))
        givenNewExternalDocumentObject("2", deps = listOf("3", "4"))
        givenNewExternalDocumentObject("3", imageDeps = listOf("1", "2", "3"), attachmentDeps = listOf("1", "2"))
        givenDocumentObject("4", deps = listOf("1", "5"))
        givenDocumentObject("5", deps = listOf("6"))
        givenNewExternalDocumentObject("6", deps = listOf("7"))
        givenNewExternalDocumentObject("7", deps = listOf())
        givenNewImage("1")
        givenNewImage("2")
        givenNewImage("3")
        givenNewAttachment("1")
        givenNewAttachment("2")

        val result = subject.progressReport()

        result.items.size.shouldBeEqualTo(12)
        for (i in arrayOf(1, 2, 3, 6, 7)) {
            result.items[Pair(i.toString(), ResourceType.DocumentObject)].shouldBeNew()
        }
        for (i in arrayOf(4, 5)) {
            result.items[Pair(i.toString(), ResourceType.DocumentObject)].shouldBeInline()
        }
        for (i in arrayOf(1, 2, 3)) {
            result.items[Pair(i.toString(), ResourceType.Image)].shouldBeNew()
        }
        for (i in arrayOf(1, 2)) {
            result.items[Pair(i.toString(), ResourceType.Attachment)].shouldBeNew()
        }
    }

    @Test
    fun `progress report after deploy`() {
        val currentDeployTimestamp = Clock.System.now()
        val deploymentId = Uuid.random()

        givenNewExternalDocumentObject("1", deps = listOf("2"))
        givenChangedExternalDocumentObject("2", deps = listOf("3", "4"), deployTimestamp = currentDeployTimestamp, deploymentId = deploymentId)
        givenChangedExternalDocumentObject("8", deps = listOf("3", "4"), deployTimestamp = currentDeployTimestamp, icmPath = "icm://other.wfd", deploymentId = deploymentId)
        givenExistingExternalDocumentObject("3", imageDeps = listOf("1", "2", "3"), attachmentDeps = listOf("1", "2"), deployTimestamp = currentDeployTimestamp, deploymentId = deploymentId)
        givenDocumentObject("4", deps = listOf("1", "5"))
        givenDocumentObject("5", deps = listOf("6"))
        givenNewExternalDocumentObject("6", deps = listOf("7"))
        givenNewExternalDocumentObject("7", deps = listOf())
        givenNewImage("1")
        givenChangedImage("2", deployTimestamp = currentDeployTimestamp, deploymentId = deploymentId)
        givenNewImage("3")
        givenNewAttachment("1")
        givenChangedAttachment("2", deployTimestamp = currentDeployTimestamp, deploymentId = deploymentId)

        every { statusTrackingRepository.listAll() } returns listOf(
            aDeployedStatus("random", deploymentId = deploymentId, timestamp = currentDeployTimestamp),
        )

        val result = subject.progressReport()

        result.items.size.shouldBeEqualTo(13)
        for (i in arrayOf(1, 6, 7)) {
            result.items[Pair(i.toString(), ResourceType.DocumentObject)].shouldBeNew()
        }
        for (i in arrayOf(2)) {
            result.items[Pair(i.toString(), ResourceType.DocumentObject)].shouldBeOverwrite()
        }
        for (i in arrayOf(3)) {
            result.items[Pair(i.toString(), ResourceType.DocumentObject)].shouldBeKept()
        }
        for (i in arrayOf(4, 5)) {
            result.items[Pair(i.toString(), ResourceType.DocumentObject)].shouldBeInline()
        }
        for (i in arrayOf(1, 3)) {
            result.items[Pair(i.toString(), ResourceType.Image)].shouldBeNew()
        }
        for (i in arrayOf(1)) {
            result.items[Pair(i.toString(), ResourceType.Attachment)].shouldBeNew()
        }
        for (i in arrayOf(8)) {
            result.items[Pair(i.toString(), ResourceType.DocumentObject)].shouldBeChangedPath()
        }
    }

    @Test
    fun `progress report status complex scenario`() {
        val scenarioStart = Clock.System.now() - 2.hours

        // Step 1: pre-deploy report
        val aBlockEvents = mutableListOf(aActiveStatusEvent(scenarioStart))
        val bBlockEvents = mutableListOf(aActiveStatusEvent(scenarioStart))
        updateMocks(aBlockEvents, bBlockEvents)

        val preDeployReport = subject.progressReport()

        preDeployReport.items.forEach {
            it.value.lastStatus::class.shouldBeEqualTo(LastStatus.None::class)
            it.value.deployKind.shouldBeEqualTo(DeployKind.Create)
        }

        // Step 2: report with A deployed and B error
        val firstDeploymentId = Uuid.random()
        val firstDeploymentTimestamp = scenarioStart + 1.minutes
        aBlockEvents.add(aDeployedStatusEvent(firstDeploymentId, "icm://block_A.wfd", firstDeploymentTimestamp))
        bBlockEvents.add(
            aErrorStatusEvent(
                firstDeploymentId, "icm://block_B.wfd", firstDeploymentTimestamp, error = "Paragraph not found!"
            )
        )
        updateMocks(aBlockEvents, bBlockEvents)

        val firstDeploymentReport = subject.progressReport()
        firstDeploymentReport.items[Pair("block_A", ResourceType.DocumentObject)].apply {
            this.shouldNotBeNull()
            this!!.lastStatus::class.shouldBeEqualTo(LastStatus.Created::class)
            this.deployKind.shouldBeEqualTo(DeployKind.Keep)
        }
        firstDeploymentReport.items[Pair("block_B", ResourceType.DocumentObject)].apply {
            this.shouldNotBeNull()
            this!!.lastStatus::class.shouldBeEqualTo(LastStatus.Error::class)
            this.errorMessage.shouldBeEqualTo("Paragraph not found!")
            this.deployKind.shouldBeEqualTo(DeployKind.Create)
        }

        // Step 3: report with B successfully redeployed
        val secondDeploymentId = Uuid.random()
        val secondDeploymentTimestamp = scenarioStart + 5.minutes
        bBlockEvents.add(aDeployedStatusEvent(secondDeploymentId, "icm://block_B.wfd", secondDeploymentTimestamp))
        updateMocks(aBlockEvents, bBlockEvents)

        val secondDeploymentReport = subject.progressReport()
        secondDeploymentReport.items[Pair("block_A", ResourceType.DocumentObject)].apply {
            this.shouldNotBeNull()
            this!!.lastStatus::class.shouldBeEqualTo(LastStatus.Unchanged::class)
            this.deployKind.shouldBeEqualTo(DeployKind.Keep)
        }
        secondDeploymentReport.items[Pair("block_B", ResourceType.DocumentObject)].apply {
            this.shouldNotBeNull()
            this!!.lastStatus::class.shouldBeEqualTo(LastStatus.Created::class)
            this.deployKind.shouldBeEqualTo(DeployKind.Keep)
        }

        // Step 4: activate all
        aBlockEvents.add(aActiveStatusEvent(scenarioStart + 10.minutes))
        bBlockEvents.add(aActiveStatusEvent(scenarioStart + 10.minutes))
        updateMocks(aBlockEvents, bBlockEvents)

        val activateAllReport = subject.progressReport()
        activateAllReport.items[Pair("block_A", ResourceType.DocumentObject)].apply {
            this.shouldNotBeNull()
            this!!.lastStatus::class.shouldBeEqualTo(LastStatus.Unchanged::class)
            this.deployKind.shouldBeEqualTo(DeployKind.Overwrite)
        }
        activateAllReport.items[Pair("block_B", ResourceType.DocumentObject)].apply {
            this.shouldNotBeNull()
            this!!.lastStatus::class.shouldBeEqualTo(LastStatus.Created::class)
            this.deployKind.shouldBeEqualTo(DeployKind.Overwrite)
        }

        // Step 5: report with A error and B deployed for second time
        val thirdDeploymentId = Uuid.random()
        val thirdDeploymentTimestamp = scenarioStart + 30.minutes
        aBlockEvents.add(
            aErrorStatusEvent(
                thirdDeploymentId, "icm://block_A.wfd", thirdDeploymentTimestamp, error = "Connection lost"
            )
        )
        bBlockEvents.add(aDeployedStatusEvent(thirdDeploymentId, "icm://block_B.wfd", thirdDeploymentTimestamp))
        updateMocks(aBlockEvents, bBlockEvents)

        val thirdDeploymentReport = subject.progressReport()
        thirdDeploymentReport.items[Pair("block_A", ResourceType.DocumentObject)].apply {
            this.shouldNotBeNull()
            this!!.lastStatus::class.shouldBeEqualTo(LastStatus.Error::class)
            this.errorMessage.shouldBeEqualTo("Connection lost")
            this.deployKind.shouldBeEqualTo(DeployKind.Overwrite)
        }
        thirdDeploymentReport.items[Pair("block_B", ResourceType.DocumentObject)].apply {
            this.shouldNotBeNull()
            this!!.lastStatus::class.shouldBeEqualTo(LastStatus.Overwritten::class)
            this.deployKind.shouldBeEqualTo(DeployKind.Keep)
        }
    }

    @Test
    fun `progress report with object first parsed after last deployment`() {
        val scenarioStart = Clock.System.now() - 2.hours
        val deploymentId = Uuid.random()
        val aBlockEvents = listOf(
            aActiveStatusEvent(scenarioStart),
            aDeployedStatusEvent(deploymentId, "icm://block_A.wfd", scenarioStart + 1.minutes),
        )
        val bBlockEvents = listOf(aActiveStatusEvent(scenarioStart + 10.minutes))
        updateMocks(aBlockEvents, bBlockEvents)

        val report = subject.progressReport()

        report.items[Pair("block_B", ResourceType.DocumentObject)].shouldBeNew()
    }

    private fun updateMocks(aBlockEvents: List<StatusEvent>, bBlockEvents: List<StatusEvent>) {
        givenExternalDocumentObject("block_A", events = aBlockEvents)
        givenExternalDocumentObject("block_B", events = bBlockEvents)

        every { statusTrackingRepository.listAll() } returns listOf(
            StatusTracking("block_A", "project", ResourceType.DocumentObject, aBlockEvents),
            StatusTracking("block_B", "project", ResourceType.DocumentObject, bBlockEvents),
        )
    }

    private fun ProgressReportItem?.shouldBeNew() {
        this.shouldNotBeNull()
        this?.nextIcmPath.toString().shouldStartWith("icm://")
        this?.deployKind.shouldBeEqualTo(DeployKind.Create)
        this?.lastStatus.shouldBeEqualTo(LastStatus.None)
        this?.deploymentId.shouldBeNull()
        this?.deployTimestamp.shouldBeNull()
        this?.errorMessage.shouldBeNull()
    }

    private fun ProgressReportItem?.shouldBeInline() {
        this.shouldNotBeNull()
        this?.nextIcmPath.shouldBeNull()
        this?.deployKind.shouldBeEqualTo(DeployKind.Inline)
        this?.lastStatus.shouldBeEqualTo(LastStatus.Inlined)
        this?.deploymentId.shouldBeNull()
        this?.deployTimestamp.shouldBeNull()
        this?.errorMessage.shouldBeNull()
    }

    private fun ProgressReportItem?.shouldBeOverwrite() {
        this.shouldNotBeNull()
        this?.nextIcmPath.toString().shouldStartWith("icm://")
        this?.deployKind.shouldBeEqualTo(DeployKind.Overwrite)
        this!!.lastStatus::class.shouldBeEqualTo(LastStatus.Created::class)
        this.deploymentId.shouldNotBeNull()
        this.deployTimestamp.shouldNotBeNull()
        this.errorMessage.shouldBeNull()
    }

    private fun ProgressReportItem?.shouldBeKept() {
        this.shouldNotBeNull()
        this?.nextIcmPath.toString().shouldStartWith("icm://")
        this?.deployKind.shouldBeEqualTo(DeployKind.Keep)
        this!!.lastStatus::class.shouldBeEqualTo(LastStatus.Created::class)
        this.deploymentId.shouldNotBeNull()
        this.deployTimestamp.shouldNotBeNull()
        this.errorMessage.shouldBeNull()
    }

    private fun ProgressReportItem?.shouldBeChangedPath() {
        this.shouldNotBeNull()
        this?.nextIcmPath.toString().shouldStartWith("icm://")
        this?.deployKind.shouldBeEqualTo(DeployKind.Create)
        this!!.lastStatus::class.shouldBeEqualTo(LastStatus.Created::class)
        this.deploymentId.shouldNotBeNull()
        this.deployTimestamp.shouldNotBeNull()
        this.errorMessage.shouldBeNull()
    }

    private fun givenNewImage(id: String) {
        givenImage(id = id, events = listOf(aActiveStatusEvent(Clock.System.now() - 1.hours)))
    }

    private fun givenChangedImage(id: String, deployTimestamp: Instant, deploymentId: Uuid) {
        givenImage(
            id = id, events = listOf(
                aActiveStatusEvent(timestamp = deployTimestamp - 1.seconds),
                aDeployedStatusEvent(deploymentId, timestamp = deployTimestamp),
                aActiveStatusEvent(timestamp = deployTimestamp + 1.seconds)
            )
        )
    }

    private fun givenImage(id: String, events: List<StatusEvent> = listOf()) {
        every { imageRepository.find(id) } returns aImage(id = id)
        every {
            statusTrackingRepository.findEventsRelevantToOutput(
                id, ResourceType.Image, any()
            )
        } returns events
    }

    private fun givenNewAttachment(id: String) {
        givenAttachment(id = id, events = listOf(aActiveStatusEvent(Clock.System.now() - 1.hours)))
    }

    private fun givenChangedAttachment(id: String, deployTimestamp: Instant, deploymentId: Uuid) {
        givenAttachment(
            id = id, events = listOf(
                aActiveStatusEvent(timestamp = deployTimestamp - 1.seconds),
                aDeployedStatusEvent(deploymentId, timestamp = deployTimestamp),
                aActiveStatusEvent(timestamp = deployTimestamp + 1.seconds)
            )
        )
    }

    private fun givenAttachment(id: String, events: List<StatusEvent> = listOf()) {
        every { attachmentRepository.find(id) } returns aAttachment(id = id)
        every {
            statusTrackingRepository.findEventsRelevantToOutput(
                id, ResourceType.Attachment, any()
            )
        } returns events
    }

    private fun givenNewExternalDocumentObject(
        id: String,
        deps: List<String> = listOf(),
        imageDeps: List<String> = listOf(),
        attachmentDeps: List<String> = listOf(),
        textStyles: List<String> = listOf(),
        paragraphStyles: List<String> = listOf(),
    ) {
        givenExternalDocumentObject(
            id = id,
            deps = deps,
            imageDeps = imageDeps,
            attachmentDeps = attachmentDeps,
            textStyles = textStyles,
            paragraphStyles = paragraphStyles,
            events = listOf(aActiveStatusEvent(Clock.System.now() - 1.hours))
        )
    }

    private fun givenChangedExternalDocumentObject(
        id: String,
        deps: List<String> = listOf(),
        imageDeps: List<String> = listOf(),
        attachmentDeps: List<String> = listOf(),
        textStyles: List<String> = listOf(),
        paragraphStyles: List<String> = listOf(),
        deployTimestamp: Instant,
        deploymentId: Uuid,
        icmPath: String = "icm://$id.wfd"
    ) {
        givenExternalDocumentObject(
            id = id,
            deps = deps,
            imageDeps = imageDeps,
            attachmentDeps = attachmentDeps,
            textStyles = textStyles,
            paragraphStyles = paragraphStyles,
            events = listOf(aActiveStatusEvent(timestamp = deployTimestamp - 1.hours), aDeployedStatusEvent(deploymentId, icmPath, deployTimestamp), aActiveStatusEvent(timestamp = deployTimestamp + 1.seconds))
        )
    }

    private fun givenExistingExternalDocumentObject(
        id: String,
        deps: List<String> = listOf(),
        imageDeps: List<String> = listOf(),
        attachmentDeps: List<String> = listOf(),
        textStyles: List<String> = listOf(),
        paragraphStyles: List<String> = listOf(),
        deployTimestamp: Instant,
        deploymentId: Uuid,
    ) {
        givenExternalDocumentObject(
            id,
            deps,
            imageDeps = imageDeps,
            attachmentDeps = attachmentDeps,
            textStyles = textStyles,
            paragraphStyles = paragraphStyles, events = listOf(
                aActiveStatusEvent(timestamp = deployTimestamp - 1.seconds),
                aDeployedStatusEvent(deploymentId, "icm://$id.wfd", deployTimestamp)
            )
        )
    }

    val externalObjects = mutableListOf<DocumentObject>()
    private fun givenExternalDocumentObject(
        id: String,
        deps: List<String> = listOf(),
        imageDeps: List<String> = listOf(),
        attachmentDeps: List<String> = listOf(),
        textStyles: List<String> = listOf(),
        paragraphStyles: List<String> = listOf(),
        events: List<StatusEvent> = listOf(),
    ) {
        externalObjects.add(
            DocumentObjectBuilder(id, Block).apply {
                deps.forEach { documentObjectRef(it) }
                imageDeps.forEach { imageRef(it) }
                attachmentDeps.forEach { attachmentRef(it) }
                textStyles.forEach { styleId -> paragraph { text { styleRef(styleId) } } }
                paragraphStyles.forEach { styleId -> paragraph { styleRef(styleId) } }
            }.build()
        )
        every { documentObjectRepository.list(any<Op<Boolean>>()) } returns externalObjects
        every {
            statusTrackingRepository.findEventsRelevantToOutput(
                id, ResourceType.DocumentObject, any()
            )
        } returns events
        for (id in textStyles) {
            every { textStyleRepository.find(id) } returns TextStyleBuilder(id).build()
        }
        for (id in paragraphStyles) {
            every { paragraphStyleRepository.find(id) } returns ParagraphStyleBuilder(id).build()
        }
    }

    private fun givenDocumentObject(id: String, deps: List<String> = listOf()) {
        every { documentObjectRepository.find(id) } returns DocumentObjectBuilder(id, Block)
            .internal(true)
            .apply { deps.forEach { documentObjectRef(it) } }
            .build()
    }
}


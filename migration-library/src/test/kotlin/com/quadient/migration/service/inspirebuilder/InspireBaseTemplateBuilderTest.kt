package com.quadient.migration.service.inspirebuilder

import com.quadient.migration.api.dto.migrationmodel.DocumentContent
import com.quadient.migration.api.dto.migrationmodel.EmailOptions
import com.quadient.migration.api.dto.migrationmodel.ImageRef
import com.quadient.migration.api.dto.migrationmodel.SmsOptions
import com.quadient.migration.api.dto.migrationmodel.StringValue
import com.quadient.migration.api.dto.migrationmodel.VariableStructure
import com.quadient.migration.api.dto.migrationmodel.VariableStructureRef
import com.quadient.migration.api.dto.migrationmodel.builder.BaseTemplateBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.DocumentObjectBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.EmailObjectBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.ParagraphBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.ParagraphStyleBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.SmsObjectBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.TextStyleBuilder
import com.quadient.migration.api.repository.BaseTemplateRepository
import com.quadient.migration.api.repository.DocumentObjectRepository
import com.quadient.migration.api.repository.ParagraphStyleRepository
import com.quadient.migration.api.repository.TextStyleRepository
import com.quadient.migration.api.repository.VariableRepository
import com.quadient.migration.api.repository.VariableStructureRepository
import com.quadient.migration.service.InteractiveIcmDataCache
import com.quadient.migration.service.InteractiveResourcePathProvider
import com.quadient.migration.service.deploy.utility.RefInheritanceServiceImpl
import com.quadient.migration.service.ipsclient.IpsService
import com.quadient.migration.shared.DocumentObjectType
import com.quadient.migration.shared.Color
import com.quadient.migration.shared.ContentPlacement
import com.quadient.migration.shared.IcmPath
import com.quadient.migration.shared.Position
import com.quadient.migration.shared.millimeters
import com.quadient.migration.tools.aProjectConfig
import com.quadient.migration.tools.model.aDocObj
import com.quadient.migration.tools.model.aDocumentObjectRef
import com.quadient.migration.tools.model.aVariableStructure
import com.quadient.migration.tools.shouldBeEqualTo
import com.quadient.migration.tools.shouldBeNull
import com.quadient.migration.tools.shouldNotBeNull
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import com.quadient.wfdxml.api.module.Layout
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.JsonNode
import tools.jackson.dataformat.xml.XmlMapper
import tools.jackson.module.kotlin.KotlinModule

class InspireBaseTemplateBuilderTest {
    private val ipsService = mockk<IpsService>()
    private val config = aProjectConfig()
    private val resourcePathProvider = InteractiveResourcePathProvider(config)
    private val icmDataCache = InteractiveIcmDataCache(ipsService, resourcePathProvider)
    private val baseTemplateRepository = mockk<BaseTemplateRepository>()
    private val documentObjectRepository = mockk<DocumentObjectRepository>()
    private val textStyleRepository = mockk<TextStyleRepository>()
    private val paragraphStyleRepository = mockk<ParagraphStyleRepository>()
    private val variableRepository = mockk<VariableRepository>()
    private val variableStructureRepository = mockk<VariableStructureRepository>()
    private val refInheritanceService = RefInheritanceServiceImpl(documentObjectRepository)
    private val documentObjectBuilder = mockk<InspireDocumentObjectBuilder>()
    private val subject = InspireBaseTemplateBuilder(
        icmDataCache,
        resourcePathProvider,
        baseTemplateRepository,
        documentObjectRepository,
        InspireVariableStructureBuilder(variableRepository, variableStructureRepository, config),
        refInheritanceService,
        documentObjectBuilder,
        textStyleRepository,
        paragraphStyleRepository,
    )
    private val xmlMapper = XmlMapper.builder().addModule(KotlinModule.Builder().build()).build()

    @BeforeEach
    fun setUp() {
        every { ipsService.wfd2xml(any<IcmPath>()) } returns """
        <Workflow>
          <Layout>
            <Id>Layout1</Id>
            <Name>Layout1</Name>
            <Layout>
            </Layout>
          </Layout>
        </Workflow>
        """.trimIndent()
        every { ipsService.fileExists(any<IcmPath>()) } returns false
        every { ipsService.gatherFontData(any()) } returns "Arial,Regular,icm://Fonts/arial.ttf;"
        every { baseTemplateRepository.findUsages(any()) } returns emptyList()
        every { documentObjectRepository.listAll() } returns emptyList()
        every { documentObjectRepository.find(any()) } returns null
        every { variableStructureRepository.find(any()) } returns null
        every { documentObjectBuilder.collectLanguages(any<List<DocumentContent>>(), any()) } returns emptyList()
        every { documentObjectBuilder.findSingleImage(any()) } returns null
        every { textStyleRepository.listAll() } returns emptyList()
        every { paragraphStyleRepository.listAll() } returns emptyList()
        every { documentObjectBuilder.buildTextStyles(any(), any(), any()) } just runs
        every { documentObjectBuilder.buildParagraphStyles(any(), any()) } just runs
    }

    @Test
    fun `base templates default to the tenant source template path`() {
        subject.buildBaseTemplate(BaseTemplateBuilder("BT_1").build())
        verify {
            ipsService.wfd2xml(IcmPath.from("icm://Interactive/${config.interactiveTenant}/Sources/SourceTemplate.wfd"))
        }
    }

    @Test
    fun `base templates use the configured source template override`() {
        val customPath = IcmPath.from("icm://Custom/Source.wfd")
        val customConfig = config.copy(sourceBaseTemplatePath = customPath.toString())
        val customPaths = InteractiveResourcePathProvider(customConfig)
        val subject = InspireBaseTemplateBuilder(
            InteractiveIcmDataCache(ipsService, customPaths),
            customPaths,
            baseTemplateRepository,
            documentObjectRepository,
            InspireVariableStructureBuilder(variableRepository, variableStructureRepository, customConfig),
            refInheritanceService,
            documentObjectBuilder,
            textStyleRepository,
            paragraphStyleRepository,
        )

        subject.buildBaseTemplate(BaseTemplateBuilder("BT_1").build())

        verify { ipsService.wfd2xml(customPath) }
    }

    @Test
    fun `buildBaseTemplate sets external styles layout when style definition exists`() {
        // given
        every { ipsService.fileExists(any<IcmPath>()) } returns true
        val baseTemplate = BaseTemplateBuilder("BT_1").build()

        // when
        val result = subject.buildBaseTemplate(baseTemplate).let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        val styleDefinitionPath = resourcePathProvider.getStyleDefinitionPath()
        result["Root"]["ExternalStylesLayout"].stringValue().shouldBeEqualTo("VCSLocation,$styleDefinitionPath")
    }

    @Test
    fun `buildBaseTemplate does not set external styles layout when style definition does not exist`() {
        // given
        every { ipsService.fileExists(any<IcmPath>()) } returns false
        val baseTemplate = BaseTemplateBuilder("BT_1").build()

        // when
        val result = subject.buildBaseTemplate(baseTemplate).let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        result["Root"]["ExternalStylesLayout"].shouldBeNull()
    }

    @Test
    fun `buildBaseTemplate links data definition of explicitly referenced variable structure`() {
        // given
        val variableStructure = aVariableStructure("VS_1", name = "Structure")
        val dataDefinitionPath = givenDeployedDataDefinition(variableStructure)
        val baseTemplate = BaseTemplateBuilder("BT_1").variableStructureRef("VS_1").build()

        // when
        val result = subject.buildBaseTemplate(baseTemplate).let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        result["Root"]["DataDefinition"].stringValue().shouldBeEqualTo("VCSLocation,$dataDefinitionPath")
    }

    @Test
    fun `buildBaseTemplate links data definition of variable structure inherited from template usage`() {
        // given
        val variableStructure = aVariableStructure("VS_1", name = "Structure")
        val dataDefinitionPath = givenDeployedDataDefinition(variableStructure)
        val baseTemplate = BaseTemplateBuilder("BT_1").build()
        val template = aDocObj("T_1", DocumentObjectType.Template).copy(variableStructureRef = VariableStructureRef("VS_1"))
        every { baseTemplateRepository.findUsages(baseTemplate.id) } returns listOf(template)
        every { documentObjectRepository.find(template.id) } returns template

        // when
        val result = subject.buildBaseTemplate(baseTemplate).let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        result["Root"]["DataDefinition"].stringValue().shouldBeEqualTo("VCSLocation,$dataDefinitionPath")
    }

    @Test
    fun `buildBaseTemplate prefers explicitly referenced variable structure over usages`() {
        // given
        val variableStructure = aVariableStructure("VS_1", name = "Structure")
        val dataDefinitionPath = givenDeployedDataDefinition(variableStructure)
        givenDeployedDataDefinition(aVariableStructure("VS_2", name = "Other"))
        val baseTemplate = BaseTemplateBuilder("BT_1").variableStructureRef("VS_1").build()
        val template = aDocObj("T_1", DocumentObjectType.Template).copy(variableStructureRef = VariableStructureRef("VS_2"))
        every { baseTemplateRepository.findUsages(baseTemplate.id) } returns listOf(template)

        // when
        val result = subject.buildBaseTemplate(baseTemplate).let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        result["Root"]["DataDefinition"].stringValue().shouldBeEqualTo("VCSLocation,$dataDefinitionPath")
    }

    @Test
    fun `buildBaseTemplate links data definition of default variable structure`() {
        // given
        val customConfig = config.copy(defaultVariableStructure = "VS_1")
        val subject = InspireBaseTemplateBuilder(
            icmDataCache,
            resourcePathProvider,
            baseTemplateRepository,
            documentObjectRepository,
            InspireVariableStructureBuilder(variableRepository, variableStructureRepository, customConfig),
            refInheritanceService,
            documentObjectBuilder,
            textStyleRepository,
            paragraphStyleRepository,
        )
        val dataDefinitionPath = givenDeployedDataDefinition(aVariableStructure("VS_1", name = "Structure"))

        // when
        val result = subject.buildBaseTemplate(BaseTemplateBuilder("BT_1").build())
            .let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        result["Root"]["DataDefinition"].stringValue().shouldBeEqualTo("VCSLocation,$dataDefinitionPath")
    }

    @Test
    fun `buildBaseTemplate does not link data definition when it is not deployed`() {
        // given
        every { variableStructureRepository.find("VS_1") } returns aVariableStructure("VS_1", name = "Structure")
        val baseTemplate = BaseTemplateBuilder("BT_1").variableStructureRef("VS_1").build()

        // when
        val result = subject.buildBaseTemplate(baseTemplate).let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        result["Root"]["DataDefinition"].shouldBeNull()
    }

    @Test
    fun `buildBaseTemplate does not link data definition when variable structure does not exist`() {
        // given
        val baseTemplate = BaseTemplateBuilder("BT_1").variableStructureRef("VS_missing").build()

        // when
        val result = subject.buildBaseTemplate(baseTemplate).let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        result["Root"]["DataDefinition"].shouldBeNull()
    }

    @Test
    fun `buildBaseTemplate redirects Arial font to ICM location`() {
        // given
        val baseTemplate = BaseTemplateBuilder("BT_1").build()

        // when
        val result = subject.buildBaseTemplate(baseTemplate).let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        result["Font"]["SubFont"]["FontLocation"].stringValue().shouldBeEqualTo("VCSLocation,icm://Fonts/arial.ttf")
    }

    @Test
    fun `buildBaseTemplate creates page with name and size`() {
        // given
        val baseTemplate = BaseTemplateBuilder("BT_1").addPage {
            name("Page 1")
            pageSize(210.millimeters(), 297.millimeters())
        }.build()

        // when
        val result = subject.buildBaseTemplate(baseTemplate).let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        val pageId = result["Page"].first { it["Name"].stringValue() == "Page 1" }["Id"].stringValue()
        val pageData = result["Page"].last { it["Id"].stringValue() == pageId }
        pageData["Width"].stringValue().shouldBeEqualTo(210.millimeters().toMeters().toString())
        pageData["Height"].stringValue().shouldBeEqualTo(297.millimeters().toMeters().toString())
    }

    @Test
    fun `buildBaseTemplate creates interactive flow and flow area per area`() {
        // given
        val baseTemplate = BaseTemplateBuilder("BT_1").addPage {
            name("Page 1")
            addArea("Body") {
                flowToNextPage(true)
                dynamicHeight(true)
                position {
                    left(10.millimeters())
                    top(20.millimeters())
                    width(180.millimeters())
                    height(250.millimeters())
                }
            }
        }.build()

        // when
        val result = subject.buildBaseTemplate(baseTemplate).let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        val flowId = result["Flow"].first { it["Name"]?.stringValue() == "Body" }["Id"].stringValue()

        val flowAreaId = result["FlowArea"].first { it["FlowId"]?.stringValue() == flowId }["Id"].stringValue()
        val flowAreaStub = result["FlowArea"].first { it["Id"].stringValue() == flowAreaId && it["Name"] != null }
        flowAreaStub["Name"].stringValue().shouldBeEqualTo("BodyArea")
        val flowArea = result["FlowArea"].last { it["Id"].stringValue() == flowAreaId }
        flowArea["FlowingToNextPage"].stringValue().shouldBeEqualTo("True")
        flowArea["DynamicHeight"].stringValue().shouldBeEqualTo("True")
        flowArea["Pos"]["X"].stringValue().shouldBeEqualTo(10.millimeters().toMeters().toString())
        flowArea["Pos"]["Y"].stringValue().shouldBeEqualTo(20.millimeters().toMeters().toString())
        flowArea["Size"]["X"].stringValue().shouldBeEqualTo(180.millimeters().toMeters().toString())
        flowArea["Size"]["Y"].stringValue().shouldBeEqualTo(250.millimeters().toMeters().toString())

        result["Pages"]["MainFlow"].stringValue().shouldBeEqualTo(flowId)
        result["Pages"]["InteractiveFlow"]["FlowId"].stringValue().shouldBeEqualTo(flowId)
    }

    @Test
    fun `buildBaseTemplate uses area name for flow area and keeps interactive flow name for the flow`() {
        // given
        val baseTemplate = BaseTemplateBuilder("BT_1").addPage {
            name("Page 1")
            addArea("Body") { name("Main body") }
            addArea("Footer") { name("  ") }
        }.build()

        // when
        val result = subject.buildBaseTemplate(baseTemplate).let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        fun flowAreaNameOf(flowName: String): String {
            val flowId = result["Flow"].first { it["Name"]?.stringValue() == flowName }["Id"].stringValue()
            val flowAreaId = result["FlowArea"].first { it["FlowId"]?.stringValue() == flowId }["Id"].stringValue()
            return result["FlowArea"].first { it["Id"].stringValue() == flowAreaId && it["Name"] != null }["Name"].stringValue()
        }
        flowAreaNameOf("Body").shouldBeEqualTo("Main body")
        flowAreaNameOf("Footer").shouldBeEqualTo("FooterArea")
    }

    @Test
    fun `buildBaseTemplate with multiple pages and areas creates one interactive flow per area`() {
        // given
        val baseTemplate = BaseTemplateBuilder("BT_1")
            .addPage { name("Page 1"); addArea("Header"); addArea("Body") }
            .addPage { name("Page 2"); addArea("Footer") }
            .build()

        // when
        val result = subject.buildBaseTemplate(baseTemplate).let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        result["Page"].filter { it["Name"] != null }.size.shouldBeEqualTo(2)
        result["Flow"].filter { it["Name"] != null }.size.shouldBeEqualTo(3)
        result["FlowArea"].filter { it["FlowId"] != null }.size.shouldBeEqualTo(3)
        result["Pages"]["InteractiveFlow"].size().shouldBeEqualTo(3)
    }

    @Test
    fun `buildBaseTemplate picks the largest area as the main flow`() {
        // given
        val baseTemplate = BaseTemplateBuilder("BT_1")
            .addPage {
                name("Page 1")
                addArea("Header") {
                    position { left(0.millimeters()); top(0.millimeters()); width(210.millimeters()); height(20.millimeters()) }
                }
                addArea("Body") {
                    position { left(0.millimeters()); top(20.millimeters()); width(210.millimeters()); height(250.millimeters()) }
                }
            }
            .build()

        // when
        val result = subject.buildBaseTemplate(baseTemplate).let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        val bodyFlowId = result["Flow"].first { it["Name"]?.stringValue() == "Body" }["Id"].stringValue()
        result["Pages"]["MainFlow"].stringValue().shouldBeEqualTo(bodyFlowId)
    }

    @Test
    fun `buildBaseTemplate does not pick an area with base template content placement as the main flow`() {
        // given
        val baseTemplate = BaseTemplateBuilder("BT_1")
            .addPage {
                name("Page 1")
                addArea("Header") {
                    position { left(0.millimeters()); top(0.millimeters()); width(210.millimeters()); height(20.millimeters()) }
                }
                addArea("Body") {
                    position { left(0.millimeters()); top(20.millimeters()); width(210.millimeters()); height(250.millimeters()) }
                    contentPlacement(ContentPlacement.BaseTemplateEditable)
                }
            }
            .build()

        // when
        val result = subject.buildBaseTemplate(baseTemplate).let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        val headerFlowId = result["Flow"].first { it["Name"]?.stringValue() == "Header" }["Id"].stringValue()
        result["Pages"]["MainFlow"].stringValue().shouldBeEqualTo(headerFlowId)
    }

    @Test
    fun `buildBaseTemplate builds base content into its flows and does not register locked flows as interactive`() {
        // given
        val baseTemplate = BaseTemplateBuilder("BT_1").addPage {
            addArea("Body")
            addArea("Header") { contentPlacement(ContentPlacement.BaseTemplateEditable) }
            addArea("Footer") { contentPlacement(ContentPlacement.BaseTemplateLocked) }
        }.build()
        val headerContent = listOf(ParagraphBuilder().string("header").build())
        val footerContent = listOf(ParagraphBuilder().string("footer").build())
        every { documentObjectBuilder.buildDocumentContentAsFlows(any(), any(), any(), any(), any(), any()) } answers {
            listOf(firstArg<Layout>().addFlow().setName(arg<String>(3)))
        }

        // when
        val result = subject.buildBaseTemplate(
            baseTemplate,
            listOf(
                BaseAreaContent("Header", headerContent, listOf("T_1"), emptyList()),
                BaseAreaContent("Footer", footerContent, listOf("T_1"), emptyList()),
            ),
        ).let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        fun flowIdOf(name: String) = result["Flow"].first { it["Name"]?.stringValue() == name }["Id"].stringValue()
        result["Pages"]["InteractiveFlow"].toList().map { it["FlowId"].stringValue() }
            .shouldBeEqualTo(listOf(flowIdOf("Body"), flowIdOf("Header")))
        flowIdOf("BT_1_Header")
        flowIdOf("BT_1_Footer")
        verify(exactly = 1) {
            documentObjectBuilder.buildDocumentContentAsFlows(any(), any(), headerContent, "BT_1_Header", any(), any())
        }
        verify(exactly = 1) {
            documentObjectBuilder.buildDocumentContentAsFlows(any(), any(), footerContent, "BT_1_Footer", any(), any())
        }
    }

    @Test
    fun `buildBaseTemplate builds all non-mapped styles when it has base content`() {
        // given
        val baseTemplate = BaseTemplateBuilder("BT_1").addPage {
            addArea("Footer") { contentPlacement(ContentPlacement.BaseTemplateLocked) }
        }.build()
        val textStyle = TextStyleBuilder("TS_1").definition { }.build()
        val mappedTextStyle = TextStyleBuilder("TS_2").styleRef("TS_1").build()
        val paragraphStyle = ParagraphStyleBuilder("PS_1").definition { }.build()
        val mappedParagraphStyle = ParagraphStyleBuilder("PS_2").styleRef("PS_1").build()
        every { textStyleRepository.listAll() } returns listOf(textStyle, mappedTextStyle)
        every { paragraphStyleRepository.listAll() } returns listOf(paragraphStyle, mappedParagraphStyle)
        every { documentObjectBuilder.buildDocumentContentAsFlows(any(), any(), any(), any(), any(), any()) } returns emptyList()

        // when
        subject.buildBaseTemplate(
            baseTemplate,
            listOf(BaseAreaContent("Footer", listOf(ParagraphBuilder().string("footer").build()), listOf("T_1"), emptyList())),
        )

        // then
        verify(exactly = 1) { documentObjectBuilder.buildTextStyles(any(), listOf(textStyle), true) }
        verify(exactly = 1) { documentObjectBuilder.buildParagraphStyles(any(), listOf(paragraphStyle)) }
    }

    @Test
    fun `buildBaseTemplate builds no styles without base content`() {
        // when
        subject.buildBaseTemplate(BaseTemplateBuilder("BT_1").addPage { addArea("Body") }.build())

        // then
        verify(exactly = 0) { documentObjectBuilder.buildTextStyles(any(), any(), any()) }
        verify(exactly = 0) { documentObjectBuilder.buildParagraphStyles(any(), any()) }
    }

    @Test
    fun `buildBaseTemplate builds a locked area with a single image as an image area instead of a flow`() {
        // given
        val position = Position(10.millimeters(), 20.millimeters(), 30.millimeters(), 40.millimeters())
        val baseTemplate = BaseTemplateBuilder("BT_1").addPage {
            addArea("Body")
            addArea("Logo") { contentPlacement(ContentPlacement.BaseTemplateLocked).position(position) }
            addArea("Signature") { contentPlacement(ContentPlacement.BaseTemplateEditable) }
        }.build()
        val logo = ImageRef("I_1")
        val logoContent = listOf(logo)
        val signatureContent = listOf(ImageRef("I_2"))
        every { documentObjectBuilder.findSingleImage(logoContent) } returns logo
        every { documentObjectBuilder.buildImageArea(any(), any(), logo, position, "LogoArea") } returns Unit
        every { documentObjectBuilder.buildDocumentContentAsFlows(any(), any(), any(), any(), any(), any()) } answers {
            listOf(firstArg<Layout>().addFlow().setName(arg<String>(3)))
        }

        // when
        val result = subject.buildBaseTemplate(
            baseTemplate,
            listOf(
                BaseAreaContent("Logo", logoContent, listOf("T_1"), emptyList()),
                BaseAreaContent("Signature", signatureContent, listOf("T_1"), emptyList()),
            ),
        ).let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        val flowNames = result["Flow"].toList().mapNotNull { it["Name"]?.stringValue() }
        flowNames.contains("Logo").shouldBeEqualTo(false)
        flowNames.contains("Signature").shouldBeEqualTo(true)
        verify(exactly = 0) { documentObjectBuilder.buildDocumentContentAsFlows(any(), any(), logoContent, any(), any(), any()) }
        verify(exactly = 1) { documentObjectBuilder.buildImageArea(any(), any(), logo, position, "LogoArea") }
        verify(exactly = 0) { documentObjectBuilder.findSingleImage(signatureContent) }
    }

    @Test
    fun `base template builder rejects duplicate interactive flow names across pages`() {
        val error = assertThrows<IllegalArgumentException> {
            BaseTemplateBuilder("BT_1")
                .addPage { addArea("Body"); addArea("Footer") }
                .addPage { addArea("Footer") }
                .build()
        }

        error.message.orEmpty().contains("'Footer'").shouldBeEqualTo(true)
    }

    @Test
    fun `buildBaseTemplate fails on duplicate interactive flow names`() {
        val page = BaseTemplateBuilder("BT_1").addPage { addArea("Body") }.build().pages.single()
        val baseTemplate = BaseTemplateBuilder("BT_1").build().copy(pages = listOf(page, page))

        val error = assertThrows<IllegalArgumentException> { subject.buildBaseTemplate(baseTemplate) }

        error.message.orEmpty().contains("'Body'").shouldBeEqualTo(true)
    }

    @Test
    fun `buildBaseTemplate picks the largest area on the first page only as the main flow`() {
        // given
        val baseTemplate = BaseTemplateBuilder("BT_1")
            .addPage {
                name("Title page")
                addArea("Title") {
                    position { left(0.millimeters()); top(0.millimeters()); width(210.millimeters()); height(297.millimeters()) }
                }
            }
            .addPage {
                name("Page 2")
                addArea("Header") {
                    position { left(0.millimeters()); top(0.millimeters()); width(210.millimeters()); height(20.millimeters()) }
                }
                addArea("Body") {
                    position { left(0.millimeters()); top(20.millimeters()); width(210.millimeters()); height(250.millimeters()) }
                }
            }
            .build()

        // when
        val result = subject.buildBaseTemplate(baseTemplate).let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        val titleFlowId = result["Flow"].first { it["Name"]?.stringValue() == "Title" }["Id"].stringValue()
        result["Pages"]["MainFlow"].stringValue().shouldBeEqualTo(titleFlowId)
    }

    @Test
    fun `buildBaseTemplate with page without areas creates no flow`() {
        // given
        val baseTemplate = BaseTemplateBuilder("BT_1").addPage { name("Page 1") }.build()

        // when
        val result = subject.buildBaseTemplate(baseTemplate).let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        result["Flow"].shouldBeNull()
        result["FlowArea"].shouldBeNull()
        result["Page"].first()["Name"].stringValue().shouldBeEqualTo("Page 1")
    }

    @Test
    fun `buildBaseTemplate registers SMS root when a usage references an Sms document object`() {
        // given
        val baseTemplate = BaseTemplateBuilder("BT_1").build()
        val smsModel = aDocObj("Sms_1", DocumentObjectType.Sms)
        val template = aDocObj("T_1", DocumentObjectType.Template, content = listOf(aDocumentObjectRef(smsModel.id)))
        every { baseTemplateRepository.findUsages(baseTemplate.id) } returns listOf(template)
        every { documentObjectRepository.find(smsModel.id) } returns smsModel

        // when
        val result = subject.buildBaseTemplate(baseTemplate).let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        result["SMSRoot"]["FlowId"].shouldNotBeNull()
        result["Pages"]["InteractiveFlow"]["FlowType"].stringValue().shouldBeEqualTo("Normal")
        result["ECPlaceHolder"].shouldBeNull()
        sheetNameScript(result, 0).shouldBeEqualTo("return \"\";")
    }

    @Test
    fun `buildBaseTemplate uses sms options to build NumberTo sheet name script when present`() {
        // given
        val baseTemplate = BaseTemplateBuilder("BT_1").build()
        val smsModel = aDocObj(
            "Sms_1", DocumentObjectType.Sms, options = SmsOptions(numberTo = listOf(StringValue("+1234567890")))
        )
        val template = aDocObj("T_1", DocumentObjectType.Template, content = listOf(aDocumentObjectRef(smsModel.id)))
        every { baseTemplateRepository.findUsages(baseTemplate.id) } returns listOf(template)
        every { documentObjectRepository.find(smsModel.id) } returns smsModel

        // when
        val result = subject.buildBaseTemplate(baseTemplate).let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        sheetNameScript(result, 0).shouldBeEqualTo("return '+1234567890';")
    }

    @Test
    fun `buildBaseTemplate registers email component root and HTML interactive flow when a usage references an Email document object`() {
        // given
        val baseTemplate = BaseTemplateBuilder("BT_1").build()
        val emailModel = aDocObj("Email_1", DocumentObjectType.Email)
        val template = aDocObj("T_1", DocumentObjectType.Template, content = listOf(aDocumentObjectRef(emailModel.id)))
        every { baseTemplateRepository.findUsages(baseTemplate.id) } returns listOf(template)
        every { documentObjectRepository.find(emailModel.id) } returns emailModel

        // when
        val result = subject.buildBaseTemplate(baseTemplate).let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        result["ECRoot"].shouldNotBeNull()
        result["ECPlaceHolder"]["Id"].stringValue().shouldBeEqualTo("Def.EmailsBody")
        result["Pages"]["InteractiveFlow"]["FlowType"].stringValue().shouldBeEqualTo("HTML")
        result["SMSRoot"].shouldBeNull()
        sheetNameScript(result, 0).shouldBeEqualTo("return \"\";")
        sheetNameScript(result, 2).shouldBeEqualTo("return \"\";")
    }

    @Test
    fun `buildBaseTemplate uses email options to build sheet name scripts when present`() {
        // given
        val baseTemplate = BaseTemplateBuilder("BT_1").build()
        val emailModel = aDocObj(
            "Email_1",
            DocumentObjectType.Email,
            options = EmailOptions(
                width = null,
                backgroundFill = Color(255, 255, 255),
                from = listOf(StringValue("from@quadient.com")),
                fromName = emptyList(),
                subject = listOf(StringValue("Hello")),
                to = emptyList(),
            ),
        )
        val template = aDocObj("T_1", DocumentObjectType.Template, content = listOf(aDocumentObjectRef(emailModel.id)))
        every { baseTemplateRepository.findUsages(baseTemplate.id) } returns listOf(template)
        every { documentObjectRepository.find(emailModel.id) } returns emailModel

        // when
        val result = subject.buildBaseTemplate(baseTemplate).let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        sheetNameScript(result, 0).shouldBeEqualTo("return 'from@quadient.com';")
        sheetNameScript(result, 1).shouldBeEqualTo("return \"\";")
        sheetNameScript(result, 2).shouldBeEqualTo("return 'Hello';")
    }

    @Test
    fun `buildBaseTemplate registers neither email nor sms modules when no usage references them`() {
        // given
        val baseTemplate = BaseTemplateBuilder("BT_1").build()
        val block = aDocObj("B_1", DocumentObjectType.Block)
        val template = aDocObj("T_1", DocumentObjectType.Template, content = listOf(aDocumentObjectRef(block.id)))
        every { baseTemplateRepository.findUsages(baseTemplate.id) } returns listOf(template)
        every { documentObjectRepository.find(block.id) } returns block

        // when
        val result = subject.buildBaseTemplate(baseTemplate).let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        result["SMSRoot"].shouldBeNull()
        result["ECRoot"].shouldBeNull()
    }

    @Test
    fun `findChannelModels returns email and sms document objects referenced by base template usages`() {
        // given
        val baseTemplate = BaseTemplateBuilder("BT_1").build()
        val email = EmailObjectBuilder("Email_1").build()
        val sms = SmsObjectBuilder("Sms_1").build()
        val block = DocumentObjectBuilder("B_1", DocumentObjectType.Block).build()
        val emailTemplate = DocumentObjectBuilder("T_1", DocumentObjectType.Template)
            .documentObjectRef(block)
            .documentObjectRef(email)
            .build()
        val smsTemplate = DocumentObjectBuilder("T_2", DocumentObjectType.Template).documentObjectRef(sms).build()
        every { baseTemplateRepository.findUsages(baseTemplate.id) } returns listOf(emailTemplate, smsTemplate)
        every { documentObjectRepository.find(block.id) } returns block
        every { documentObjectRepository.find(email.id) } returns email
        every { documentObjectRepository.find(sms.id) } returns sms

        // when
        val result = subject.findChannelModels(baseTemplate)

        // then
        result.shouldBeEqualTo(BaseTemplateChannelModels(email, sms))
    }

    @Test
    fun `findChannelModels returns no models when no usage references email or sms document objects`() {
        // given
        val baseTemplate = BaseTemplateBuilder("BT_1").build()
        val block = DocumentObjectBuilder("B_1", DocumentObjectType.Block).build()
        val template = DocumentObjectBuilder("T_1", DocumentObjectType.Template).documentObjectRef(block).build()
        every { baseTemplateRepository.findUsages(baseTemplate.id) } returns listOf(template)
        every { documentObjectRepository.find(block.id) } returns block

        // when
        val result = subject.findChannelModels(baseTemplate)

        // then
        result.shouldBeEqualTo(BaseTemplateChannelModels(null, null))
    }

    @Test
    fun `buildBaseTemplate without pages creates empty layout`() {
        // given
        val baseTemplate = BaseTemplateBuilder("BT_1").build()

        // when
        val result = subject.buildBaseTemplate(baseTemplate).let { xmlMapper.readTree(it.trimIndent()) }["Layout"]["Layout"]

        // then
        result["Page"].shouldBeNull()
        result["Flow"].shouldBeNull()
    }

    private fun givenDeployedDataDefinition(variableStructure: VariableStructure): IcmPath {
        val path = resourcePathProvider.getDataDefinitionPath(variableStructure)
        every { variableStructureRepository.find(variableStructure.id) } returns variableStructure
        every { ipsService.fileExists(path) } returns true
        return path
    }

    private fun sheetNameScript(result: JsonNode, index: Int): String {
        val calculatedScripts = result["Variable"].filter { it["Script"] != null }.map { it["Script"].stringValue() }
        return calculatedScripts[index]
    }
}

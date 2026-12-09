package com.quadient.migration.service.inspirebuilder

import com.quadient.migration.api.dto.migrationmodel.BaseTemplate
import com.quadient.migration.api.dto.migrationmodel.BaseTemplateRef
import com.quadient.migration.api.dto.migrationmodel.DisplayRuleRef
import com.quadient.migration.api.dto.migrationmodel.DocumentContent
import com.quadient.migration.api.dto.migrationmodel.DocumentObject
import com.quadient.migration.api.dto.migrationmodel.builder.BaseTemplateBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.DocumentObjectBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.ParagraphBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.documentcontent.AreaBuilder
import com.quadient.migration.api.repository.BaseTemplateRepository
import com.quadient.migration.api.repository.DocumentObjectRepository
import com.quadient.migration.shared.ContentPlacement
import com.quadient.migration.shared.DocumentObjectType
import com.quadient.migration.tools.shouldBeEqualTo
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class BaseTemplateContentResolverTest {
    private val documentObjectRepository = mockk<DocumentObjectRepository>()
    private val baseTemplateRepository = mockk<BaseTemplateRepository>()
    private val subject = BaseTemplateContentResolver(documentObjectRepository, baseTemplateRepository)

    private val documentObjects = mutableListOf<DocumentObject>()

    private val baseTemplate: BaseTemplate = BaseTemplateBuilder("BT_1").addPage {
        addArea("Body") {}
        addArea("Footer") { contentPlacement(ContentPlacement.BaseTemplateLocked) }
    }.build()

    @BeforeEach
    fun setUp() {
        every { baseTemplateRepository.findUsages(any()) } answers {
            documentObjects.filter { (it.baseTemplate as? BaseTemplateRef)?.id == firstArg<String>() }
        }
        every { documentObjectRepository.find(any()) } answers { documentObjects.find { it.id == firstArg() } }
    }

    @Test
    fun `resolves only the flows with base template content placement`() {
        givenTemplate("T_1", area("Body", "body"), area("Footer", "footer"))

        val result = subject.resolve(baseTemplate)

        result.map { it.flowName }.shouldBeEqualTo(listOf("Footer"))
        result.single().content.shouldBeEqualTo(paragraphs("footer"))
        result.single().sourceIds.shouldBeEqualTo(listOf("T_1"))
        result.single().warnings.shouldBeEqualTo(emptyList())
    }

    @Test
    fun `without markers takes the most frequent content`() {
        givenTemplate("T_1", area("Footer", "other"))
        givenTemplate("T_2", area("Footer", "common"))
        givenTemplate("T_3", area("Footer", "common"))

        val result = subject.resolve(baseTemplate).single()

        result.content.shouldBeEqualTo(paragraphs("common"))
        result.sourceIds.shouldBeEqualTo(listOf("T_2"))
        result.warnings.shouldBeEqualTo(emptyList())
    }

    @Test
    fun `without markers a tie is decided by the lowest document object id`() {
        givenTemplate("T_2", area("Footer", "second"))
        givenTemplate("T_1", area("Footer", "first"))

        val result = subject.resolve(baseTemplate).single()

        result.content.shouldBeEqualTo(paragraphs("first"))
        result.sourceIds.shouldBeEqualTo(listOf("T_1"))
    }

    @Test
    fun `marked areas are joined in their order across templates`() {
        givenTemplate("T_1", area("Footer", "second", order = 2))
        givenTemplate("T_2", area("Footer", "first", order = 1))
        givenTemplate("T_3", area("Footer", "unmarked"))

        val result = subject.resolve(baseTemplate).single()

        result.content.shouldBeEqualTo(paragraphs("first", "second"))
        result.sourceIds.shouldBeEqualTo(listOf("T_2", "T_1"))
        result.warnings.shouldBeEqualTo(emptyList())
    }

    @Test
    fun `collects areas of internal pages and ignores internal document objects as usages`() {
        val page = DocumentObjectBuilder("P_1", DocumentObjectType.Page).internal(true).baseTemplateRef("BT_1")
            .content(listOf(area("Footer", "from page"))).build()
        documentObjects += page
        documentObjects += DocumentObjectBuilder("T_1", DocumentObjectType.Template).baseTemplateRef("BT_1")
            .documentObjectRef(page).build()
        documentObjects += DocumentObjectBuilder("T_2", DocumentObjectType.Template).baseTemplateRef("BT_2")
            .content(listOf(area("Footer", "other base template"))).build()

        val result = subject.resolve(baseTemplate).single()

        result.content.shouldBeEqualTo(paragraphs("from page"))
        result.sourceIds.shouldBeEqualTo(listOf("T_1"))
    }

    @Test
    fun `flow without any content is resolved empty with a warning`() {
        givenTemplate("T_1", area("Body", "body"))

        val result = subject.resolve(baseTemplate).single()

        result.content.shouldBeEqualTo(emptyList())
        result.warnings.single().contains("deployed empty").shouldBeEqualTo(true)
    }

    @Test
    fun `warns about markers on flows deployed into the templates and about ignored display rules`() {
        documentObjects += DocumentObjectBuilder("T_1", DocumentObjectType.Template).baseTemplateRef("BT_1")
            .displayRuleRef(DisplayRuleRef("R_1"))
            .content(listOf(area("Body", "body", order = 1), area("Footer", "footer"))).build()

        val warnings = subject.resolve(baseTemplate).single().warnings

        warnings.size.shouldBeEqualTo(2)
        warnings[0].contains("flow 'Body'").shouldBeEqualTo(true)
        warnings[1].contains("display rule of 'T_1'").shouldBeEqualTo(true)
    }

    private fun givenTemplate(id: String, vararg areas: DocumentContent) {
        documentObjects += DocumentObjectBuilder(id, DocumentObjectType.Template).baseTemplateRef("BT_1")
            .content(areas.toList()).build()
    }

    private fun area(flowName: String, text: String, order: Int? = null) = AreaBuilder()
        .paragraph { string(text) }.interactiveFlowName(flowName).baseContentOrder(order).build()

    private fun paragraphs(vararg texts: String): List<DocumentContent> = texts.map { ParagraphBuilder().string(it).build() }
}

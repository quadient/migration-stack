package com.quadient.migration.persistence

import com.quadient.migration.Postgres
import com.quadient.migration.api.ProjectName
import com.quadient.migration.api.dto.migrationmodel.CustomFieldMap
import com.quadient.migration.api.dto.migrationmodel.MappingItem
import com.quadient.migration.api.dto.migrationmodel.VariableStructure
import com.quadient.migration.api.dto.migrationmodel.VariableStructureRef
import com.quadient.migration.api.repository.AttachmentRepository
import com.quadient.migration.api.repository.BaseTemplateRepository
import com.quadient.migration.api.repository.DisplayRuleRepository
import com.quadient.migration.api.repository.DocumentObjectRepository
import com.quadient.migration.api.repository.ImageRepository
import com.quadient.migration.api.repository.MappingRepository
import com.quadient.migration.api.repository.ParagraphStyleRepository
import com.quadient.migration.api.repository.TextStyleRepository
import com.quadient.migration.api.repository.VariableRepository
import com.quadient.migration.api.repository.VariableStructureRepository
import com.quadient.migration.api.dto.migrationmodel.LiteralBaseTemplatePath
import com.quadient.migration.shared.BaseTemplateArea
import com.quadient.migration.shared.BaseTemplatePage
import com.quadient.migration.shared.Position
import com.quadient.migration.shared.Size
import com.quadient.migration.shared.VariablePathData
import com.quadient.migration.tools.aProjectConfig
import com.quadient.migration.tools.aVariable
import com.quadient.migration.tools.model.aDisplayRule
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import com.quadient.migration.api.dto.migrationmodel.Area
import com.quadient.migration.api.dto.migrationmodel.builder.DocumentObjectBuilder
import com.quadient.migration.shared.DocumentObjectType
import com.quadient.migration.shared.SkipOptions
import com.quadient.migration.tools.shouldBeEqualTo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.time.Clock

@Postgres
class MappingRepositoryTest {
    val projectConfig = aProjectConfig()
    val documentObjectRepository = mockk<DocumentObjectRepository>()
    val imageRepository = mockk<ImageRepository>()
    val attachmentRepository = mockk<AttachmentRepository>()
    val textStyleRepository = mockk<TextStyleRepository>()
    val paraStyleRepository = mockk<ParagraphStyleRepository>()
    val variableRepository = mockk<VariableRepository>()
    val variableStructureRepository = mockk<VariableStructureRepository>()
    val displayRuleRepository = mockk<DisplayRuleRepository>()
    val baseTemplateRepository = mockk<BaseTemplateRepository>()

    private val repo = MappingRepository(
        ProjectName(projectConfig.name),
        documentObjectRepository,
        imageRepository,
        attachmentRepository,
        textStyleRepository,
        paraStyleRepository,
        variableRepository,
        variableStructureRepository,
        displayRuleRepository,
        baseTemplateRepository,
    )

    @Test
    fun `apply variable mapping`() {
        every { variableRepository.find("varId") } returns aVariable(id = "varId", name = "Variable Name")
        every { variableStructureRepository.find("varStructId") } returns VariableStructure(
            id = "varStructId",
            name = "Variable Structure Name",
            originLocations = emptyList(),
            customFields = CustomFieldMap(mutableMapOf()),
            created = Clock.System.now(),
            lastUpdated = Clock.System.now(),
            structure = emptyMap(),
            languageVariable = null
        )
        every { variableStructureRepository.find(any()) } returns null
        every { variableStructureRepository.upsert(any()) } answers { firstArg() }
        every { variableRepository.upsert(any()) } just runs
        repo.upsert("varId", MappingItem.Variable(name = "new name", dataType = null))

        repo.applyVariableMapping("varId")

        verify { variableRepository.upsert(aVariable(id = "varId", name = "new name")) }
    }

    @Test
    fun `apply variable mapping structure`() {
        every { variableStructureRepository.find("varStructId") } returns VariableStructure(
            id = "varStructId",
            name = null,
            originLocations = emptyList(),
            customFields = CustomFieldMap(mutableMapOf()),
            created = Clock.System.now(),
            lastUpdated = Clock.System.now(),
            structure = emptyMap(),
            languageVariable = null
        )
        every { variableStructureRepository.upsert(any()) } just runs
        repo.upsert("varStructId", MappingItem.VariableStructure(
            name = "new name", mappings = mutableMapOf(
                "varId" to VariablePathData("somePath"), "anotherVarId" to VariablePathData("anotherPath")
            ), languageVariable = null, targetFolder = "new folder"
        ))

        repo.applyVariableStructureMapping("varStructId")

        verify {
            variableStructureRepository.upsert(
                match {
                    it.id == "varStructId" &&
                    it.name == "new name" &&
                    it.targetFolder == "new folder" &&
                    it.structure == mapOf(
                        "varId" to VariablePathData("somePath"),
                        "anotherVarId" to VariablePathData("anotherPath")
                    )
                }
            )
        }
    }

    @Test
    fun `apply display rule mapping`() {
        every { displayRuleRepository.find("ruleId") } returns aDisplayRule(id = "ruleId", name = "Old Rule")
        every { displayRuleRepository.upsert(any()) } just runs
        repo.upsert(
            "ruleId", MappingItem.DisplayRule(
                name = "new name",
                targetFolder = "/some/folder",
                targetId = "target-123",
                baseTemplate = LiteralBaseTemplatePath("template-base"),
                variableStructureRef = "ref",
                internal = true,
                skip = SkipOptions(true, "placeholder", "reason"),
            )
        )

        repo.getDisplayRuleMapping("ruleId").skip.shouldBeEqualTo(SkipOptions(true, "placeholder", "reason"))

        repo.applyDisplayRuleMapping("ruleId")

        verify {
            displayRuleRepository.upsert(
                match {
                    it.id == "ruleId" &&
                        it.name == "new name" &&
                        it.targetFolder == "/some/folder" &&
                        it.targetId?.id == "target-123" &&
                        it.baseTemplate == LiteralBaseTemplatePath("template-base") &&
                        it.internal &&
                        it.variableStructureRef == VariableStructureRef("ref") &&
                        it.skip == SkipOptions(true, "placeholder", "reason")
                }
            )
        }
    }

    @Test
    fun `apply base template mapping does nothing when base template does not exist`() {
        every { baseTemplateRepository.find("baseTemplateId") } returns null
        every { baseTemplateRepository.upsert(any()) } just runs
        repo.upsert(
            "baseTemplateId", MappingItem.BaseTemplate(
                name = "New Base Template",
                targetFolder = "icm://Interactive/Tenant/BaseTemplates/some.wfd",
                pages = listOf(
                    BaseTemplatePage(
                        name = "Page1",
                        pageWidth = Size.ofMillimeters(210.0),
                        pageHeight = Size.ofMillimeters(297.0),
                        areas = listOf(
                            BaseTemplateArea(
                                interactiveFlowName = "Flow1",
                                position = Position(Size.ofMillimeters(1.0), Size.ofMillimeters(2.0), Size.ofMillimeters(3.0), Size.ofMillimeters(4.0)),
                            )
                        ),
                    )
                ),
            )
        )

        repo.applyBaseTemplateMapping("baseTemplateId")

        verify(exactly = 0) { baseTemplateRepository.upsert(any()) }
    }

    @Test
    fun `area mapping persists area names, flowToNextPage and dynamic height and applies them`() {
        val page = DocumentObjectBuilder("pageId", DocumentObjectType.Page)
            .area { name("Header"); interactiveFlowName("flow1") }
            .area { name("Body") }
            .build()
        every { documentObjectRepository.find("pageId") } returns page
        every { documentObjectRepository.upsert(any()) } just runs

        repo.upsert(
            "pageId",
            MappingItem.Area(
                name = null,
                areas = mutableMapOf(0 to "flow1", 1 to null),
                flowToNextPage = mutableMapOf(0 to true),
                areaNames = mutableMapOf(0 to "Renamed header", 1 to null),
                dynamicHeight = mutableMapOf(1 to true),
            )
        )

        val stored = repo.getAreaMapping("pageId")
        assertEquals(mutableMapOf(0 to "Renamed header", 1 to null), stored.areaNames)
        assertEquals(mutableMapOf(0 to true), stored.flowToNextPage)
        assertEquals(mutableMapOf(1 to true), stored.dynamicHeight)

        repo.applyAreaMapping("pageId")

        verify {
            documentObjectRepository.upsert(match {
                val areas = it.content.filterIsInstance<Area>()
                areas.map { a -> a.name } == listOf("Renamed header", null)
                    && areas[0].flowToNextPage
                    && areas.map { a -> a.dynamicHeight } == listOf(false, true)
            })
        }
    }
}
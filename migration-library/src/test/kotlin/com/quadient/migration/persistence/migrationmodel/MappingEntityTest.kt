package com.quadient.migration.persistence.migrationmodel

import com.quadient.migration.api.dto.migrationmodel.Area
import com.quadient.migration.api.dto.migrationmodel.StringValue
import com.quadient.migration.api.dto.migrationmodel.Table as TableModel
import com.quadient.migration.api.dto.migrationmodel.VariableStructureRef
import com.quadient.migration.api.dto.migrationmodel.builder.DisplayRuleBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.DocumentObjectBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.ParagraphStyleBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.TableBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.TextStyleBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.documentcontent.AreaBuilder
import com.quadient.migration.api.dto.migrationmodel.LiteralBaseTemplatePath
import com.quadient.migration.shared.Alignment
import com.quadient.migration.shared.Color
import com.quadient.migration.shared.DataType
import com.quadient.migration.shared.DocumentObjectType
import com.quadient.migration.shared.DocumentObjectType.Block
import com.quadient.migration.shared.ImageType
import com.quadient.migration.shared.LineSpacing
import com.quadient.migration.shared.ParagraphPdfTaggingRule
import com.quadient.migration.shared.SkipOptions
import com.quadient.migration.shared.SuperOrSubscript
import com.quadient.migration.shared.TableAction
import com.quadient.migration.shared.TablePdfTaggingRule
import com.quadient.migration.shared.millimeters
import com.quadient.migration.shared.points
import com.quadient.migration.tools.aBlockDto
import com.quadient.migration.tools.aImageDto
import com.quadient.migration.tools.aParagraph
import com.quadient.migration.tools.aText
import com.quadient.migration.tools.aVariable
import com.quadient.migration.tools.shouldBeEqualTo
import com.quadient.migration.tools.shouldBeNull
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class MappingEntityTest {
    @Nested
    inner class DocumentObjectTest {
        @Test
        fun `document object mapped to null has skip set to default, type retained, and rest nullified`() {
            val mapping = MappingItemEntity.DocumentObject(
                name = null,
                internal = null,
                baseTemplate = null,
                targetFolder = null,
                type = null,
                variableStructureRef = null,
                skip = null,
            )
            val dto = aBlockDto(
                "doc1",
                name = "Test doc",
                internal = true,
                targetFolder = "folder1",
                type = DocumentObjectType.Section,
            )

            val result = mapping.apply(dto)

            assertEquals(result.name, null)
            assertEquals(result.internal, false)
            assertEquals(result.baseTemplate, null)
            assertEquals(result.targetFolder, null)
            assertEquals(result.type, DocumentObjectType.Section)
        }

        @Test
        fun `everything changes for document object with null mapping`() {
            val mapping = MappingItemEntity.DocumentObject(
                name = "new name",
                internal = false,
                baseTemplate = LiteralBaseTemplatePathEntity("new base"),
                targetFolder = "new folder",
                type = Block,
                variableStructureRef = "new structure",
                skip = SkipOptions(true, "ph", "reason"),
            )
            val dto = aBlockDto(
                "doc1",
                name = "Test doc",
                internal = true,
                baseTemplate = "base1",
                targetFolder = "folder1",
                type = DocumentObjectType.Section,
                variableStructureRef = VariableStructureRef("some structure"),
            )

            val result = mapping.apply(dto)

            assertEquals(result.name, "new name")
            assertEquals(result.internal, false)
            assertEquals(result.baseTemplate, LiteralBaseTemplatePath("new base"))
            assertEquals(result.targetFolder, "new folder")
            assertEquals(result.type, Block)
            assertEquals(result.variableStructureRef?.id, "new structure")
            assertEquals(result.skip.skipped, true)
            assertEquals(result.skip.placeholder, "ph")
            assertEquals(result.skip.reason, "reason")
        }
    }

    @Nested
    inner class AreaTest {
        @Test
        fun `nothing changes with null mapping`() {
            val mapping = MappingItemEntity.Area(name = null, areas = mutableMapOf())
            val dto = aBlockDto("doc1", content = listOf(Area(emptyList(), null, "Area 1"), Area(emptyList(), null, "Area 2")))

            val result = mapping.apply(dto)

            assertEquals((result.content[0] as Area).interactiveFlowName, "Area 1")
            assertEquals((result.content[1] as Area).interactiveFlowName, "Area 2")
        }

        @Test
        fun `maps interactiveFlowName`() {
            val mapping = MappingItemEntity.Area(
                name = null,
                areas = mutableMapOf(0 to "AddedFirstAreaName", 1 to null, 2 to "AddedLastAreaName"),
                flowToNextPage = mutableMapOf(0 to false, 1 to false, 2 to true)
            )
            val dto = aBlockDto(
                "doc1", content = listOf(
                    Area(emptyList(), null, null, true),
                    aParagraph(content = listOf(aText(content = listOf(StringValue("Default paragraph content"))))),
                    Area(emptyList(), null, "MiddleAreaFlow", false),
                    aParagraph(content = listOf(aText(content = listOf(StringValue("Another paragraph content"))))),
                    Area(emptyList(), null, null, false),
                )
            )

            val result = mapping.apply(dto)

            result.content.shouldBeEqualTo(
                listOf(
                    Area(emptyList(), null, "AddedFirstAreaName", false),
                    aParagraph(content = listOf(aText(content = listOf(StringValue("Default paragraph content"))))),
                    Area(emptyList(), null, null, false),
                    aParagraph(content = listOf(aText(content = listOf(StringValue("Another paragraph content"))))),
                    Area(emptyList(), null, "AddedLastAreaName", true),
                )
            )
        }

        @Test
        fun `flowToNextPage are mapped correctly when are missing entirely from the mapping`() {
            val mapping = MappingItemEntity.Area(
                name = null,
                areas = mutableMapOf(0 to "FirstArea", 1 to "SecondAreaModified"),
            )
            val block = aBlockDto(
                "doc1", content = listOf(
                    AreaBuilder().interactiveFlowName("FirstArea").build(),
                    AreaBuilder().interactiveFlowName("SecondArea").build(),
                    AreaBuilder().build(),
                    AreaBuilder().interactiveFlowName("FourthArea").build(),
                )
            )

            val result = mapping.apply(block)

            result.content.shouldBeEqualTo(
                listOf(
                    AreaBuilder().interactiveFlowName("FirstArea").flowToNextPage(false).build(),
                    AreaBuilder().interactiveFlowName("SecondAreaModified").flowToNextPage(false).build(),
                    AreaBuilder().flowToNextPage(false).build(),
                    AreaBuilder().interactiveFlowName("FourthArea").flowToNextPage(false).build(),
                )
            )
        }

        @Test
        fun `maps area names and keeps names of areas missing from the mapping`() {
            val mapping = MappingItemEntity.Area(
                name = null,
                areas = mutableMapOf(),
                areaNames = mutableMapOf(0 to "Renamed", 1 to null),
            )
            val block = aBlockDto(
                "doc1", content = listOf(
                    AreaBuilder().name("Header").build(),
                    AreaBuilder().name("Body").build(),
                    AreaBuilder().name("Footer").build(),
                )
            )

            val result = mapping.apply(block)

            result.content.shouldBeEqualTo(
                listOf(
                    AreaBuilder().name("Renamed").build(),
                    AreaBuilder().build(),
                    AreaBuilder().name("Footer").build(),
                )
            )
        }

        @Test
        fun `maps dynamic height and keeps dynamic height of areas missing from the mapping`() {
            val mapping = MappingItemEntity.Area(
                name = null,
                areas = mutableMapOf(),
                dynamicHeight = mutableMapOf(0 to true, 1 to false),
            )
            val block = DocumentObjectBuilder("doc1", Block)
                .area { }
                .area { dynamicHeight(true) }
                .area { dynamicHeight(true) }
                .build()

            val result = mapping.apply(block)

            result.content.shouldBeEqualTo(
                listOf(
                    AreaBuilder().dynamicHeight(true).build(),
                    AreaBuilder().build(),
                    AreaBuilder().dynamicHeight(true).build(),
                )
            )
        }

        @Test
        fun `area mapping keeps flowToNextPage, area names and dynamic height through dto conversion`() {
            val entity = MappingItemEntity.Area(
                name = null,
                areas = mutableMapOf(0 to "flow"),
                flowToNextPage = mutableMapOf(0 to true),
                areaNames = mutableMapOf(0 to "Header"),
                dynamicHeight = mutableMapOf(0 to true),
                baseContentOrder = mutableMapOf(0 to 1),
            )

            entity.toDto().toDb().shouldBeEqualTo(entity)
        }

        @Test
        fun `maps base content order, clears it when mapped to null and keeps it for areas missing from the mapping`() {
            val mapping = MappingItemEntity.Area(
                name = null,
                areas = mutableMapOf(),
                baseContentOrder = mutableMapOf(0 to 2, 1 to null),
            )
            val block = DocumentObjectBuilder("doc1", Block)
                .area { }
                .area { baseContentOrder(1) }
                .area { baseContentOrder(3) }
                .build()

            val result = mapping.apply(block)

            result.content.shouldBeEqualTo(
                listOf(
                    AreaBuilder().baseContentOrder(2).build(),
                    AreaBuilder().build(),
                    AreaBuilder().baseContentOrder(3).build(),
                )
            )
        }

        @Test
        fun `area mapping stored before area names were introduced is still readable`() {
            val json = kotlinx.serialization.json.Json
            val stored = json.encodeToString<MappingItemEntity>(
                MappingItemEntity.Area(name = null, areas = mutableMapOf(0 to "flow"), flowToNextPage = mutableMapOf(0 to true))
            )
            assertEquals(false, stored.contains("areaNames"), "Rows stored before area names must not contain the key: $stored")

            val entity = json.decodeFromString<MappingItemEntity>(stored) as MappingItemEntity.Area

            entity.areaNames.shouldBeEqualTo(mutableMapOf())
            entity.dynamicHeight.shouldBeEqualTo(mutableMapOf())
            entity.baseContentOrder.shouldBeEqualTo(mutableMapOf())
            entity.areas.shouldBeEqualTo(mutableMapOf(0 to "flow"))
        }
    }

    @Nested
    inner class ImageTest {
        @Test
        fun `image mapped to null has skip set to default and rest nullified`() {
            val mapping = MappingItemEntity.Image(
                name = null,
                targetFolder = null,
                sourcePath = null,
                skip = null,
            )
            val dto = aImageDto("img1", name = "test img", targetFolder = "dir1", sourcePath = "source1")

            val result = mapping.apply(dto)

            assertEquals(result.name, null)
            assertEquals(result.targetFolder, null)
            assertEquals(result.sourcePath, null)
            assertEquals(result.skip, SkipOptions(false, null, null))
        }

        @Test
        fun `everything changes for image with null mapping`() {
            val mapping = MappingItemEntity.Image(
                name = "new name",
                targetFolder = "new folder",
                sourcePath = "new path",
                imageType = ImageType.Gif,
                skip = SkipOptions(true, "ph", "reason"),
            )
            val dto = aImageDto("img1", name = "test img", targetFolder = "dir1", sourcePath = "source1")

            val result = mapping.apply(dto)

            assertEquals(result.name, "new name")
            assertEquals(result.targetFolder, "new folder")
            assertEquals(result.sourcePath, "new path")
            assertEquals(result.imageType, ImageType.Gif)
            assertEquals(result.skip.skipped, true)
            assertEquals(result.skip.placeholder, "ph")
            assertEquals(result.skip.reason, "reason")
        }
    }

    @Nested
    inner class ParagraphStyleTest {
        @Test
        fun `null mapping overwrites name and targetId, preserves definition`() {
            val mapping = MappingItemEntity.ParagraphStyle(
                name = null,
                targetId = null,
                definition = null,
            )
            val dto = ParagraphStyleBuilder("para1").name("para1").styleRef("other").definition {
                alignment(Alignment.JustifyLeft)
                defaultTabSize(10.0.millimeters())
            }.build()

            val result = mapping.apply(dto)

            assertEquals(null, result.name)
            assertEquals(null, result.targetId)
            assertEquals(dto.definition, result.definition)
        }

        @Test
        fun `full mapping applies name, targetId and definition`() {
            val mapping = MappingItemEntity.ParagraphStyle(
                name = "new name", targetId = "new other", definition = MappingItemEntity.ParagraphStyle.Def(
                    defaultTabSize = 15.0.millimeters(),
                    leftIndent = 6.0.millimeters(),
                    rightIndent = 6.0.millimeters(),
                    spaceAfter = 12.0.millimeters(),
                    spaceBefore = 12.0.millimeters(),
                    alignment = Alignment.JustifyCenter,
                    firstLineIndent = 3.0.millimeters(),
                    lineSpacing = LineSpacing.ExactFromPrevious(14.0.millimeters()),
                    keepWithNextParagraph = false,
                    tabs = TabsEntity(tabs = emptyList(), useOutsideTabs = true),
                    pdfTaggingRule = ParagraphPdfTaggingRule.Heading1
                )
            )
            val dto = ParagraphStyleBuilder("para1").name("para1").definition { }.build()

            val result = mapping.apply(dto)
            val resultDef = result.definition

            assertEquals("new name", result.name)
            assertEquals("new other", result.targetId?.id)
            assertEquals(15.0.millimeters(), resultDef.defaultTabSize)
            assertEquals(6.0.millimeters(), resultDef.leftIndent)
            assertEquals(6.0.millimeters(), resultDef.rightIndent)
            assertEquals(12.0.millimeters(), resultDef.spaceAfter)
            assertEquals(12.0.millimeters(), resultDef.spaceBefore)
            assertEquals(Alignment.JustifyCenter, resultDef.alignment)
            assertEquals(3.0.millimeters(), resultDef.firstLineIndent)
            assertEquals(LineSpacing.ExactFromPrevious(14.0.millimeters()), resultDef.lineSpacing)
            assertEquals(false, resultDef.keepWithNextParagraph)
            assertEquals(0, resultDef.tabs?.tabs?.size)
            assertEquals(true, resultDef.tabs?.useOutsideTabs)
            assertEquals(ParagraphPdfTaggingRule.Heading1, resultDef.pdfTaggingRule)
        }

        @Test
        fun `mapping without definition preserves existing definition`() {
            val mapping = MappingItemEntity.ParagraphStyle(
                name = "new name", targetId = "new other", definition = null
            )
            val dto = ParagraphStyleBuilder("para1").name("para1").definition {
                alignment(Alignment.JustifyLeft)
                defaultTabSize(10.0.millimeters())
            }.build()

            val result = mapping.apply(dto)

            assertEquals("new name", result.name)
            assertEquals("new other", result.targetId?.id)
            assertEquals(dto.definition, result.definition)
        }
    }

    @Nested
    inner class TextStyleTest {
        @Test
        fun `null mapping overwrites name and targetId, preserves definition`() {
            val mapping = MappingItemEntity.TextStyle(
                name = null,
                targetId = null,
                definition = null,
            )
            val dto = TextStyleBuilder("text1").name("Text Style 1").styleRef("other").definition { }.build()

            val result = mapping.apply(dto)

            assertEquals(null, result.name)
            assertEquals(null, result.targetId)
            assertEquals(dto.definition, result.definition)
        }

        @Test
        fun `full mapping applies name, targetId and definition`() {
            val mapping = MappingItemEntity.TextStyle(
                name = "new name", targetId = "new other", definition = MappingItemEntity.TextStyle.Def(
                    fontFamily = "New Font",
                    size = 12.0.points(),
                    foregroundColor = Color.fromHex("#FF0000"),
                    bold = true,
                    italic = false,
                    underline = false,
                    strikethrough = false,
                    superOrSubscript = SuperOrSubscript.Subscript,
                    interspacing = 1.0.points(),
                )
            )
            val dto = TextStyleBuilder("text1").name("Text Style 1").definition { }.build()

            val result = mapping.apply(dto)
            val resultDef = result.definition

            assertEquals("new name", result.name)
            assertEquals("new other", result.targetId?.id)
            assertEquals("New Font", resultDef.fontFamily)
            assertEquals(12.0.points(), resultDef.size)
            assertEquals(Color.fromHex("#FF0000"), resultDef.foregroundColor)
            assertEquals(true, resultDef.bold)
            assertEquals(false, resultDef.italic)
            assertEquals(false, resultDef.underline)
            assertEquals(false, resultDef.strikethrough)
            assertEquals(SuperOrSubscript.Subscript, resultDef.superOrSubscript)
            assertEquals(1.0.points(), resultDef.interspacing)
        }

        @Test
        fun `mapping without definition preserves existing definition`() {
            val mapping = MappingItemEntity.TextStyle(
                name = "new name", targetId = "new other", definition = null
            )
            val dto = TextStyleBuilder("text1").name("Text Style 1").definition { }.build()

            val result = mapping.apply(dto)

            assertEquals("new name", result.name)
            assertEquals("new other", result.targetId?.id)
            assertEquals(dto.definition, result.definition)
        }
    }

    @Nested
    inner class VariableTest {
        @Test
        fun `variable mapped to null has name changed to null but retains data type`() {
            val mapping = MappingItemEntity.Variable(
                name = null,
                dataType = null,
            )
            val dto = aVariable("var1", name = "Variable 1", dataType = DataType.String, defaultValue = "Default")

            val resultVar = mapping.apply(dto)

            assertEquals(resultVar.name, null)
            assertEquals(resultVar.dataType, DataType.String)
        }

        @Test
        fun `overrides with mapping`() {
            val mapping = MappingItemEntity.Variable(
                name = "new name",
                dataType = DataType.Double,
            )
            val dto = aVariable("var1", name = "Variable 1", dataType = DataType.String, defaultValue = "Default")

            val resultVar = mapping.apply(dto)

            assertEquals(resultVar.name, "new name")
            assertEquals(resultVar.dataType, DataType.Double)
        }
    }

    @Nested
    inner class TableTest {
        @Test
        fun `matching fingerprint applies all table properties`() {
            val docObj = DocumentObjectBuilder("doc1", Block).table { }.build()
            val mapping = MappingItemEntity.Table(tables = listOf(
                MappingItemEntity.Table.TableEntry(
                    contentPath = "table:0",
                    action = TableAction.Flatten,
                    pdfTaggingRule = TablePdfTaggingRule.Table,
                    pdfAlternateText = "New alt text",
                    fingerprint = (docObj.content[0] as TableModel).computeFingerprint(),
                    tableName = "Renamed Table",
                )
            ))
            val errors = mutableListOf<String>()

            val result = mapping.apply(docObj) { errors.add(it) }
            val resultTable = result.content[0] as TableModel

            resultTable.name.shouldBeEqualTo("Renamed Table")
            resultTable.pdfTaggingRule.shouldBeEqualTo(TablePdfTaggingRule.Table)
            resultTable.pdfAlternateText.shouldBeEqualTo("New alt text")
            resultTable.action.shouldBeEqualTo(TableAction.Flatten)
            errors.shouldBeEqualTo(emptyList())
        }

        @Test
        fun `fingerprint mismatch skips entry and calls onError`() {
            val docObj = DocumentObjectBuilder("doc1", Block).table { }.build()
            val mapping = MappingItemEntity.Table(tables = listOf(
                MappingItemEntity.Table.TableEntry(
                    contentPath = "table:0",
                    action = TableAction.Flatten,
                    pdfTaggingRule = null,
                    pdfAlternateText = null,
                    fingerprint = "wrong-fingerprint",
                    tableName = null,
                )
            ))
            val errors = mutableListOf<String>()

            mapping.apply(docObj) { errors.add(it) }

            errors.size.shouldBeEqualTo(1)
            errors[0].shouldBeEqualTo("Table mapping for 'doc1' at [table:0]: fingerprint mismatch. Stored: 'wrong-fingerprint', current: '0cols|0rows'. Content may have changed since last export. Skipping.")
        }

        @Test
        fun `missing content path skips entry and calls onError`() {
            val docObj = DocumentObjectBuilder("doc1", Block).table { }.build()
            val mapping = MappingItemEntity.Table(tables = listOf(
                MappingItemEntity.Table.TableEntry(
                    contentPath = "table:99",
                    action = TableAction.Keep,
                    pdfTaggingRule = null,
                    pdfAlternateText = null,
                    fingerprint = "any",
                    tableName = null,
                )
            ))
            val errors = mutableListOf<String>()

            mapping.apply(docObj) { errors.add(it) }

            errors.size.shouldBeEqualTo(1)
            errors[0].shouldBeEqualTo("Table mapping for 'doc1' at [table:99]: table not found at expected path. Skipping.")
        }

        @Test
        fun `successfully applies matching entry and reports error for mismatched entry`() {
            val tableOne = TableBuilder().build()
            val tableTwo = TableBuilder().action(TableAction.Keep).build()
            val docObj = DocumentObjectBuilder("doc1", Block).appendContent(tableOne).appendContent(tableTwo).build()
            val mapping = MappingItemEntity.Table(tables = listOf(
                MappingItemEntity.Table.TableEntry(
                    contentPath = "table:0",
                    action = TableAction.Flatten,
                    pdfTaggingRule = null,
                    pdfAlternateText = null,
                    fingerprint = tableOne.computeFingerprint(),
                    tableName = "Renamed",
                ),
                MappingItemEntity.Table.TableEntry(
                    contentPath = "table:1",
                    action = TableAction.Flatten,
                    pdfTaggingRule = null,
                    pdfAlternateText = null,
                    fingerprint = "wrong-fingerprint",
                    tableName = null,
                ),
            ))
            val errors = mutableListOf<String>()

            val result = mapping.apply(docObj) { errors.add(it) }

            val tables = result.content.filterIsInstance<TableModel>()
            tables[0].name.shouldBeEqualTo("Renamed")
            tables[0].action.shouldBeEqualTo(TableAction.Flatten)
            tables[1].action.shouldBeEqualTo(TableAction.Keep)
            errors.size.shouldBeEqualTo(1)
            errors[0].shouldBeEqualTo("Table mapping for 'doc1' at [table:1]: fingerprint mismatch. Stored: 'wrong-fingerprint', current: '0cols|0rows'. Content may have changed since last export. Skipping.")
        }
    }

    @Test
    fun `display rule mapping without skip resets skip to default`() {
        val mapping = MappingItemEntity.DisplayRule(
            name = null,
            targetFolder = null,
            targetId = null,
            baseTemplate = null,
            variableStructureRef = null,
            internal = null,
            skip = null,
        )
        val rule = DisplayRuleBuilder("rule1").skip(placeholder = "ph", reason = "reason").build()

        val result = mapping.apply(rule)

        result.skip.shouldBeEqualTo(SkipOptions(false, null, null))
    }

    @Test
    fun `display rule mapping applies skip`() {
        val mapping = MappingItemEntity.DisplayRule(
            name = null,
            targetFolder = null,
            targetId = null,
            baseTemplate = null,
            variableStructureRef = null,
            internal = null,
            skip = SkipOptions(true, "ph", "reason"),
        )
        val rule = DisplayRuleBuilder("rule1").build()

        val result = mapping.apply(rule)

        result.skip.shouldBeEqualTo(SkipOptions(true, "ph", "reason"))
    }

    @Test
    fun `display rule mapping stored before skip was introduced is still readable`() {
        val stored = """
            {"type":"com.quadient.migration.persistence.migrationmodel.MappingItemEntity.DisplayRule",
             "name":"rule","targetFolder":null,"targetId":null,"baseTemplate":null,"variableStructureRef":null,"internal":false}
        """.trimIndent()

        val entity = Json.decodeFromString<MappingItemEntity>(stored) as MappingItemEntity.DisplayRule

        entity.skip.shouldBeNull()
        entity.name.shouldBeEqualTo("rule")
    }
}

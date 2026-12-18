package com.quadient.migration.service

import com.quadient.migration.Postgres
import com.quadient.migration.api.dto.migrationmodel.builder.DisplayRuleBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.DocumentObjectBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.ImageBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.VariableBuilder
import com.quadient.migration.service.ContentTextSource.AlternateText
import com.quadient.migration.service.ContentTextSource.Content
import com.quadient.migration.service.ContentTextSource.OriginContent
import com.quadient.migration.service.ContentTextSource.Placeholder
import com.quadient.migration.service.ContentTextSource.TranslationIssue
import com.quadient.migration.service.ContentTextSource.Variable
import com.quadient.migration.shared.DataType
import com.quadient.migration.shared.DocumentObjectType
import com.quadient.migration.tools.aAttachmentRepository
import com.quadient.migration.tools.aDisplayRuleRepository
import com.quadient.migration.tools.aDocumentObjectRepository
import com.quadient.migration.tools.aImageRepository
import com.quadient.migration.tools.aVariableRepository
import com.quadient.migration.tools.shouldBeEqualTo
import org.junit.jupiter.api.Test

@Postgres
class ContentCollectorTest {
    private val documentObjectRepository = aDocumentObjectRepository()
    private val imageRepository = aImageRepository()
    private val displayRuleRepository = aDisplayRuleRepository()
    private val variableRepository = aVariableRepository()
    private val collector = ContentCollector(documentObjectRepository, imageRepository, aAttachmentRepository(), displayRuleRepository, variableRepository)

    @Test
    fun `collects texts and counts through references and accounts for untranslated content`() {
        documentObjectRepository.upsert(
            DocumentObjectBuilder("shared", DocumentObjectType.Block).internal(true).paragraph { string("Shared text") }.build()
        )
        documentObjectRepository.upsert(
            DocumentObjectBuilder("unsupported", DocumentObjectType.Block)
                .internal(true)
                .originContent("<w:fldSimple w:instr=\"SEQ\"/>")
                .skip("Manual: SEQ", "Unsupported field")
                .build()
        )
        imageRepository.upsert(ImageBuilder("logo").alternateText("Company logo").skip("Logo missing").build())
        displayRuleRepository.upsert(
            DisplayRuleBuilder("rule")
                .originContent("IF Total > 100")
                .addTranslationIssue("test:operator", "Unsupported operator", "MOD")
                .skip()
                .build()
        )
        variableRepository.upsert(VariableBuilder("name").name("FullName").dataType(DataType.String).build())
        val template = DocumentObjectBuilder("template", DocumentObjectType.Template)
            .addTranslationIssue("test:border", "Border approximated", "dashDotStroked")
            .paragraph {
                text {
                    string("Dear ")
                    variableRef("name")
                    string(", welcome")
                }
            }
            .documentObjectRef("shared", "rule")
            .documentObjectRef("unsupported", "rule")
            .imageRef("logo")
            .documentObjectRef("shared")
            .build()
        documentObjectRepository.upsert(template)

        val summary = collector.collect(template)

        summary.texts.map { it.source to it.text }.shouldBeEqualTo(
            listOf(
                TranslationIssue to "dashDotStroked",
                Content to "Dear ",
                Variable to "FullName",
                Variable to "name",
                Content to ", welcome",
                TranslationIssue to "MOD",
                OriginContent to "IF Total > 100",
                Content to "Shared text",
                Placeholder to "Manual: SEQ",
                OriginContent to "<w:fldSimple w:instr=\"SEQ\"/>",
                Placeholder to "Logo missing",
                AlternateText to "Company logo",
            )
        )
        summary.counts.shouldBeEqualTo(
            mapOf(
                "translationIssue" to 2,
                "paragraph" to 2,
                "variable" to 1,
                "documentObjectRef" to 3,
                "condition" to 2,
                "skippedCondition" to 2,
                "skipped" to 2,
                "image" to 1,
            )
        )
        summary.objectIds.shouldBeEqualTo(setOf("template", "shared", "unsupported"))
    }

    @Test
    fun `does not follow references when disabled`() {
        val template = DocumentObjectBuilder("template", DocumentObjectType.Template)
            .paragraph { string("Hello") }
            .documentObjectRef("missing")
            .build()

        val summary = collector.collect(template, false)

        summary.texts.map { it.text }.shouldBeEqualTo(listOf("Hello"))
        summary.counts.shouldBeEqualTo(mapOf("paragraph" to 1, "documentObjectRef" to 1))
    }

    @Test
    fun `counts but does not follow references to excluded objects`() {
        documentObjectRepository.upsert(
            DocumentObjectBuilder("module", DocumentObjectType.Block).paragraph { string("Module text") }.build()
        )
        val template = DocumentObjectBuilder("template", DocumentObjectType.Template)
            .paragraph { string("Hello") }
            .documentObjectRef("module")
            .build()

        val summary = collector.collect(template, true, setOf("module"))

        summary.texts.map { it.text }.shouldBeEqualTo(listOf("Hello"))
        summary.counts.shouldBeEqualTo(mapOf("paragraph" to 1, "documentObjectRef" to 1))
        summary.objectIds.shouldBeEqualTo(setOf("template"))
    }
}

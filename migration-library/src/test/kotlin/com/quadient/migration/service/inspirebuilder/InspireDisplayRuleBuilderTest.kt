package com.quadient.migration.service.inspirebuilder

import com.quadient.migration.api.dto.migrationmodel.DisplayRule
import com.quadient.migration.api.dto.migrationmodel.builder.DisplayRuleBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.VariableStructureBuilder
import com.quadient.migration.api.repository.DisplayRuleRepository
import com.quadient.migration.api.repository.VariableRepository
import com.quadient.migration.service.InteractiveResourcePathProvider
import com.quadient.migration.tools.aProjectConfig
import com.quadient.migration.tools.shouldBeEqualTo
import com.quadient.migration.tools.shouldBeNull
import com.quadient.wfdxml.WfdXmlBuilder
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test

class InspireDisplayRuleBuilderTest {
    val variableRepository = mockk<VariableRepository>()
    val displayRuleRepository = mockk<DisplayRuleRepository>()
    val config = aProjectConfig()

    val designerBuilder = DesignerDisplayRuleBuilder(variableRepository, displayRuleRepository)
    val interactiveBuilder = InteractiveDisplayRuleBuilder(
        config, variableRepository, displayRuleRepository, InteractiveResourcePathProvider(config)
    )

    val layout = WfdXmlBuilder().addLayout()
    val variableStructure = VariableStructureBuilder("VS_1").build()

    @Test
    fun `designer skipped rule with placeholder returns always true placeholder script`() {
        val rule = DisplayRuleBuilder("R_1").skip("Address", "Unsupported").build()

        val result = designerBuilder.toScript(rule, layout, variableStructure)

        result?.content.shouldBeEqualTo(
            "return String('originalRule=R_1 placeholder=Address')==String('originalRule=R_1 placeholder=Address');"
        )
    }

    @Test
    fun `designer skipped rule without placeholder returns null even with definition`() {
        val rule = DisplayRuleBuilder("R_1").comparison { value("A").equals().value("B") }.skip().build()

        val result = designerBuilder.toScript(rule, layout, variableStructure)

        result.shouldBeNull()
    }

    @Test
    fun `interactive skipped external rule with placeholder returns placeholder script instead of jrd reference`() {
        val rule = DisplayRuleBuilder("R_1")
            .comparison { value("A").equals().value("B") }
            .internal(false)
            .skip("Address")
            .build()

        val result = interactiveBuilder.toScript(rule, layout, variableStructure)

        result?.content.shouldBeEqualTo(
            "return String('originalRule=R_1 placeholder=Address')==String('originalRule=R_1 placeholder=Address');"
        )
    }

    @Test
    fun `interactive skipped rule without placeholder and without definition returns null`() {
        val rule = DisplayRuleBuilder("R_1").skip().build()

        val result = interactiveBuilder.toScript(rule, layout, variableStructure)

        result.shouldBeNull()
    }

    @Test
    fun `designer rule targeting skipped rule returns placeholder of the target rule`() {
        DisplayRuleBuilder("R_target").skip("Target placeholder").build().mock()
        val rule = DisplayRuleBuilder("R_1").targetId("R_target").build()

        val result = designerBuilder.toScript(rule, layout, variableStructure)

        result?.content.shouldBeEqualTo(
            "return String('originalRule=R_1 resolvedRuleId=R_target placeholder=Target placeholder')" +
                "==String('originalRule=R_1 resolvedRuleId=R_target placeholder=Target placeholder');"
        )
    }

    @Test
    fun `interactive rule targeting skipped rule returns placeholder of the target rule`() {
        DisplayRuleBuilder("R_target").skip("Target placeholder").build().mock()
        val rule = DisplayRuleBuilder("R_1").targetId("R_target").build()

        val result = interactiveBuilder.toScript(rule, layout, variableStructure)

        result?.content.shouldBeEqualTo(
            "return String('originalRule=R_1 resolvedRuleId=R_target placeholder=Target placeholder')" +
                "==String('originalRule=R_1 resolvedRuleId=R_target placeholder=Target placeholder');"
        )
    }

    @Test
    fun `rule targeting skipped rule without placeholder returns null`() {
        DisplayRuleBuilder("R_target").skip().build().mock()
        val rule = DisplayRuleBuilder("R_1").targetId("R_target").build()

        val result = interactiveBuilder.toScript(rule, layout, variableStructure)

        result.shouldBeNull()
    }

    @Test
    fun `skipped rule with target uses its own placeholder and does not look up the target`() {
        val rule = DisplayRuleBuilder("R_1").targetId("R_target").skip("Own placeholder").build()

        val result = interactiveBuilder.toScript(rule, layout, variableStructure)

        result?.content.shouldBeEqualTo(
            "return String('originalRule=R_1 placeholder=Own placeholder')==String('originalRule=R_1 placeholder=Own placeholder');"
        )
        verify(exactly = 0) { displayRuleRepository.findOrFail(any()) }
    }

    @Test
    fun `quotes in placeholder are escaped in the script`() {
        val rule = DisplayRuleBuilder("R_1").skip("Client's address").build()

        val result = interactiveBuilder.toScript(rule, layout, variableStructure)

        result?.content.shouldBeEqualTo(
            "return String('originalRule=R_1 placeholder=Client\\'s address')==String('originalRule=R_1 placeholder=Client\\'s address');"
        )
    }

    private fun DisplayRule.mock(): DisplayRule {
        every { displayRuleRepository.findOrFail(id) } returns this
        return this
    }
}

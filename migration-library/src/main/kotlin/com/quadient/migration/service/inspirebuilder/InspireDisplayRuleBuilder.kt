package com.quadient.migration.service.inspirebuilder

import com.quadient.migration.api.ProjectConfig
import com.quadient.migration.api.dto.migrationmodel.DisplayRule
import com.quadient.migration.api.dto.migrationmodel.Variable
import com.quadient.migration.api.dto.migrationmodel.VariableRef
import com.quadient.migration.api.dto.migrationmodel.VariableStructure
import com.quadient.migration.api.repository.DisplayRuleRepository
import com.quadient.migration.api.repository.VariableRepository
import com.quadient.migration.service.ResourcePathProvider
import com.quadient.migration.service.resolveTarget
import com.quadient.migration.shared.BinOp
import com.quadient.migration.shared.Binary
import com.quadient.migration.shared.DisplayRuleDefinition
import com.quadient.migration.shared.Function
import com.quadient.migration.shared.Group
import com.quadient.migration.shared.Literal
import com.quadient.migration.shared.LiteralDataType
import com.quadient.migration.shared.LiteralOrFunctionCall
import com.quadient.migration.tools.logger
import com.quadient.wfdxml.api.module.Layout
import org.slf4j.Logger

sealed interface RuleScript {
    val content: String
}

private data class RuleScriptImpl(override val content: String) : RuleScript {
    override fun toString(): String = content
}

private fun String.toRuleScript(): RuleScript = RuleScriptImpl(this)

interface InspireDisplayRuleBuilder {
    fun toScript(rule: DisplayRule, layout: Layout, variableStructure: VariableStructure): RuleScript?

    fun toCode(rule: DisplayRule, variableStructure: VariableStructure): String?
}

class DesignerDisplayRuleBuilder(
    private val variableRepository: VariableRepository,
    private val displayRuleRepository: DisplayRuleRepository,
) : InspireDisplayRuleBuilder {
    private val log by logger()

    override fun toScript(rule: DisplayRule, layout: Layout, variableStructure: VariableStructure): RuleScript? {
        val resolvedRule = rule.resolveTarget(displayRuleRepository::findOrFail)
        if (resolvedRule.skip.skipped) {
            log.logSkip(rule, resolvedRule)
            return rule.skippedScript(resolvedRule)
        }

        val def = resolvedRule.definition ?: error("Display rule '${resolvedRule.id}' definition is null.")
        return def.toScript(layout, variableStructure, variableRepository::findOrFail)
    }

    override fun toCode(rule: DisplayRule, variableStructure: VariableStructure): String? {
        return rule.definition?.toScript(null, variableStructure, variableRepository::findOrFail)?.content
    }
}


open class InteractiveDisplayRuleBuilder(
    private val projectConfig: ProjectConfig,
    private val variableRepository: VariableRepository,
    private val displayRuleRepository: DisplayRuleRepository,
    private val resourcePathProvider: ResourcePathProvider,
) : InspireDisplayRuleBuilder {
    private val log by logger()

    override fun toScript(rule: DisplayRule, layout: Layout, variableStructure: VariableStructure): RuleScript? {
        val resolvedRule = rule.resolveTarget(displayRuleRepository::findOrFail)
        if (resolvedRule.skip.skipped) {
            log.logSkip(rule, resolvedRule)
            return rule.skippedScript(resolvedRule)
        }

        val def = resolvedRule.definition ?: error("Display rule '${resolvedRule.id}' definition is null.")

        return if (resolvedRule.internal || def.containsFunction()) {
            // Rules with functions are always deployed as internal because JRD files do not properly support them
            def.toScript(layout, variableStructure, variableRepository::findOrFail)
        } else {
            // Reference external jrd, register the variables first
            for (ref in resolvedRule.collectRefs()) {
                when (ref) {
                    is VariableRef -> {
                        val variableModel = variableRepository.findOrFail(ref.id)
                        val variablePathData = variableStructure.structure[ref.id]
                        val resolvedPath =
                            variablePathData?.path?.resolve(variableStructure, variableRepository::findOrFail)
                        if (!resolvedPath.isNullOrBlank()) {
                            val variableName = variablePathData.name ?: variableModel.nameOrId()

                            getOrCreateVariable(
                                layout.data, variableName, variableModel, resolvedPath
                            )
                        }
                    }

                    else -> {}
                }
            }

            val path = resourcePathProvider
                .getDisplayRulePath(resolvedRule)
                .toMapInteractive(projectConfig.interactiveTenant)
            "return (do.evalFile(Bool, String(${toScriptStringLiteral(path)}))==true);".toRuleScript()
        }
    }

    override fun toCode(rule: DisplayRule, variableStructure: VariableStructure): String? {
        return rule.definition?.toScript(null, variableStructure, variableRepository::findOrFail)?.content
    }
}

private fun Logger.logSkip(rule: DisplayRule, resolvedRule: DisplayRule) {
    val reason = resolvedRule.skip.reason
    val isResolved = rule.id != resolvedRule.id
    val isResolvedLogMessage = if (isResolved) " resolved to '${resolvedRule.id}'" else ""

    if (reason != null) {
        this.debug("Display rule '{}'{} is skipped with reason: '{}'", rule.id, isResolvedLogMessage, reason)
    } else {
        this.debug("Display rule '{}'{} is skipped without reason", rule.id, isResolvedLogMessage)
    }
}

private fun DisplayRule.skippedScript(resolvedRule: DisplayRule): RuleScript? {
    val placeholder = resolvedRule.skip.placeholder
    val isResolved = this.id != resolvedRule.id
    val isResolvedPlaceholder = if (isResolved) " resolvedRuleId=${resolvedRule.id}" else ""

    return if (placeholder == null) {
        null
    } else {
        val message = toScriptStringLiteral("originalRule=${this.id}$isResolvedPlaceholder placeholder=$placeholder")
        "return String($message)==String($message);".toRuleScript()
    }
}

class EvolveDisplayRuleBuilder(
    projectConfig: ProjectConfig,
    variableRepository: VariableRepository,
    displayRuleRepository: DisplayRuleRepository,
    resourcePathProvider: ResourcePathProvider,
) : InteractiveDisplayRuleBuilder(projectConfig, variableRepository, displayRuleRepository, resourcePathProvider)

fun DisplayRuleDefinition.toScript(
    layout: Layout?, variableStructure: VariableStructure, findVar: (String) -> Variable
): RuleScript {
    return "return ${this.group.toScript(layout, variableStructure, findVar)};".toRuleScript()
}

fun Group.toScript(
    layout: Layout?, variableStructure: VariableStructure, findVar: (String) -> Variable
): String {
    val expressions = """(${
        items.joinToString(
            separator = " ${operator.toInlineCondition()} ", transform = {
                when (it) {
                    is Binary -> it.toScript(layout, variableStructure, findVar)
                    is Group -> it.toScript(layout, variableStructure, findVar)
                }
            })
    })"""
    return if (negation) {
        "not $expressions"
    } else {
        expressions
    }
}

fun Binary.toScript(
    layout: Layout?, variableStructure: VariableStructure, findVar: (String) -> Variable
): String {
    val leftScriptResult = left.toScript(layout, variableStructure, findVar)
    val rightScriptResult = right.toScript(layout, variableStructure, findVar)

    val binary = operator.toScript(leftScriptResult, rightScriptResult)
    return if (leftScriptResult is ScriptResult.Success && rightScriptResult is ScriptResult.Success) {
        binary
    } else {
        BinOp.Equals.toScript(
            ScriptResult.Success("String('${binary.replace("'", "")}')"), ScriptResult.Success("String('unmapped')")
        )
    }
}

fun BinOp.toScript(left: ScriptResult, right: ScriptResult): String {
    return when (this) {
        BinOp.Equals -> "$left==$right"
        BinOp.EqualsCaseInsensitive -> "$left.equalCaseInsensitive($right)"
        BinOp.NotEquals -> "$left!=$right"
        BinOp.NotEqualsCaseInsensitive -> "(not $left.equalCaseInsensitive($right))"
        BinOp.GreaterThan -> "$left>$right"
        BinOp.GreaterOrEqualThan -> "$left>=$right"
        BinOp.LessThan -> "$left<$right"
        BinOp.LessOrEqualThen -> "$left<=$right"
        BinOp.Contains -> "$left.contains($right)"
        BinOp.ContainsCaseInsensitive -> "$left.containsCaseInsensitive($right)"
        BinOp.NotContains -> "(not $left.contains($right))"
        BinOp.NotContainsCaseInsensitive -> "(not $left.containsCaseInsensitive($right))"
        BinOp.BeginsWith -> "$left.beginWith($right)"
        BinOp.BeginsWithCaseInsensitive -> "$left.beginWithCaseInsensitive($right)"
        BinOp.NotBeginsWith -> "(not $left.beginWith($right))"
        BinOp.NotBeginsWithCaseInsensitive -> "(not $left.beginWithCaseInsensitive($right))"
        BinOp.EndsWith -> "$left.endWith($right)"
        BinOp.EndsWithCaseInsensitive -> "$left.endWithCaseInsensitive($right)"
        BinOp.NotEndsWith -> "(not $left.endWith($right))"
        BinOp.NotEndsWithCaseInsensitive -> "(not $left.endWithCaseInsensitive($right))"
    }
}

fun LiteralOrFunctionCall.toScript(
    layout: Layout?, variableStructure: VariableStructure, findVar: (String) -> Variable
): ScriptResult {
    return when (this) {
        is Literal -> this.toScript(layout, variableStructure, findVar)
        is Function -> this.toScript(layout, variableStructure, findVar)
    }
}

fun Function.toScript(
    layout: Layout?, variableStructure: VariableStructure, findVar: (String) -> Variable
): ScriptResult {
    val funcName = when (this) {
        is Function.Contains -> "contains"
        is Function.Left -> "left"
        is Function.Right -> "right"
        is Function.Trim -> "toWhiteSpaceTrimmed"
        is Function.LowerCase -> "toLowerCase"
        is Function.UpperCase -> "toUpperCase"
    }

    var allSuccess = true
    val subject = args[0].toScript(layout, variableStructure, findVar)
    allSuccess = allSuccess && subject is ScriptResult.Success
    val rest = args.toMutableList()
    rest.removeFirst()

    val funcArgs = rest.joinToString(", ") {
        val result = it.toScript(layout, variableStructure, findVar)
        allSuccess = allSuccess && result is ScriptResult.Success
        result.toString()
    }

    return if (allSuccess) {
        ScriptResult.Success("(${subject}).$funcName($funcArgs)")
    } else {
        ScriptResult.Failure("(${subject}).$funcName($funcArgs)")
    }
}

fun Literal.toScript(
    layout: Layout?, variableStructure: VariableStructure, findVar: (String) -> Variable
): ScriptResult {
    return when (dataType) {
        LiteralDataType.Variable -> variableToScript(value, layout, variableStructure, findVar)
        LiteralDataType.String -> ScriptResult.Success("String(${toScriptStringLiteral(value)})")
        LiteralDataType.Number -> ScriptResult.Success(value)
        LiteralDataType.Boolean -> ScriptResult.Success(value.lowercase().toBooleanStrict().toString())
    }
}
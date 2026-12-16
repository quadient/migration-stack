package com.quadient.migration.service.inspirebuilder

import com.quadient.migration.api.dto.migrationmodel.StringValue
import com.quadient.migration.api.dto.migrationmodel.Variable
import com.quadient.migration.api.dto.migrationmodel.VariableRef
import com.quadient.migration.api.dto.migrationmodel.VariableStringContent
import com.quadient.migration.api.dto.migrationmodel.VariableStructure
import com.quadient.migration.service.IcmDataCache
import com.quadient.migration.shared.Color
import com.quadient.migration.shared.IcmPath
import com.quadient.migration.shared.LiteralPath
import com.quadient.migration.shared.VariablePath
import com.quadient.migration.shared.VariableRefPath
import com.quadient.wfdxml.api.layoutnodes.FillStyle
import com.quadient.wfdxml.api.layoutnodes.Flow
import com.quadient.wfdxml.api.layoutnodes.Font
import com.quadient.wfdxml.api.layoutnodes.Image
import com.quadient.wfdxml.api.layoutnodes.LocationType
import com.quadient.wfdxml.api.layoutnodes.data.Data
import com.quadient.wfdxml.api.layoutnodes.data.DataType
import com.quadient.wfdxml.api.layoutnodes.data.Variable as WfdXmlVariable
import com.quadient.wfdxml.api.layoutnodes.data.VariableKind
import com.quadient.wfdxml.api.layoutnodes.font.SubFont
import com.quadient.wfdxml.api.module.Layout
import com.quadient.wfdxml.internal.Group
import com.quadient.wfdxml.internal.layoutnodes.FlowImpl
import com.quadient.wfdxml.internal.layoutnodes.FontImpl
import com.quadient.wfdxml.internal.layoutnodes.ImageImpl
import com.quadient.wfdxml.internal.layoutnodes.data.DataImpl
import com.quadient.wfdxml.internal.layoutnodes.data.VariableImpl
import com.quadient.wfdxml.internal.module.layout.LayoutImpl
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.io.StringWriter
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory.newInstance
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import com.quadient.migration.shared.DataType as DataTypeModel

fun getDataType(dataType: DataTypeModel): DataType {
    return when (dataType) {
        DataTypeModel.DateTime -> DataType.DATE_TIME
        DataTypeModel.Integer -> DataType.INT
        DataTypeModel.Integer64 -> DataType.INT64
        DataTypeModel.Double -> DataType.DOUBLE
        DataTypeModel.String -> DataType.STRING
        DataTypeModel.Boolean -> DataType.BOOL
        DataTypeModel.Currency -> DataType.CURRENCY
        DataTypeModel.Array -> DataType.ARRAY
        DataTypeModel.SubTree -> DataType.SUB_TREE
    }
}

fun removeDataFromVariablePath(path: String): String = if (path == "Data") "" else path.removePrefix("Data.")

fun removeValueFromVariablePath(path: String): String {
    return path.split(".").mapNotNull {
        when (it.lowercase()) {
            "value" -> null
            else -> it
        }
    }.joinToString(".")
}

sealed class VariablePathPart(val name: String, val dataType: DataTypeModel) {
    val children = mutableMapOf<String, VariablePathPart>()
}

class ArrayVariable(name: String) : VariablePathPart(name, DataTypeModel.Array)
class SubtreeVariable(name: String) : VariablePathPart(name, DataTypeModel.SubTree)
class LeafVariable(name: String, dataType: DataTypeModel) : VariablePathPart(name, dataType)

fun buildVariableTree(
    paths: List<String>, variableTypes: Map<String, DataTypeModel> = emptyMap(),
): Map<String, VariablePathPart> {
    val root = mutableMapOf<String, VariablePathPart>()
    val normalizedTypes = variableTypes.mapKeys { (path, _) -> removeValueFromVariablePath(path) }

    for (path in paths) {
        val parts = path.split(".")
        var currentMap = root
        val currentPath = mutableListOf<String>()

        var i = 0
        while (i < parts.size) {
            val part = parts[i]

            if (part.lowercase() == "value") {
                i++
                continue
            }

            currentPath.add(part)
            val isArray = (i + 1 < parts.size && parts[i + 1].lowercase() == "value")
            val variable = currentMap.getOrPut(part) {
                when (val type = normalizedTypes[currentPath.joinToString(".")]) {
                    DataTypeModel.Array -> ArrayVariable(part)
                    DataTypeModel.SubTree -> SubtreeVariable(part)
                    null -> if (isArray) ArrayVariable(part) else SubtreeVariable(part)
                    else -> LeafVariable(part, type)
                }
            }

            require(variable !is LeafVariable || i == parts.lastIndex) {
                "Leaf variable '${variable.name}' cannot contain child variables"
            }
            currentMap = variable.children
            i++
        }
    }

    return root
}

fun getImageByName(layout: Layout, imageName: String?): Image? {
    val imageGroup = (layout as LayoutImpl).children.find { it.name == "Images" } as Group
    return imageGroup.children.find { (it as ImageImpl).name == imageName } as? Image
}

fun getFlowByName(layout: Layout, flowName: String?): Flow? {
    val flowGroup =
        (layout as LayoutImpl).children.find { it.name == "Flows" } as Group
    return flowGroup.children.find { (it as FlowImpl).name == flowName } as? Flow
}

fun getFontByName(layout: Layout, fontName: String): Font? {
    val fontGroup = (layout as LayoutImpl).children.find { it.name == "Fonts" } as Group
    return fontGroup.children.find { (it as FontImpl).name == fontName } as? Font
}

fun getTextStyleByName(layout: Layout, styleName: String): com.quadient.wfdxml.api.layoutnodes.TextStyle? {
    val textStyleGroup = (layout as LayoutImpl).children.find { it.name == "TextStyles" } as Group
    return textStyleGroup.children.find { (it as com.quadient.wfdxml.internal.layoutnodes.TextStyleImpl).name == styleName } as? com.quadient.wfdxml.api.layoutnodes.TextStyle
}

fun findParagraphStyleByName(layout: Layout, styleName: String): com.quadient.wfdxml.api.layoutnodes.ParagraphStyle? {
    val paragraphStyleGroup = (layout as LayoutImpl).children.find { it.name == "ParagraphStyles" } as Group
    return paragraphStyleGroup.children.find {
        (it as com.quadient.wfdxml.internal.layoutnodes.ParagraphStyleImpl).name == styleName
    } as? com.quadient.wfdxml.api.layoutnodes.ParagraphStyle
}

fun getTableStyleByName(layout: Layout, styleName: String): com.quadient.wfdxml.api.layoutnodes.TableStyle? {
    val otherGroup = (layout as LayoutImpl).children.find { it.name == "Others" } as Group
    return otherGroup.children.find { (it as? com.quadient.wfdxml.internal.layoutnodes.TableStyleImpl)?.name == styleName } as? com.quadient.wfdxml.api.layoutnodes.TableStyle
}

private fun getColorByRGB(layout: Layout, r: Int, g: Int, b: Int): com.quadient.wfdxml.api.layoutnodes.Color? {
    val colorGroup = (layout as LayoutImpl).children.find { it.name == "Colors" } as Group
    val targetRed = r / 255.0
    val targetGreen = g / 255.0
    val targetBlue = b / 255.0
    return colorGroup.children.find {
        val color = it as com.quadient.wfdxml.internal.layoutnodes.ColorImpl
        val colorRgb = color.colorRgb
        colorRgb.red == targetRed && colorRgb.green == targetGreen && colorRgb.blue == targetBlue
    } as? com.quadient.wfdxml.api.layoutnodes.Color
}

fun Color.resolve(layout: Layout): FillStyle? {
    val colorName = "Color R${this.red()} G${this.green()} B${this.blue()}"
    val layoutColor = getColorByRGB(layout, this.red(), this.green(), this.blue())
        ?: layout.addColor().setName(colorName).setDisplayName(colorName)
            .setRGB(this.red(), this.green(), this.blue())

    val fillStyleName = "FillStyle R${this.red()} G${this.green()} B${this.blue()}"
    return getFillStyleByColor(layout, layoutColor)
        ?: layout.addFillStyle().setName(fillStyleName).setDisplayName(fillStyleName).setColor(layoutColor)
}

private fun getFillStyleByColor(layout: Layout, color: com.quadient.wfdxml.api.layoutnodes.Color): FillStyle? {
    val fillStyleGroup = (layout as LayoutImpl).children.find { it.name == "FillStyles" } as Group
    return fillStyleGroup.children.find {
        val fillStyle = it as com.quadient.wfdxml.internal.layoutnodes.FillStyleImpl
        fillStyle.color == color
    } as? FillStyle
}

fun getVariable(data: DataImpl, name: String, parentPath: String): VariableImpl? {
    val byExistingParentId = data.children.find {
        val variable = it as VariableImpl
        variable.name == name && variable.existingParentId == parentPath
    } as? VariableImpl
    if (byExistingParentId != null) return byExistingParentId

    val normalizedParent = removeValueFromVariablePath(removeDataFromVariablePath(parentPath))
    val pathParts = if (normalizedParent.isBlank()) {
        arrayOf(name)
    } else {
        (normalizedParent.split(".") + name).toTypedArray()
    }
    return try {
        data.findVariable(*pathParts)
    } catch (_: Exception) {
        null
    }
}

fun buildFontName(bold: Boolean, italic: Boolean): String {
    if (bold && italic) {
        return "Bold Italic"
    }

    if (bold) {
        return "Bold"
    }

    if (italic) {
        return "Italic"
    }

    return "Regular"
}

data class FontKey(
    val fontName: String,
    val subFontName: String,
)

fun fontDataStringToMap(fontDataString: String): Map<FontKey, String> {
    val fontDataStringList = fontDataString.split(";").filter { it.isNotBlank() }

    return fontDataStringList.associate {
        val fontDataParts = it.split(",")
        FontKey(fontDataParts[0], fontDataParts[1]) to fontDataParts[2]
    }
}

private val disallowedCharsRegex = Regex("[\\s\\-()?!.:;]")

fun sanitizeVariablePart(part: String): String {
    return part.replace(disallowedCharsRegex, "_")
}

fun extractExtensionFromPath(path: String?): String? {
    if (path.isNullOrBlank()) return null
    val lastDot = path.lastIndexOf('.')
    val lastSlash = maxOf(path.lastIndexOf('/'), path.lastIndexOf('\\'))

    return if (lastDot > lastSlash && lastDot > 0 && lastDot < path.length - 1) {
        ".${path.substring(lastDot + 1)}"
    } else {
        null
    }
}

fun appendExtensionIfMissing(fileName: String, sourcePath: String?): String {
    val lastDot = fileName.lastIndexOf('.')
    val hasExtension = lastDot > 0 && lastDot < fileName.length - 1

    if (hasExtension) {
        return fileName
    }

    val extension = extractExtensionFromPath(sourcePath)
    return if (extension != null) {
        fileName + extension
    } else {
        fileName
    }
}

fun toScriptStringLiteral(value: String): String = "'${
    value.replace("\\", "\\\\").replace("\"", "\\\"").replace("'", "\\'")
}'"

fun resolveDefaultFont(layout: Layout, icmDataCache: IcmDataCache): Font {
    val defaultFont = requireNotNull((layout as LayoutImpl).defTextStyle.font) { "Layout must contain default font." }
    val defaultFontName = icmDataCache.defaultFontName
    defaultFont.setName(defaultFontName).setFontName(defaultFontName)
    upsertSubFont(icmDataCache, defaultFont, isBold = false, isItalic = false)
    return defaultFont
}

fun upsertSubFont(
    icmDataCache: IcmDataCache, font: Font, isBold: Boolean, isItalic: Boolean, sourceFontName: String = font.name,
): SubFont? {
    val subFontName = buildFontName(isBold, isItalic)

    val fontLocation = icmDataCache.font[FontKey(sourceFontName, subFontName)]
        ?: icmDataCache.font[FontKey(sourceFontName, buildFontName(bold = false, italic = false))]
        ?: return font.subFonts.firstOrNull { it.name == subFontName }

    font.subFonts.removeAll { it.name == subFontName }
    return font.addSubfont().setName(subFontName).setBold(isBold).setItalic(isItalic)
        .setLocation(fontLocation, LocationType.ICM)
}

fun enrichLayoutWithSourceBaseTemplate(
    icmDataCache: IcmDataCache, documentObjectXml: String, sourceBaseTemplatePath: IcmPath,
): String {
    val sourceBaseTemplateXml = icmDataCache.wfd2Xml(sourceBaseTemplatePath)

    val sourceBaseTemplateDoc = sourceBaseTemplateXml.toXmlDocument()
    val documentObjectDoc = documentObjectXml.toXmlDocument()

    val sourceBaseLayoutNode = sourceBaseTemplateDoc.getElementsByTagName("Layout").item(0) as? Element
        ?: error("Source base template '$sourceBaseTemplatePath' does not contain a Layout element.")
    val sourceBaseInnerLayoutNode = sourceBaseLayoutNode.firstElementChildByTag("Layout")
        ?: error("Source base template '$sourceBaseTemplatePath' does not contain an inner Layout element.")

    val documentObjectInnerLayoutNode =
        documentObjectDoc.getElementsByTagName("Layout").item(0)?.firstElementChildByTag("Layout")
            ?.let { sourceBaseTemplateDoc.importNode(it, true) }
            ?: error("Document object does not contain an inner Layout element.")

    sourceBaseLayoutNode.replaceChild(documentObjectInnerLayoutNode, sourceBaseInnerLayoutNode)
    return sourceBaseTemplateDoc.toXmlString()
}

private fun String.toXmlDocument(): Document =
    DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(InputSource(StringReader(this)))

private fun Document.toXmlString(): String {
    val result = StringWriter()
    val transformer = newInstance().newTransformer()
    transformer.transform(DOMSource(this), StreamResult(result))
    return result.toString().replace(Regex("<Value>([\\s\\S]*?)</Value>")) { matchResult ->
        val value = matchResult.groupValues[1]
        val encoded = value.replace("\n", "&#xa;").replace("\r", "")
        "<Value>$encoded</Value>"
    }
}

private fun Node.firstElementChildByTag(tag: String): Element? =
    (0 until childNodes.length).asSequence().map { childNodes.item(it) }.filterIsInstance<Element>()
        .firstOrNull { it.tagName == tag }

fun getOrCreateVariable(
    data: Data, variableName: String, variableModel: Variable, variablePath: String
): WfdXmlVariable {
    val variable = getVariable(data as DataImpl, variableName, variablePath)
    return variable ?: data.addVariable().setName(variableName).setKind(VariableKind.DISCONNECTED)
        .setDataType(getDataType(variableModel.dataType)).setExistingParentId(variablePath)
        .setValueIfAvailable(variableModel)
}

sealed interface ScriptResult {
    data class Success(val variableScript: String) : ScriptResult {
        override fun toString() = variableScript
    }

    data class Failure(val variableName: String) : ScriptResult {
        override fun toString() = variableName
    }
}

fun variableToScript(
    id: String, layout: Layout?, variableStructure: VariableStructure, findVar: (String) -> Variable
): ScriptResult {
    val variableModel = findVar(id)
    val variablePathData = variableStructure.structure[id]
    val resolvedPath = variablePathData?.path?.resolve(variableStructure, findVar)?.takeIf { it.isNotBlank() }
    return if (resolvedPath.isNullOrBlank()) {
        ScriptResult.Failure(variablePathData?.name ?: variableModel.nameOrId())
    } else {
        val variableName = variablePathData.name ?: variableModel.nameOrId()

        if (layout != null) {
            getOrCreateVariable(layout.data, variableName, variableModel, resolvedPath)
        }

        ScriptResult.Success((resolvedPath.split(".") + variableName).joinToString(".") { pathPart ->
            when (pathPart.lowercase()) {
                "value" -> "Current"
                "data" -> "DATA"
                else -> sanitizeVariablePart(if (pathPart.first().isDigit()) "_$pathPart" else pathPart)
            }
        })
    }
}

internal fun variableStringContentToScript(
    variableStringContent: List<VariableStringContent>,
    layout: Layout,
    variableStructure: VariableStructure,
    findVar: (String) -> Variable
): String {
    val scriptParts = variableStringContent.map {
        when (it) {
            is StringValue -> toScriptStringLiteral(it.value)
            is VariableRef -> {
                when (val variableScript = variableToScript(it.id, layout, variableStructure, findVar)) {
                    is ScriptResult.Success -> "$variableScript.toString()"
                    is ScriptResult.Failure -> toScriptStringLiteral("$${variableScript.variableName}$")
                }
            }
        }
    }

    return "return ${scriptParts.joinToString(" + ")};"
}

internal fun VariablePath.resolve(variableStructure: VariableStructure, findVariable: (String) -> Variable): String? {
    return when (this) {
        is LiteralPath -> this.path
        is VariableRefPath -> {
            val parentVarPathData = variableStructure.structure[this.variableId] ?: return null
            val parentVarPath =
                parentVarPathData.path.resolve(variableStructure, findVariable)?.takeIf { it.isNotBlank() }
                    ?: return null

            val parentVar = findVariable(this.variableId)
            val parentVarName = parentVarPathData.name ?: parentVar.nameOrId()

            when (parentVar.dataType) {
                DataTypeModel.Array -> "$parentVarPath.$parentVarName.Value"
                DataTypeModel.SubTree -> "$parentVarPath.$parentVarName"
                else -> error("Variable '${this.variableId}' of type ${parentVar.dataType} is used in path. Only Array and Subtree can be referenced.")
            }
        }
    }
}

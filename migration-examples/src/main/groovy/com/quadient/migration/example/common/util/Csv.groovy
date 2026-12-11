package com.quadient.migration.example.common.util

import com.quadient.migration.api.dto.migrationmodel.BaseTemplateLocation
import com.quadient.migration.api.dto.migrationmodel.BaseTemplateRef
import com.quadient.migration.api.dto.migrationmodel.LiteralBaseTemplatePath
import com.quadient.migration.api.dto.migrationmodel.Tab
import com.quadient.migration.api.dto.migrationmodel.Tabs
import com.quadient.migration.shared.Color
import com.quadient.migration.shared.IcmPath
import com.quadient.migration.shared.LineSpacing
import com.quadient.migration.shared.Size
import kotlin.time.Instant
import kotlin.uuid.Uuid

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.Path

static String serialize(Object obj) {
    return serialize(obj, null)
}

static List<String> split(String line) {
    if (line == null) return []
    if (line.empty) return [""]

    List<String> columns = []
    int i = 0
    def inQuotes = false
    def inQuotedField = false
    def currentField = new StringBuilder()

    while (i < line.length()) {
        def c = line.charAt(i) as Character
        def next = i < line.length() - 1 ? line.charAt(i + 1) : null

        if (inQuotes) {
            // Escaped quote by another quote as specified by RFC4180
            if (c == '"' && next == '"') {
                currentField << '"'
                i++ // Increment to skip the next quote
            } else if (c == '"') {
                // End of quoted field
                inQuotes = false
            } else {
                currentField << c
            }
        } else {
            // Field boundary
            if (c == ",") {
                inQuotedField = false
                columns.add(currentField.toString())
                currentField.setLength(0)
            } else if (currentField.length() == 0 && c == '"' && !inQuotedField) {
                // Start of a quoted field
                inQuotes = true
                inQuotedField = true
            } else {
                currentField << c
            }
        }

        i++
    }

    columns.add(currentField.toString())

    return columns
}

// The BOM makes Excel open the file as UTF-8 instead of the system code page.
static void withCsvWriter(File file, Closure body) {
    file.withWriter(StandardCharsets.UTF_8.name()) { writer ->
        writer.write("\uFEFF")
        body(writer)
    }
}

static void withCsvWriter(Path path, Closure body) {
    withCsvWriter(path.toFile(), body)
}

// Accepts UTF-8 with or without BOM, and falls back to Windows-1252 for files saved by Excel as plain "CSV".
static List<String> readCsvLines(File file) {
    return decode(file.bytes).readLines()
}

static List<String> readCsvLines(Path path) {
    return readCsvLines(path.toFile())
}

static String decode(byte[] bytes) {
    if (bytes.length >= 3 && bytes[0] == (byte) 0xEF && bytes[1] == (byte) 0xBB && bytes[2] == (byte) 0xBF) {
        return new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8)
    }

    try {
        return StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (CharacterCodingException ignored) {
        return new String(bytes, Charset.forName("windows-1252"))
    }
}

static Map<String, String> getCells(String line, List<String> columnNames) {
    if (!line) return new HashMap<String, String>()

    def columns = split(line)
    def values = new HashMap<String, String>()
    for (i in 0..<columnNames.size()) {
        values.put(columnNames[i], columns[i])
    }

    return values
}

static List<String> parseColumnNames(String line) {
    if (!line || line.empty) return []

    // Migration scripts never use semicolons as delimiters or in the column names.
    // Assume that the CSV uses semicolons as delimiters if any semicolon is found in the header line.
    if (line.contains(";")) {
        throw new IllegalArgumentException("Column names should be separated by commas, not semicolons")
    }

    return split(line)
}

static String serialize(Object obj, Size.Unit unitOverride) {
    switch (obj) {
        case null: return ""
        case String: {
            // Doubled quotes are only unescaped inside a quoted field, so a value containing a quote must be quoted too
            if (obj.contains(",") || obj.contains("\"") || obj.contains("\n") || obj.contains("\r")) {
                return "\"" + obj.replace("\"", "\"\"") + "\""
            }
            return obj
        }
        case Uuid: return obj.toString()
        case Instant: return obj.toString()
        case Double: return obj.toString()
        case Integer: return obj.toString()
        case Long: return obj.toString()
        case Color: return obj.toHex()
        case IcmPath: return obj.toString()
        case BaseTemplateRef: return "\$${obj.id}"
        case LiteralBaseTemplatePath: return obj.path
        case Size: return unitOverride != null ? obj.toString(unitOverride) : obj.toString()
        case Tabs: return """{ "tabs": ${serialize(obj.tabs)}; "useOutsideTabs": "${serialize(obj.useOutsideTabs)}" }"""
        case Tab: return """{ "position": ${serialize(obj.position)}; "type": "${serialize(obj.type)}" }"""
        case List: return serialize("[${obj.collect { it instanceof String ? it : serialize(it) }.join("; ")}]".toString())
        case Boolean: if (obj == true) {
            return "true"
        } else {
            return "false"
        }
        case { it.class.isEnum() }: return obj.toString()
        case LineSpacing: {
            def value = switch (obj) {
                case LineSpacing.MultipleOf -> serialize(obj.value)
                case LineSpacing.Additional -> serialize(obj.size)
                case LineSpacing.AtLeast -> serialize(obj.size)
                case LineSpacing.Exact -> serialize(obj.size)
                case LineSpacing.ExactFromPrevious -> serialize(obj.size)
                case LineSpacing.ExactFromPreviousWithAdjust -> serialize(obj.size)
                case LineSpacing.ExactFromPreviousWithAdjustLegacy -> serialize(obj.size)
                default -> throw new IllegalStateException("Unexpected LineSpacing value ${obj.toString()}")
            }
            return "${obj.class.simpleName},${value}"
        }
        default: throw new RuntimeException("Unexpected type for value ${obj.toString()}")
    }
}

static <T> T deserialize(String value, Class<T> cls) {
    if (value == null || value == "") {
        return null
    }

    switch (cls) {
        case String: {
            def trimmed = value.trim()
            return (trimmed.isEmpty() ? null : trimmed) as T
        }
        case IcmPath: return IcmPath.from(value) as T
        case Integer:
        case int:
            return value.trim().toInteger() as T
        case Color: return Color.fromHex(value) as T
        case Size: return Size.fromString(value) as T
        case BaseTemplateLocation: {
            if (value.startsWith("@") || value.startsWith("\$")) return new BaseTemplateRef(value.substring(1)) as T
            return new LiteralBaseTemplatePath(value) as T
        }
        case Boolean:
        case boolean:
            if (value.toLowerCase() == "true") {
                return true as T
            } else if (value.toLowerCase() == "false") {
                return false as T
            } else {
                throw new RuntimeException("Invalid boolean value ${value}")
            }
        case { it.isEnum() }: {
            def enumValue = cls.find { it.toString().equalsIgnoreCase(value) }
            if (enumValue == null) {
                throw new RuntimeException("Invalid enum value ${value} for type ${cls}. Available options: ${cls.values().join(', ')}")
            }
            return enumValue as T
        }

        default: throw new RuntimeException("Unexpected type ${cls} for value ${value}")
    }
}

static String escapeJson(String value) {
    def escaped = value.replaceAll("[\n\r]", " ")
    .replaceAll(",", ";")
    .replace("\"", "\"\"")
    return "\"${escaped}\""
}
package com.quadient.migration.example.docx.parser

import com.quadient.migration.api.Migration
import com.quadient.migration.api.dto.migrationmodel.builder.DocumentObjectBuilder
import com.quadient.migration.api.dto.migrationmodel.builder.ParagraphBuilder
import com.quadient.migration.shared.DocumentObjectType
import groovy.transform.Field
import org.apache.poi.xwpf.usermodel.XWPFRun
import org.apache.xmlbeans.XmlCursor
import org.apache.xmlbeans.XmlObject
import org.openxmlformats.schemas.drawingml.x2006.wordprocessingDrawing.CTInline
import org.slf4j.Logger
import org.slf4j.LoggerFactory

import static com.quadient.migration.example.docx.util.DocxUtils.sha256Hex
import static com.quadient.migration.example.docx.util.DocxUtils.styledText

// Inline drawing shapes (a line separating sections, a rectangle) have no counterpart inside paragraph text in the
// model. Each keeps its place as a skipped block, shared by identical shapes, with the shape markup as origin content.

@Field static Logger log = LoggerFactory.getLogger(this.class.name)
@Field static final String WP_NS = "http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
@Field static final String WPS_URI = "http://schemas.microsoft.com/office/word/2010/wordprocessingShape"

static List<CTInline> inlineShapes(XWPFRun run) {
    XmlObject[] found = run.CTR.selectPath("declare namespace wp='${WP_NS}' .//wp:inline")
    return found.collect { XmlObject o -> o instanceof CTInline ? o as CTInline : CTInline.Factory.parse(o.xmlText()) }
            .findAll { it.graphic?.graphicData?.uri == WPS_URI && !it.xmlText().contains("txbxContent") }
}

static void addInlineShape(Migration migration, CTInline inline, String fileName, String styleId,
                           List<ParagraphBuilder.TextBuilder> textBuilders) {
    String shapeXml = shapeMarkup(inline)
    def geometryMatch = shapeXml =~ /prstGeom[^>]*prst="([^"]+)"/
    String geometry = geometryMatch.find() ? geometryMatch.group(1) : "shape"
    String id = "${fileName}_shape_${sha256Hex(shapeXml + "|" + inline.extent?.cx + "x" + inline.extent?.cy).take(12)}"
    if (migration.documentObjectRepository.find(id) == null) {
        migration.documentObjectRepository.upsert(new DocumentObjectBuilder(id, DocumentObjectType.Block)
                .name(inline.docPr?.name ?: "Shape ${geometry}")
                .internal(true)
                .originLocations([fileName])
                .originContent(shapeXml)
                .skip("[${geometry.capitalize()}]", "Unsupported inline shape: ${geometry}")
                .build())
    }
    textBuilders.add(styledText(styleId).documentObjectRef(id))
    log.warn "  Warning: Unsupported inline shape kept as a skipped block '${id}': ${geometry}"
}

private static String shapeMarkup(CTInline inline) {
    XmlCursor cursor = inline.graphic.graphicData.newCursor()
    try {
        return cursor.toFirstChild() ? cursor.xmlText() : inline.graphic.graphicData.xmlText()
    } finally {
        cursor.dispose()
    }
}

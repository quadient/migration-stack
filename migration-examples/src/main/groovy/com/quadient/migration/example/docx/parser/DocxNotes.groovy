package com.quadient.migration.example.docx.parser

import com.quadient.migration.api.dto.migrationmodel.builder.DocumentObjectBuilder
import groovy.transform.Field
import org.apache.poi.xwpf.usermodel.XWPFAbstractFootnoteEndnote
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STFtnEdn
import org.slf4j.Logger
import org.slf4j.LoggerFactory

@Field static Logger log = LoggerFactory.getLogger(this.class.name)

// Footnotes and endnotes have no counterpart in the migration model yet, so their text is kept as translation issues
// of the template instead of disappearing silently.
static void recordUntranslatedNotes(XWPFDocument doc, DocumentObjectBuilder templateBuilder, String fileName) {
    record(doc.footnotes, "docx:footnote", "Footnote is not translated", templateBuilder, fileName)
    record(doc.endnotes, "docx:endnote", "Endnote is not translated", templateBuilder, fileName)
}

private static void record(List<? extends XWPFAbstractFootnoteEndnote> notes, String kind, String message,
                           DocumentObjectBuilder templateBuilder, String fileName) {
    notes.findAll { isAuthored(it) }.each { note ->
        String text = note.paragraphs*.text.join("\n").trim()
        if (text) {
            templateBuilder.addTranslationIssue(kind, message, text)
            log.warn("${fileName}: ${message}: ${text.take(80)}")
        }
    }
}

// Separator and continuation notes are layout scaffolding that Word adds to every document.
private static boolean isAuthored(XWPFAbstractFootnoteEndnote note) {
    def type = note.CTFtnEdn.type
    return type == null || type == STFtnEdn.NORMAL
}

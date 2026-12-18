//! ---
//! displayName: DOCX Source Content
//! category: Report
//! target: gradle
//! description: Extracts the visible text and table and image counts of every input DOCX file, independently of the parser, into a source content JSON used by the Content Coverage Report.
//! sourceFormat: DOCX
//! ---
package com.quadient.migration.example.docx.report

import com.quadient.migration.example.common.util.PathUtil
import groovy.json.JsonOutput
import groovy.transform.Field
import org.slf4j.Logger
import org.slf4j.LoggerFactory

import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamReader
import java.nio.file.Path
import java.util.zip.ZipFile

import static com.quadient.migration.example.common.util.InitMigration.initMigration

// Deliberately naive and independent of the parser, so that it does not share the parser's blind spots.
// Everything it extracts and the parser does not translate shows up as missing in the Content Coverage Report;
// what turns out to be noise is excluded here, each with a reason.

@Field static Logger log = LoggerFactory.getLogger(this.class.name)
@Field static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
@Field static final String MC = "http://schemas.openxmlformats.org/markup-compatibility/2006"
@Field static final String A = "http://schemas.openxmlformats.org/drawingml/2006/main"

def migration = initMigration(this.binding)
def inputDir = new File(migration.projectConfig.inputDataPath)
Path dstFile = PathUtil.dataDirPath(this.binding, "report", "${migration.projectConfig.name}-source-content.json")

def files = []
inputDir.eachFileRecurse { File file ->
    if (file.isFile() && file.name.endsWith(".docx") && !file.name.startsWith('~$')) {
        files.add(extract(file, inputDir.toPath().relativize(file.toPath()).toString()))
    }
}

dstFile.toFile().createParentDirectories()
dstFile.toFile().setText(JsonOutput.prettyPrint(JsonOutput.toJson([files: files])), "UTF-8")
log.info("Source content of ${files.size()} files written to ${dstFile}")

static Map extract(File file, String originLocation) {
    List<String> texts = []
    Map<String, Integer> counts = [table: 0, image: 0]

    new ZipFile(file).withCloseable { zip ->
        zip.entries().findAll { isContentPart(it.name) }.sort { it.name }.each { entry ->
            zip.getInputStream(entry).withCloseable { extractPart(XMLInputFactory.newFactory().createXMLStreamReader(it), texts, counts) }
        }
    }

    return [file: originLocation, texts: texts, counts: counts]
}

static boolean isContentPart(String name) {
    return name ==~ /word\/(document|header\d*|footer\d*|footnotes|endnotes)\.xml/
}

static void extractPart(XMLStreamReader reader, List<String> texts, Map<String, Integer> counts) {
    def paragraph = new StringBuilder()
    List<OpenField> fields = []
    int fallbackDepth = 0
    boolean inText = false
    boolean inInstruction = false

    while (reader.hasNext()) {
        int event = reader.next()
        if (event == XMLStreamConstants.START_ELEMENT) {
            String ns = reader.namespaceURI
            String name = reader.localName
            // Noise: mc:Fallback repeats the content of mc:Choice for older consumers.
            if (ns == MC && name == "Fallback" || fallbackDepth > 0) {
                fallbackDepth++
                continue
            }
            if (ns != W && !(ns == A && name == "blip")) continue
            switch (name) {
                case "t" -> inText = true
                case "instrText" -> inInstruction = true
                case "tab", "br" -> paragraph.append(' ')
                case "tbl" -> counts.merge("table", 1, Integer::sum)
                case "blip" -> counts.merge("image", 1, Integer::sum)
                case "fldSimple" -> fields.add(new OpenField(instruction: new StringBuilder(reader.getAttributeValue(W, "instr") ?: ""), inResult: true))
                case "fldChar" -> {
                    String type = reader.getAttributeValue(W, "fldCharType")
                    if (type == "begin") fields.add(new OpenField())
                    if (type == "separate" && fields) fields.last().inResult = true
                    if (type == "end" && fields) fields.removeLast()
                }
            }
        } else if (event == XMLStreamConstants.END_ELEMENT) {
            if (fallbackDepth > 0) {
                fallbackDepth--
                continue
            }
            if (reader.namespaceURI != W) continue
            switch (reader.localName) {
                case "t" -> inText = false
                case "instrText" -> inInstruction = false
                case "fldSimple" -> { if (fields) fields.removeLast() }
                case "p" -> {
                    def text = paragraph.toString().trim()
                    if (!text.isEmpty()) texts.add(text)
                    paragraph.setLength(0)
                }
            }
        } else if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA) {
            if (inInstruction && fields) {
                fields.last().instruction.append(reader.text)
            } else if (inText && !fields.any { it.isRenderTimeResult() }) {
                paragraph.append(reader.text)
            }
        }
    }
}

class OpenField {
    // Noise: the cached result of these fields is computed when the document is rendered, not authored text.
    static final Set<String> RENDER_TIME = ["PAGE", "NUMPAGES", "SECTIONPAGES", "DATE", "TIME", "PRINTDATE", "SAVEDATE", "CREATEDATE"] as Set

    StringBuilder instruction = new StringBuilder()
    boolean inResult = false

    boolean isRenderTimeResult() {
        def keyword = instruction.toString().trim().split(/\s+/)[0].toUpperCase()
        return inResult && keyword in RENDER_TIME
    }
}

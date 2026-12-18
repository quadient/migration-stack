//! ---
//! displayName: Content Coverage Report
//! category: Report
//! target: gradle
//! description: Compares the text and content counts of each source file with the migration model created from it and reports missing content. Reads a source content JSON produced by a format-specific extractor.
//! ---
package com.quadient.migration.example.common.report

import com.quadient.migration.api.Migration
import com.quadient.migration.api.dto.migrationmodel.DocumentObject
import com.quadient.migration.example.common.util.ContentCoverage
import com.quadient.migration.example.common.util.Csv
import com.quadient.migration.example.common.util.PathUtil
import com.quadient.migration.service.ContentSummary
import groovy.json.JsonSlurper
import groovy.transform.Field
import org.slf4j.Logger
import org.slf4j.LoggerFactory

import java.nio.file.Path
import java.nio.file.Paths

import static com.quadient.migration.example.common.util.InitMigration.initMigration
import static com.quadient.migration.example.common.util.ScriptArgs.getValueOfArg

@Field static Logger log = LoggerFactory.getLogger(this.class.name)
@Field Migration migration = initMigration(this.binding)

def projectName = migration.projectConfig.name
Path sourcePath = getValueOfArg("--source-content", args as List<String>)
        .map { Paths.get(it) }
        .orElse(PathUtil.dataDirPath(binding, "report", "${projectName}-source-content.json"))
def reportPath = PathUtil.dataDirPath(binding, "report", "${projectName}-content-coverage.csv")
def missingPath = PathUtil.dataDirPath(binding, "report", "${projectName}-content-coverage-missing.csv")

def source = new JsonSlurper().parse(sourcePath.toFile())
List<DocumentObject> candidates = migration.documentObjectRepository.listAll().findAll { it.internal != true }
Map<String, List<DocumentObject>> matchedByFile = source.files.collectEntries { entry ->
    [(entry.file as String): candidates.findAll { it.originLocations.contains(entry.file) }]
}
// Objects that are roots of other source files are counted as references only, not walked into.
Map<String, Set<String>> rootsByFile = matchedByFile.collectEntries { file, matched ->
    [(file): rootSummaries(migration, matched, [] as Set).keySet()]
}

reportPath.toFile().createParentDirectories()
List<List<Object>> missingRows = []
Csv.withCsvWriter(reportPath) { writer ->
    writer.writeLine("file,rootObjects,sourceWords,translatedPct,tracedPct,missingPct,missingWords,extraWords,counts,topMissing")

    for (entry in source.files) {
        String file = entry.file
        List<String> texts = (entry.texts ?: []) as List<String>
        Map<String, Integer> sourceCounts = (entry.counts ?: [:]) as Map<String, Integer>

        def matched = matchedByFile[file]
        def otherFileRoots = rootsByFile.findAll { it.key != file }.values().flatten().toSet() - matched*.id
        def summaries = rootSummaries(migration, matched, otherFileRoots as Set<String>)
        def result = ContentCoverage.compare(texts, summaries.values().collectMany { it.texts })
        def counts = ContentCoverage.compareCounts(sourceCounts, ContentCoverage.mergeCounts(summaries.values()))
        def missing = result.missingPhrases.sort { -ContentCoverage.words(it).size() }
        missing.each { missingRows.add([file, ContentCoverage.words(it).size(), it]) }

        writer.writeLine([
                Csv.serialize(file),
                Csv.serialize(summaries.keySet().join(";")),
                result.sourceWords,
                result.percent(result.translatedWords),
                result.percent(result.tracedWords),
                result.percent(result.missingWords),
                result.missingWords,
                result.extraWords,
                Csv.serialize(counts),
                Csv.serialize(missing.take(5).join(" | ")),
        ].join(","))

        if (summaries.isEmpty()) {
            log.warn("${file}: no document object has this origin location")
        } else if (result.sourceWords == 0) {
            log.info("${file}: no source words; counts ${counts}")
        } else {
            log.info("${file}: ${result.percent(result.translatedWords)}% translated, ${result.percent(result.tracedWords)}% traced, ${result.missingWords} words missing; counts ${counts}")
        }
    }
}

Csv.withCsvWriter(missingPath) { writer ->
    writer.writeLine("file,words,phrase")
    missingRows.each { row -> writer.writeLine("${Csv.serialize(row[0])},${row[1]},${Csv.serialize(row[2])}") }
}

log.info("Content coverage report written to ${reportPath} and ${missingPath}")

static Map<String, ContentSummary> rootSummaries(Migration migration, List<DocumentObject> matched, Set<String> excludedObjectIds) {
    Map<String, ContentSummary> summaries = matched.collectEntries {
        [(it.id): migration.contentCollector.collect(it, true, excludedObjectIds)]
    }
    return summaries.findAll { id, summary ->
        !summaries.any { otherId, other -> otherId != id && other.objectIds.contains(id) }
    }
}

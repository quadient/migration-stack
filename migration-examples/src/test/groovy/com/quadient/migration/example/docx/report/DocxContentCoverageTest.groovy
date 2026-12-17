package com.quadient.migration.example.docx.report

import com.quadient.migration.api.Migration
import com.quadient.migration.api.repository.Repository
import com.quadient.migration.example.common.util.ContentCoverage
import com.quadient.migration.example.docx.parser.DocxTemplateParser
import com.quadient.migration.service.ContentCollector
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

import static com.quadient.migration.example.Utils.mockMigration
import static org.mockito.ArgumentMatchers.any
import static org.mockito.ArgumentMatchers.anyString
import static org.mockito.Mockito.doAnswer
import static org.mockito.Mockito.when

class DocxContentCoverageTest {

    @ParameterizedTest
    @ValueSource(strings = [
            "01_notification_letter.docx",
            "02_terms_and_conditions.docx",
            "03_spousal_assignment.docx",
            "04_invoice_statement.docx",
            "05_regulatory_disclosure.docx",
            "06_certificate.docx",
    ])
    void "parsed sample accounts for its source text"(String sampleName) {
        // given
        File sample = new File(getClass().getResource("/exampleResources/docx/${sampleName}").toURI())
        def migration = mockMigration([docxVariablePatterns: ['\\$\\{\\s*([^}]+?)\\s*}', '<<\\s*([^>]+?)\\s*>>']])
        when(migration.projectConfig.inputDataPath).thenReturn(sample.parent)
        def stores = inMemoryRepositories(migration)

        // when
        DocxTemplateParser.parseDocxFile(migration, sample)
        def collector = new ContentCollector(migration.documentObjectRepository, migration.imageRepository,
                migration.attachmentRepository, migration.displayRuleRepository, migration.variableRepository)
        def template = stores.documentObjects[sampleName.replace(".docx", "")]
        def summary = collector.collect(template)
        def source = DocxSourceContent.extract(sample, sampleName)
        def result = ContentCoverage.compare(source.texts as List<String>, summary.texts)

        // then
        println("${sampleName}: ${result.sourceWords} words, ${result.percent(result.translatedWords)}% translated, " +
                "${result.percent(result.tracedWords)}% traced, missing ${result.missingPhrases}; " +
                "counts ${ContentCoverage.compareCounts(source.counts as Map<String, Integer>, summary.counts)}")
        assert result.sourceWords > 0
        assert result.missingWords == 0
    }

    static Map<String, Map<String, Object>> inMemoryRepositories(Migration migration) {
        def stores = [documentObjects: [:], images: [:], attachments: [:], displayRules: [:], variables: [:]]
        inMemory(migration.documentObjectRepository, stores.documentObjects)
        inMemory(migration.imageRepository, stores.images)
        inMemory(migration.attachmentRepository, stores.attachments)
        inMemory(migration.displayRuleRepository, stores.displayRules)
        inMemory(migration.variableRepository, stores.variables)
        return stores
    }

    static void inMemory(Repository repository, Map<String, Object> store) {
        doAnswer { invocation -> store[invocation.arguments[0].id] = invocation.arguments[0]; null }.when(repository).upsert(any())
        when(repository.find(anyString())).thenAnswer { invocation -> store[invocation.arguments[0]] }
    }
}

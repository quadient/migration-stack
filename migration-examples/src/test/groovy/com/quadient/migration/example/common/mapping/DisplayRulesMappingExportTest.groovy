package com.quadient.migration.example.common.mapping

import com.quadient.migration.api.dto.migrationmodel.BaseTemplateRef
import com.quadient.migration.api.dto.migrationmodel.CustomFieldMap
import com.quadient.migration.api.dto.migrationmodel.DisplayRule
import com.quadient.migration.api.dto.migrationmodel.DisplayRuleRef
import com.quadient.migration.api.dto.migrationmodel.LiteralBaseTemplatePath
import com.quadient.migration.api.dto.migrationmodel.VariableStructureRef
import com.quadient.migration.api.dto.migrationmodel.builder.DocumentObjectBuilder
import com.quadient.migration.data.Active
import com.quadient.migration.example.Utils
import com.quadient.migration.shared.DocumentObjectType
import com.quadient.migration.shared.SkipOptions
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

import java.nio.file.Path
import java.nio.file.Paths

import static org.mockito.ArgumentMatchers.any
import static org.mockito.Mockito.when

class DisplayRulesMappingExportTest {
    @TempDir
    File dir

    @Test
    void allPossibleFields() {
        Path mappingFile = Paths.get(dir.path, "testProject.csv")
        def migration = Utils.mockMigration()

        when(migration.displayRuleRepository.listAll()).thenReturn([
            new DisplayRule("empty", null, [], new CustomFieldMap([:]), null, null, null, null, true, [], null, null, null, null),
            new DisplayRule("full", "full", ["foo", "bar"], new CustomFieldMap([:]), null, null, null, new DisplayRuleRef("targetId1"), false, [], null, "targetFolder1", new LiteralBaseTemplatePath("baseTemplate1"), new VariableStructureRef("varStruct1"), new SkipOptions(true, "placeholder1", "reason1")),
            new DisplayRule("with-variable-structure", "with-var-struct", [], new CustomFieldMap([:]), null, null, null, null, true, [], null, null, null, new VariableStructureRef("varStruct2")),
            new DisplayRule("overridden empty", null, [], new CustomFieldMap([:]), null, null, null, null, true, [], null, null, null, null),
            new DisplayRule("overridden full", "full", ["foo", "bar"], new CustomFieldMap(["originalName": "originalFull"]), null, null, null, new DisplayRuleRef("targetId2"), false, [], null, "targetFolder2", new BaseTemplateRef("baseTemplate2"), null),
        ])

        when(migration.statusTrackingRepository.findLastEventRelevantToOutput(any(), any(), any())).thenReturn(new Active())

        DisplayRulesExport.run(migration, mappingFile.toFile())

        def expected = """\
            id,name,internal,baseTemplate,targetFolder,targetId,variableStructureRef,status,skip,skipPlaceholder,skipReason,originalName (read-only),originLocations (read-only),definition (read-only)
            empty,,true,,,,,Active,false,,,,[],
            full,full,false,baseTemplate1,targetFolder1,targetId1,varStruct1,Active,true,placeholder1,reason1,,[foo; bar],
            with-variable-structure,with-var-struct,true,,,,varStruct2,Active,false,,,,[],
            overridden empty,,true,,,,,Active,false,,,,[],
            overridden full,full,false,\$baseTemplate2,targetFolder2,targetId2,,Active,false,,,originalFull,[foo; bar],
            """.stripIndent()
        Assertions.assertEquals(expected, mappingFile.toFile().text.replaceAll("\\r\\n|\\r", "\n"))
    }

    @Test
    void exportsOnlyDisplayRulesReferencedBySelectedDocumentObjects() {
        Path mappingFile = Paths.get(dir.path, "testProject.csv")
        def migration = Utils.mockMigration()

        def referencedRule = new DisplayRule("referenced", null, [], new CustomFieldMap([:]), null, null, null, null, true, [], null, null, null, null)
        def unselectedRule = new DisplayRule("unselected", null, [], new CustomFieldMap([:]), null, null, null, null, true, [], null, null, null, null)
        def selectedDocObject = new DocumentObjectBuilder("doc1", DocumentObjectType.Block).build()

        when(migration.projectConfig.getDocumentObjectsToProcess()).thenReturn(["doc1"])
        when(migration.documentObjectRepository.listIds(["doc1"])).thenReturn([selectedDocObject])
        when(migration.referenceCollector.collectAllObjects(selectedDocObject)).thenReturn([referencedRule] as Set)
        when(migration.displayRuleRepository.listAll()).thenReturn([referencedRule, unselectedRule])

        when(migration.statusTrackingRepository.findLastEventRelevantToOutput(any(), any(), any())).thenReturn(new Active())

        DisplayRulesExport.run(migration, mappingFile.toFile())

        def expected = """\
            id,name,internal,baseTemplate,targetFolder,targetId,variableStructureRef,status,skip,skipPlaceholder,skipReason,originalName (read-only),originLocations (read-only),definition (read-only)
            referenced,,true,,,,,Active,false,,,,[],
            """.stripIndent()
        Assertions.assertEquals(expected, mappingFile.toFile().text.replaceAll("\\r\\n|\\r", "\n"))
    }
}

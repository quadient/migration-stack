//! ---
//! displayName: Import Display Rules
//! category: Mapping
//! description: Imports display rule details from CSV files into the migration project, applying any updates made to the columns during editing.
//! ---
package com.quadient.migration.example.common.mapping

import com.quadient.migration.api.Migration
import com.quadient.migration.api.dto.migrationmodel.BaseTemplateLocation
import com.quadient.migration.api.dto.migrationmodel.MappingItem
import com.quadient.migration.example.common.util.Csv
import com.quadient.migration.example.common.util.Mapping
import com.quadient.migration.service.deploy.utility.ResourceType
import com.quadient.migration.shared.SkipOptions

import groovy.transform.Field
import org.slf4j.Logger
import org.slf4j.LoggerFactory

import static com.quadient.migration.example.common.util.InitMigration.initMigration

@Field static Logger log = LoggerFactory.getLogger(this.class.name)

def migration = initMigration(this.binding)

def displayRulePath = Mapping.csvPath(binding, migration.projectConfig.name, migration.projectConfig.subProjectId, "display-rules")

run(migration, displayRulePath.toFile())

static void run(Migration migration, File file) {
    def deploymentId = UUID.randomUUID().toString()
    def now = new Date().getTime()
    def output = migration.projectConfig.inspireOutput

    def lines = Csv.readCsvLines(file)
    def columnNames = Csv.parseColumnNames(lines.removeFirst()).collect { Mapping.normalizeHeader(it) }
    def total = lines.size()

    def mappings = new HashMap<String, MappingItem>()
    for (line in lines) {
        def values = Csv.getCells(line, columnNames)
        def id = values.get("id")

        def existingRule = migration.displayRuleRepository.find(id)
        if (existingRule == null) {
            throw new Exception("DisplayRule with id ${id} not found")
        }
        def existingMapping = migration.mappingRepository.getDisplayRuleMapping(id)

        def status = migration.statusTrackingRepository.findLastEventRelevantToOutput(existingRule.id,
            ResourceType.DisplayRule,
            migration.projectConfig.inspireOutput)

        def newName = Csv.deserialize(values.get("name"), String.class)
        existingMapping.name = newName

        def newInternal = Csv.deserialize(values.get("internal"), boolean)
        existingMapping.internal = newInternal

        def newBaseTemplate = Csv.deserialize(values.get("baseTemplate"), BaseTemplateLocation.class)
        existingMapping.baseTemplate = newBaseTemplate

        def newTargetFolder = Csv.deserialize(values.get("targetFolder"), String.class)
        existingMapping.targetFolder = newTargetFolder

        def newTargetId = Csv.deserialize(values.get("targetId"), String.class)
        existingMapping.targetId = newTargetId

        def newVariableStructureId = Csv.deserialize(values.get("variableStructureRef"), String.class)
        existingMapping.variableStructureRef = newVariableStructureId

        def csvStatus = values.get("status")
        if ((csvStatus == null || csvStatus == "") && status == null) {
            migration.statusTrackingRepository.active(existingRule.id, ResourceType.DisplayRule, [reason: "Manual"])
        } else if (csvStatus == "Active" && status?.class?.simpleName != "Active") {
            migration.statusTrackingRepository.active(existingRule.id, ResourceType.DisplayRule, [reason: "Manual"])
        } else if (csvStatus == "Deployed" && status?.class?.simpleName != "Deployed") {
            migration.statusTrackingRepository.deployed(existingRule.id, deploymentId, now, ResourceType.DisplayRule, null, output, [reason: "Manual"])
        }

        boolean newSkip = Csv.deserialize(values.get("skip"), boolean)
        def newSkipReason = Csv.deserialize(values.get("skipReason"), String.class)
        def newSkipPlaceholder = Csv.deserialize(values.get("skipPlaceholder"), String.class)
        existingMapping.skip = new SkipOptions(newSkip, newSkipPlaceholder, newSkipReason)

        mappings[id] = existingMapping
        if (total > 1000 && mappings.size() % 1000 == 0) {
            log.info "Processed ${mappings.size()}/${total} mappings"
        }
    }

    Mapping.upsertBatched(migration.mappingRepository, mappings, "display rule mappings", log)
    migration.mappingRepository.applyAllDisplayRuleMappings()
}

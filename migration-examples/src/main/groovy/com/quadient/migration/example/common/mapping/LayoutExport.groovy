//! ---
//! displayName: Export Layout
//! category: Mapping
//! description: Export areas assigned to the appropriate pages and templates. Allows user to modify interactive flow name and area name, the content placement of base template areas and which standard areas provide base template content
//! ---
package com.quadient.migration.example.common.mapping

import com.quadient.migration.api.Migration
import com.quadient.migration.api.dto.migrationmodel.*
import com.quadient.migration.api.dto.migrationmodel.builder.DocumentObjectFilterBuilder
import com.quadient.migration.example.common.util.Csv
import com.quadient.migration.example.common.util.Mapping
import com.quadient.migration.shared.BaseTemplateArea
import com.quadient.migration.shared.BaseTemplatePage
import com.quadient.migration.shared.DocumentObjectType
import groovy.transform.Field

import java.nio.file.Path

import static com.quadient.migration.example.common.util.InitMigration.initMigration

@Field Migration migration = initMigration(this.binding)

def areasFile = Mapping.csvPath(binding, migration.projectConfig.name, migration.projectConfig.subProjectId, "layout")

run(migration, areasFile)

static void run(Migration migration, Path path) {
    def areasFile = path.toFile()

    areasFile.createParentDirectories()

    List<DocumentObject> templatesAndPages = Mapping.collectSelectedOrAll(migration, DocumentObject) {
        migration.documentObjectRepository.list(new DocumentObjectFilterBuilder().types([DocumentObjectType.Page, DocumentObjectType.Template]).build())
    }.findAll { it.type == DocumentObjectType.Page || it.type == DocumentObjectType.Template }
    def templates = templatesAndPages.findAll { it.type == DocumentObjectType.Template }
    def pages = templatesAndPages.findAll { it.type == DocumentObjectType.Page }
    def pageIds = pages.collect { it.id }
    def usedPageIds = new ArrayList<String>()

    Csv.withCsvWriter(areasFile) { writer ->
        def headers = [
            Mapping.displayHeader("templateId", false),
            Mapping.displayHeader("templateName", false),
            Mapping.displayHeader("pageId", false),
            Mapping.displayHeader("pageName", false),
            Mapping.displayHeader("type", false),
            Mapping.displayHeader("baseTemplateTargetId", false),
            Mapping.displayHeader("interactiveFlowName", false),
            Mapping.displayHeader("areaName", false),
            Mapping.displayHeader("flowToNextPage", false),
            Mapping.displayHeader("dynamicHeight", false),
            Mapping.displayHeader("contentPlacement", false),
            Mapping.displayHeader("baseContentOrder", false),
            Mapping.displayHeader("areaIndex", false),
            Mapping.displayHeader("x", false),
            Mapping.displayHeader("y", false),
            Mapping.displayHeader("width", false),
            Mapping.displayHeader("height", false),
            Mapping.displayHeader("pageWidth", false),
            Mapping.displayHeader("pageHeight", false),
            Mapping.displayHeader("contentPreview", true),
        ]
        writer.writeLine(headers.join(","))
        templates.each { template ->
            def templatePageRefs = template.content.findAll { it instanceof DocumentObjectRef && pageIds.contains(it.id) }
            templatePageRefs.each { templatePageRef ->
                def pageId = (templatePageRef as DocumentObjectRef).id
                def page = pages.find { it.id == pageId }

                usedPageIds.add(pageId)
                def areas = page.content.findAll { it instanceof Area } as List<Area>
                areas.eachWithIndex { area, idx ->
                    writer.writeLine(buildArea(migration, idx, area, page, template))
                }
            }

            def directAreas = template.content.findAll { it instanceof Area } as List<Area>
            directAreas.eachWithIndex { area, idx ->
                writer.writeLine(buildArea(migration, idx, area, null, template))
            }
        }

        if (usedPageIds.size() != pageIds.size()) {
            def unusedPageIds = pageIds.findAll { !usedPageIds.contains(it) }

            unusedPageIds.each { unusedPageId ->
                def page = pages.find { it.id == unusedPageId }

                def areas = page.content.findAll { it instanceof Area } as List<Area>
                areas.eachWithIndex { area, idx -> writer.writeLine(buildArea(migration, idx, area, page, null)) }
            }
        }

        def baseTemplates = migration.baseTemplateRepository.listAll() ?: []
        baseTemplates.each { baseTemplate ->
            baseTemplate.pages.eachWithIndex { page, pageIdx ->
                def pageId = "page-${pageIdx + 1}"
                page.areas.eachWithIndex { area, areaIdx ->
                    writer.writeLine(buildBaseTemplateArea(baseTemplate, pageId, page, area, areaIdx))
                }
            }
        }
    }
}

static String buildArea(Migration migration, Number idx, Area area, DocumentObject page, DocumentObject template) {

    def builder = new StringBuilder()
    builder.append(Csv.serialize(template?.id) + ",")
    builder.append(Csv.serialize(template?.name) + ",")
    builder.append(Csv.serialize(page?.id) + ",")
    builder.append(Csv.serialize(page?.name) + ",")
    builder.append("Standard,")
    builder.append(Csv.serialize(page?.baseTemplate ?: template?.baseTemplate) + ",")
    builder.append(Csv.serialize(area.interactiveFlowName) + ",")
    builder.append(Csv.serialize(area.name) + ",")
    builder.append(Csv.serialize(area.flowToNextPage) + ",")
    builder.append(Csv.serialize(area.dynamicHeight) + ",")
    builder.append(Csv.serialize(null) + ",")
    builder.append(Csv.serialize(area.baseContentOrder) + ",")
    builder.append(Csv.serialize(idx) + ",")
    builder.append(Csv.serialize(area.position?.x) + ",")
    builder.append(Csv.serialize(area.position?.y) + ",")
    builder.append(Csv.serialize(area.position?.width) + ",")
    builder.append(Csv.serialize(area.position?.height) + ",")
    def pageOptions = page?.options instanceof PageOptions ? page.options as PageOptions : null
    builder.append(Csv.serialize(pageOptions?.width) + ",")
    builder.append(Csv.serialize(pageOptions?.height) + ",")

    // The preview is read-only and LayoutImport reads the file line by line, so keep it on one line
    def preview = migration.previewProvider.buildDocumentContentListPreview(area.content)
    builder.append(Csv.serialize(preview?.replaceAll(/[\r\n]+/, " ")))

    return builder.toString()
}

static String buildBaseTemplateArea(BaseTemplate baseTemplate, String pageId, BaseTemplatePage page, BaseTemplateArea area, Number idx) {
    def builder = new StringBuilder()
    builder.append(Csv.serialize(baseTemplate.id) + ",")
    builder.append(Csv.serialize(baseTemplate.name) + ",")
    builder.append(Csv.serialize(pageId) + ",")
    builder.append(Csv.serialize(page.name) + ",")
    builder.append("Base,")
    builder.append(Csv.serialize(null) + ",")
    builder.append(Csv.serialize(area.interactiveFlowName) + ",")
    builder.append(Csv.serialize(area.name) + ",")
    builder.append(Csv.serialize(area.flowToNextPage) + ",")
    builder.append(Csv.serialize(area.dynamicHeight) + ",")
    builder.append(Csv.serialize(area.contentPlacement) + ",")
    builder.append(Csv.serialize(null) + ",")
    builder.append(Csv.serialize(idx) + ",")
    builder.append(Csv.serialize(area.position?.x) + ",")
    builder.append(Csv.serialize(area.position?.y) + ",")
    builder.append(Csv.serialize(area.position?.width) + ",")
    builder.append(Csv.serialize(area.position?.height) + ",")
    builder.append(Csv.serialize(page.pageWidth) + ",")
    builder.append(Csv.serialize(page.pageHeight) + ",")

    builder.append(Csv.serialize(null))

    return builder.toString()
}

package com.quadient.migration.example.common.util

import com.quadient.migration.service.deploy.utility.ProgressReportItem
import com.quadient.migration.service.deploy.utility.ReportedBaseTemplate
import com.quadient.migration.service.deploy.utility.ReportedDisplayRule
import com.quadient.migration.service.deploy.utility.ReportedDocObject
import com.quadient.migration.service.deploy.utility.ReportedFile
import com.quadient.migration.service.deploy.utility.ReportedImage
import com.quadient.migration.service.deploy.utility.ProgressReport as Report
import tools.jackson.databind.ObjectMapper

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

static void writeDeploymentReport(Binding binding, Report report, String projectName) {
    def now = LocalDateTime.now()
    def filenameFriendly = now.format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmssSSS"))
    def dstFile  = PathUtil.dataDirPath(binding, "report", "${projectName}-deployment-report-${filenameFriendly}.csv")

    def mapper = new ObjectMapper()
    def file = dstFile.toFile()
    file.createParentDirectories()
    Csv.withCsvWriter(file) { writer ->
        writer.writeLine("id,name,type,document object type,internal,deploy task,last status,next action,last icm path,next icm path,error,warnings,deploy id,deploy timestamp,content")
        for (item in report.items.values()) {
            switch (item) {
                case ReportedDocObject -> {
                    def obj = item.documentObject
                    def content = obj ? Csv.escapeJson(mapper.writeValueAsString(obj.content)) : ""
                    writeRow(writer, item, obj?.name, "DocumentObject", obj?.type, obj?.internal, content)
                }
                case ReportedBaseTemplate -> {
                    def placements = item.baseTemplate.pages.collectMany { it.areas }
                        .collectEntries { [(it.interactiveFlowName): it.contentPlacement.toString()] }
                    def baseContent = item.contents.collect {
                        [flow: it.flowName, contentPlacement: placements[it.flowName], sources: it.sourceIds]
                    }
                    def content = Csv.escapeJson(mapper.writeValueAsString(baseContent))
                    writeRow(writer, item, item.baseTemplate.name, "BaseTemplate", null, null, content)
                }
                case ReportedImage -> writeRow(writer, item, item.image?.name, "Image", null, null, null)
                case ReportedFile -> writeRow(writer, item, item.attachment?.name, "File", null, null, null)
                case ReportedDisplayRule -> {
                    def rule = item.displayRule
                    def content = rule ? Csv.escapeJson(mapper.writeValueAsString(rule.definition)) : ""
                    writeRow(writer, item, rule?.name, "DisplayRule", null, rule?.internal, content)
                }
                default -> ""
            }
        }
    }
}

private static void writeRow(Writer writer, ProgressReportItem item, String name, String type, Object documentObjectType, Boolean internal, String content) {
    writer << Csv.serialize(item.id) + ","
    writer << Csv.serialize(name) + ","
    writer << Csv.serialize(type) + ","
    writer << Csv.serialize(documentObjectType) + ","
    writer << Csv.serialize(internal) + ","
    writer << Csv.serialize(item.deployTasks.join("; ")) + ","
    writer << Csv.serialize(item.lastStatus.class.simpleName) + ","
    writer << Csv.serialize(item.deployKind) + ","
    writer << Csv.serialize(item.previousIcmPath) + ","
    writer << Csv.serialize(item.nextIcmPath) + ","
    writer << Csv.serialize(sanitize(item.errorMessage)) + ","
    writer << Csv.serialize(sanitize(item.lastStatus.warnings.join("; "))) + ","
    writer << Csv.serialize(item.deploymentId) + ","
    writer << Csv.serialize(item.deployTimestamp) + ","
    writer << (content ?: Csv.serialize(""))
    writer << "\n"
}

private static String sanitize(String message) {
    return message?.replaceAll("[\r\n]+", "")?.replaceAll(",", ";")
}

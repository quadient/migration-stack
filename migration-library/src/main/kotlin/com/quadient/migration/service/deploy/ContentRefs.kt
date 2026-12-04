package com.quadient.migration.service.deploy

import com.quadient.migration.api.dto.migrationmodel.BaseTemplateLocation
import com.quadient.migration.api.dto.migrationmodel.Ref
import com.quadient.migration.api.dto.migrationmodel.VariableStructureRef

data class ContentRefs(
    val ownerId: String,
    val refs: Collection<Ref>,
    val baseTemplate: BaseTemplateLocation?,
    val variableStructureRef: VariableStructureRef?,
)

package com.quadient.migration.data

import com.quadient.migration.api.InspireOutput
import com.quadient.migration.shared.IcmPath
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

@Serializable
sealed class StatusEvent() {
    abstract val timestamp: Instant
}

@Serializable
@SerialName("Active")
@OptIn(ExperimentalSerializationApi::class)
class Active(
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    override val timestamp: Instant = Clock.System.now(),
    val data: Map<String, String> = emptyMap()
) : StatusEvent()

@Serializable
@SerialName("Deployed")
class Deployed(
    val deploymentId: Uuid,
    override val timestamp: Instant,
    val output: InspireOutput,
    val icmPath: IcmPath?,
    val data: Map<String, String> = emptyMap(),
    val warnings: List<String> = emptyList(),
) : StatusEvent()

@Serializable
@SerialName("Error")
data class Error(
    val deploymentId: Uuid,
    override val timestamp: Instant,
    val output: InspireOutput,
    val icmPath: IcmPath?,
    val error: String,
    val data: Map<String, String> = emptyMap(),
) : StatusEvent()
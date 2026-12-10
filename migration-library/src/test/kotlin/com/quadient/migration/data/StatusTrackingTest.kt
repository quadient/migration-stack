package com.quadient.migration.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StatusTrackingTest {
    @Test
    fun `active event is always serialized with timestamp`() {
        repeat(10_000) {
            val encoded = Json.encodeToString<StatusEvent>(Active())

            assertTrue(Json.parseToJsonElement(encoded).jsonObject.containsKey("timestamp"), encoded)
        }
    }
}

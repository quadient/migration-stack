package com.quadient.migration.data

import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.time.Clock
import kotlin.time.Instant

class StatusTrackingTest {
    @Test
    fun `active event is serialized with timestamp equal to current time`() {
        val now = Instant.parse("2026-01-01T00:00:00Z")
        mockkObject(Clock.System)
        try {
            every { Clock.System.now() } returns now

            val encoded = Json.encodeToString<StatusEvent>(Active())

            assertEquals("""{"type":"Active","timestamp":"2026-01-01T00:00:00Z"}""", encoded)
        } finally {
            unmockkObject(Clock.System)
        }
    }
}

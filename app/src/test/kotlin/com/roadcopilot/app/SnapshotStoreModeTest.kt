package com.roadcopilot.app

import com.roadcopilot.routing.CoDriverMode
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class SnapshotStoreModeTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun legacySnapshotWithoutModeLoadsAsStandardAndRallyModeRoundTrips() {
        val minimal = """{"routeId":"r-legacy","geometry":[{"lat":38.7,"lon":-9.14},{"lat":38.71,"lon":-9.14}],"steps":[]}"""
        val decoded = json.decodeFromString(SnapshotDto.serializer(), minimal)
        assertEquals(1, decoded.version)
        assertEquals("STANDARD", decoded.coDriverMode)

        val rallyDto = decoded.copy(routeId = "r-rally", coDriverMode = CoDriverMode.RALLY_CO_DRIVER.name)
        val encoded = json.encodeToString(SnapshotDto.serializer(), rallyDto)
        val redecoded = json.decodeFromString(SnapshotDto.serializer(), encoded)
        assertEquals(CoDriverMode.RALLY_CO_DRIVER.name, redecoded.coDriverMode)

        val futureFields = """{"routeId":"r-future","geometry":[{"lat":0.0,"lon":0.0},{"lat":0.0,"lon":0.001}],"steps":[],"coDriverMode":"RALLY_CO_DRIVER","someFutureField":123}"""
        val tolerant = json.decodeFromString(SnapshotDto.serializer(), futureFields)
        assertEquals(CoDriverMode.RALLY_CO_DRIVER.name, tolerant.coDriverMode)
        // Independent from the dirt-road routing flag.
        assertEquals(false, tolerant.rallyMode)
    }
}

package com.roadcopilot.routing

import com.roadcopilot.geo.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class CoDriverModeTest {
    @Test
    fun modeParsingDefaultsToStandardAndRouteKeepsModeIndependentFromDirtRallyFlag() {
        assertEquals(CoDriverMode.STANDARD, CoDriverMode.fromKey(null))
        assertEquals(CoDriverMode.STANDARD, CoDriverMode.fromKey("unknown"))
        assertEquals(CoDriverMode.STANDARD, CoDriverMode.fromKey("standard"))
        assertEquals(CoDriverMode.RALLY_CO_DRIVER, CoDriverMode.fromKey("rally_co_driver"))
        val route = Route(
            providerId = "test", profile = RoutingProfile.CAR,
            geometry = listOf(GeoPoint(38.7, -9.14), GeoPoint(38.71, -9.14)),
            distanceMeters = 100.0, durationSeconds = 10.0, steps = emptyList(),
            rallyMode = false, coDriverMode = CoDriverMode.RALLY_CO_DRIVER,
        )
        assertEquals(CoDriverMode.RALLY_CO_DRIVER, route.coDriverMode)
        assertFalse(route.rallyMode)
        // Copy/reconciliation preserves the selected co-driver mode independently.
        val reconciled = RouteGeometryReconciler.reconcile(route)
        assertEquals(CoDriverMode.RALLY_CO_DRIVER, reconciled.coDriverMode)
        assertFalse(reconciled.rallyMode)
        assertEquals(CoDriverMode.STANDARD, route.copy(coDriverMode = CoDriverMode.STANDARD).coDriverMode)
    }
}

package com.roadcopilot.routing

import com.roadcopilot.geo.GeoPoint

/** Combines consecutive route legs (e.g. through intermediate waypoints) into one navigable route. */
object RouteMerger {
    fun merge(legs: List<Route>): Route {
        require(legs.isNotEmpty()) { "Cannot merge an empty route list" }
        if (legs.size == 1) return legs.single()

        val geometry = ArrayList<GeoPoint>()
        val steps = ArrayList<RouteStep>()
        var distance = 0.0
        var duration = 0.0
        legs.forEachIndexed { legIndex, leg ->
            val offset = distance
            if (leg.geometry.isNotEmpty()) {
                if (geometry.isNotEmpty() && geometry.last() == leg.geometry.first()) {
                    geometry.addAll(leg.geometry.drop(1))
                } else {
                    geometry.addAll(leg.geometry)
                }
            }
            val isLastLeg = legIndex == legs.lastIndex
            leg.steps.forEach { step ->
                // Arrival steps from intermediate legs are not final arrivals; drop them so
                // navigation guidance continues smoothly through the waypoint.
                if (!isLastLeg && step.maneuverType == ManeuverType.ARRIVE) return@forEach
                val start = offset + step.startOffsetMeters.coerceIn(0.0, leg.distanceMeters)
                val end = offset + step.endOffsetMeters.coerceIn(0.0, leg.distanceMeters)
                steps.add(
                    step.copy(
                        index = steps.size,
                        startOffsetMeters = start,
                        endOffsetMeters = end,
                    ),
                )
            }
            distance += leg.distanceMeters
            duration += leg.durationSeconds
        }
        val first = legs.first()
        return first.copy(
            geometry = geometry,
            distanceMeters = distance,
            durationSeconds = duration,
            steps = steps,
        )
    }
}

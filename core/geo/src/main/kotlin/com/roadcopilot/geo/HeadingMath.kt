package com.roadcopilot.geo

/**
 * Shared heading conventions for every vehicle marker:
 *  - geographic bearings are degrees clockwise from true north in [0, 360);
 *  - map camera bearings use the same convention (direction at the top edge of the map);
 *  - marker artwork (top-down bitmaps and the low-poly 3D meshes) points up at 0°, so its fixed
 *    artwork offset is 0°. Keep this in one place so any future artwork can be corrected here.
 */
object HeadingMath {
    const val FULL_TURN_DEGREES = 360.0

    /** Fixed rotation offset of the vehicle artwork relative to screen-up. */
    const val VEHICLE_MARKER_ARTWORK_OFFSET_DEGREES = 0.0

    fun normalize(degrees: Double): Double = GeoMath.normalizeBearing(degrees)

    fun delta(fromDegrees: Double, toDegrees: Double): Double = GeoMath.headingDeltaDegrees(fromDegrees, toDegrees)

    fun interpolate(fromDegrees: Double, toDegrees: Double, fraction: Double): Double =
        GeoMath.interpolateBearingDegrees(fromDegrees, toDegrees, fraction)

    fun unwrap(previousUnwrappedDegrees: Double, newHeadingDegrees: Double): Double =
        GeoMath.unwrapHeading(previousUnwrappedDegrees, newHeadingDegrees)

    /** Screen clockwise rotation of a marker, with map rotation applied once and the artwork offset. */
    fun markerScreenRotationDegrees(
        geographicHeadingDegrees: Double,
        mapBearingDegrees: Double,
        artworkOffsetDegrees: Double = VEHICLE_MARKER_ARTWORK_OFFSET_DEGREES,
    ): Double = GeoMath.screenRotationDegrees(geographicHeadingDegrees, mapBearingDegrees, artworkOffsetDegrees)
}

/**
 * Resolves the heading displayed by the vehicle marker from potentially unreliable sources.
 *
 * GPS course is only trusted while the vehicle is genuinely moving and the heading estimate is
 * confident. At rest or with an unreliable/missing GPS course, the last valid heading is kept and
 * the next route segment direction is used only as a last-resort fallback. A clear real GPS course
 * always wins over the route direction so a car manoeuvring or travelling the opposite way is not
 * forced onto the route heading.
 */
object VehicleHeadingResolver {
    const val MIN_RELIABLE_SPEED_MPS = 1.5
    const val MIN_HEADING_CONFIDENCE = 0.30

    fun isReliableGpsHeading(
        gpsHeadingDegrees: Double?,
        speedMps: Double?,
        headingConfidence: Double? = null,
        deadReckoned: Boolean = false,
        minSpeedMps: Double = MIN_RELIABLE_SPEED_MPS,
        minHeadingConfidence: Double = MIN_HEADING_CONFIDENCE,
    ): Boolean {
        val gps = gpsHeadingDegrees?.takeIf { it.isFinite() } ?: return false
        if (deadReckoned) return false
        val speed = speedMps?.takeIf { it.isFinite() } ?: return false
        if (speed < minSpeedMps) return false
        val confidence = headingConfidence?.takeIf { it.isFinite() } ?: 1.0
        return confidence >= minHeadingConfidence && gps.isFinite()
    }

    fun resolve(
        gpsHeadingDegrees: Double?,
        speedMps: Double?,
        headingConfidence: Double? = null,
        routeHeadingDegrees: Double? = null,
        lastValidHeadingDegrees: Double? = null,
        deadReckoned: Boolean = false,
        minSpeedMps: Double = MIN_RELIABLE_SPEED_MPS,
        minHeadingConfidence: Double = MIN_HEADING_CONFIDENCE,
    ): Double? {
        val gps = gpsHeadingDegrees?.takeIf { it.isFinite() }?.let(GeoMath::normalizeBearing)
        if (isReliableGpsHeading(gps, speedMps, headingConfidence, deadReckoned, minSpeedMps, minHeadingConfidence)) {
            return gps
        }
        lastValidHeadingDegrees?.takeIf { it.isFinite() }?.let { return GeoMath.normalizeBearing(it) }
        routeHeadingDegrees?.takeIf { it.isFinite() }?.let { return GeoMath.normalizeBearing(it) }
        // No speed information at all (e.g. a single preview fix): a finite bearing is better than
        // no orientation. When speed is known to be low the GPS course is intentionally ignored.
        return if (gps != null && speedMps == null) gps else null
    }
}

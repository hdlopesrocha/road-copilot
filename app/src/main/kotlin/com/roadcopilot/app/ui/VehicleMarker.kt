package com.roadcopilot.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.IntState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.roadcopilot.geo.GeoPoint
import com.roadcopilot.geo.HeadingMath
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap

/**
 * Returns a continuously unwrapped, shortest-path-smoothed geographic heading. The target is
 * unwrapped across 359°/0° before animation so the marker never spins the long way around and
 * never flips 180° because of angle wrapping.
 */
@Composable
internal fun rememberSmoothedHeading(targetDegrees: Float?, animationMillis: Int = 420): Float? {
    val normalizedTarget = targetDegrees
        ?.takeIf { it.isFinite() }
        ?.let { HeadingMath.normalize(it.toDouble()).toFloat() }
    val animatable = remember { Animatable(0f) }
    var initialized by remember { mutableStateOf(false) }
    var unwrappedTarget by remember { mutableStateOf<Float?>(null) }
    var lastNormalized by remember { mutableStateOf<Float?>(null) }

    LaunchedEffect(normalizedTarget) {
        val target = normalizedTarget ?: return@LaunchedEffect
        val previousTarget = unwrappedTarget
        val previousNormalized = lastNormalized
        val nextUnwrapped = if (previousTarget == null || previousNormalized == null) {
            target
        } else {
            HeadingMath.unwrap(previousTarget.toDouble(), target.toDouble()).toFloat()
        }
        unwrappedTarget = nextUnwrapped
        lastNormalized = target
        if (!initialized) {
            animatable.snapTo(nextUnwrapped)
            initialized = true
        } else {
            animatable.animateTo(
                targetValue = nextUnwrapped,
                animationSpec = tween(durationMillis = animationMillis, easing = LinearEasing),
            )
        }
    }

    return when {
        !initialized -> normalizedTarget
        else -> HeadingMath.normalize(animatable.value.toDouble()).toFloat()
    }
}

/**
 * Draws the low-poly vehicle marker positioned by MapLibre projection and rotated in screen space.
 * Geographic heading and camera bearing use the same clockwise-from-north convention, so map
 * rotation is applied exactly once via [HeadingMath.markerScreenRotationDegrees].
 */
@Composable
internal fun VehicleMarkerOverlay(
    map: MapLibreMap?,
    point: GeoPoint?,
    headingDegrees: Float,
    vehicleKind: String,
    mapMoveTick: IntState,
    modifier: Modifier = Modifier,
    markerSize: Dp = 112.dp,
) {
    Canvas(modifier) {
        if (mapMoveTick.intValue < 0) return@Canvas
        val target = point ?: return@Canvas
        val markerPx = markerSize.toPx()
        val projected = if (map != null) {
            runCatching {
                val screen = map.projection.toScreenLocation(LatLng(target.latitude, target.longitude))
                Offset(screen.x, screen.y)
            }.getOrNull()
        } else null
        val center = projected ?: Offset(size.width / 2f, size.height / 2f)
        if (center.x < -markerPx || center.y < -markerPx ||
            center.x > size.width + markerPx || center.y > size.height + markerPx
        ) return@Canvas
        val mapBearing = if (map != null) {
            runCatching { map.cameraPosition.bearing }.getOrDefault(0.0)
        } else 0.0
        val rotation = HeadingMath.markerScreenRotationDegrees(
            geographicHeadingDegrees = headingDegrees.toDouble(),
            mapBearingDegrees = mapBearing,
        ).toFloat()
        withTransform({ rotate(degrees = rotation, pivot = center) }) {
            drawVehicle3D(vehicleKind, center, markerPx)
        }
    }
}

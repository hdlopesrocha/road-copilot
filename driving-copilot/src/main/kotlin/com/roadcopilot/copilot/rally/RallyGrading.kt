package com.roadcopilot.copilot.rally

import com.roadcopilot.curve.CurveSegment
import com.roadcopilot.curve.CurveShape
import com.roadcopilot.profile.RallyGradingSystem

/**
 * Deterministic geometry-to-grade mapping. Grading is crew-relative and reflects road severity
 * (radius, heading change, hairpin shape), never speed, gear or arbitrary preferences. The same
 * config is used for every corner on a route.
 */
object RallyGrading {
    // Upper radius bound for grades 1..max-1, ascending (more open/faster).
    private val sixBounds = doubleArrayOf(35.0, 70.0, 110.0, 200.0, 350.0)
    private val nineBounds = doubleArrayOf(20.0, 35.0, 55.0, 85.0, 120.0, 180.0, 280.0, 420.0)

    fun grade(curve: CurveSegment, system: RallyGradingSystem): RallyGrade {
        val bounds = boundsFor(system)
        val radius = curve.minRadiusMeters.takeIf { it.isFinite() && it > 0.0 } ?: Double.MAX_VALUE
        val maxGrade = system.maxGrade
        val forceTightest = curve.shape == CurveShape.HAIRPIN ||
            (curve.totalHeadingChangeDeg >= 130.0 && radius <= bounds.first())
        val base = when {
            forceTightest -> 1
            else -> {
                var value = maxGrade
                for (i in bounds.indices) {
                    if (radius < bounds[i]) {
                        value = i + 1
                        break
                    }
                }
                value
            }
        }
        if (forceTightest) return RallyGrade(1, null)
        val modifier = modifierFor(radius, base, bounds)
        return RallyGrade(base, modifier)
    }

    private fun boundsFor(system: RallyGradingSystem): DoubleArray =
        if (system == RallyGradingSystem.NINE) nineBounds else sixBounds

    private fun modifierFor(radius: Double, base: Int, bounds: DoubleArray): RallyGradeModifier? {
        if (!radius.isFinite() || base <= 1) {
            val upper = bounds.getOrNull(0) ?: return null
            return if (radius >= upper * 0.88 && radius < upper) RallyGradeModifier.PLUS else null
        }
        val lower = bounds.getOrNull(base - 2) ?: return null
        val upper = bounds.getOrNull(base - 1)
        return when {
            // Slightly tighter than [base]: close to the boundary towards [base - 1].
            radius <= lower * 1.15 -> RallyGradeModifier.MINUS
            // Slightly more open/faster than [base]: close to the boundary towards [base + 1].
            upper != null && radius >= upper * 0.86 -> RallyGradeModifier.PLUS
            else -> null
        }
    }
}

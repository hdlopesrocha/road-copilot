package com.roadcopilot.copilot.rally

import com.roadcopilot.curve.CurveShape
import com.roadcopilot.geo.GeoPoint
import com.roadcopilot.geo.Polyline
import com.roadcopilot.hazard.Hazard
import com.roadcopilot.hazard.HazardSeverity
import com.roadcopilot.hazard.HazardSource
import com.roadcopilot.hazard.HazardType
import com.roadcopilot.hazard.MappingStatus
import com.roadcopilot.profile.RallyGradingSystem
import com.roadcopilot.road.RouteAnalysis
import com.roadcopilot.road.RouteCurve
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Deterministic route-to-pace-note generator. It consumes the authoritative [RouteAnalysis]
 * (curves, hazards, road segments, elevation) and never invents road features: crests/dips only
 * come from reliable elevation analysis; surfaces, bridges, tunnels, junctions, fords, roadworks
 * and hazards only from explicit map tags; corners only from detected curve geometry. Missing or
 * unreliable data produces silence instead of fabricated calls.
 */
object RallyPaceNoteGenerator {
    private val explicitCautionTypes = setOf(
        HazardType.BLIND_BEND, HazardType.RAILWAY_CROSSING, HazardType.FORD,
        HazardType.FALLING_ROCKS, HazardType.LANDSLIDE, HazardType.CLIFF,
        HazardType.FLOOD_PRONE_CROSSING, HazardType.ANIMAL_CROSSING,
        HazardType.DANGEROUS_SECTION, HazardType.ROADWORKS, HazardType.NARROW_BRIDGE,
    )

    private val dangerFeatures = setOf(
        RallyFeature.FALLING_ROCKS, RallyFeature.LANDSLIDE, RallyFeature.CLIFF,
        RallyFeature.FLOOD, RallyFeature.ANIMAL, RallyFeature.DANGEROUS_SECTION,
        RallyFeature.RAILWAY_CROSSING, RallyFeature.ROADWORKS, RallyFeature.PEDESTRIAN_CROSSING,
        RallyFeature.BLIND, RallyFeature.UNSEEN, RallyFeature.ICE, RallyFeature.SLIPPERY,
        RallyFeature.MUD, RallyFeature.POOR_GRIP, RallyFeature.CHANGING_GRIP,
    )

    /** Positive "cut" is never emitted on public roads (safety guarantee). */
    private val publicRoadForbiddenFeatures = setOf(RallyFeature.CUT)

    private data class Draft(
        val id: String,
        val kind: RallyPaceNoteKind,
        val start: Double,
        val end: Double,
        val direction: com.roadcopilot.curve.CurveDirection? = null,
        val grade: RallyGrade? = null,
        val descriptors: List<RallyCornerDescriptor> = emptyList(),
        val caution: RallyCautionLevel? = null,
        val features: List<RallyFeature> = emptyList(),
        val prefixFeatures: List<RallyFeature> = emptyList(),
        val source: RallyNoteSource,
        val curveId: String? = null,
    )

    fun generate(
        analysis: RouteAnalysis,
        gradingSystem: RallyGradingSystem = RallyGradingSystem.SIX,
        language: String = "pt-PT",
    ): List<RallyPaceNote> {
        val total = analysis.distanceMeters.takeIf { it.isFinite() && it > 0.0 } ?: return emptyList()
        if (analysis.geometry.size < 2 || total < 5.0) return emptyList()

        val roundaboutSpans = roundaboutSpans(analysis)
        val curveDrafts = ArrayList<Draft>()
        val curvesSorted = analysis.curves.sortedBy { it.entryOffsetMeters }
        for (routeCurve in curvesSorted) {
            val curve = routeCurve.curve
            if (!curve.confidence.isFinite() || curve.confidence < 0.30) continue
            if (!curve.startOffsetMeters.isFinite() || !curve.endOffsetMeters.isFinite()) continue
            if (curve.endOffsetMeters <= curve.startOffsetMeters) continue
            if (curve.category == com.roadcopilot.curve.CurveCategory.VERY_SLIGHT && curve.totalHeadingChangeDeg < 15.0) continue
            if (insideRoundabout(curve.startOffsetMeters, curve.endOffsetMeters, roundaboutSpans)) continue
            val grade = RallyGrading.grade(curve, gradingSystem)
            val descriptors = cornerDescriptors(curve, analysis.geometry)
            curveDrafts.add(
                Draft(
                    id = "rally:corner:${curve.id}",
                    kind = RallyPaceNoteKind.CORNER,
                    start = curve.startOffsetMeters,
                    end = curve.endOffsetMeters,
                    direction = curve.direction,
                    grade = grade,
                    descriptors = descriptors,
                    source = RallyNoteSource.GEOMETRY,
                    curveId = curve.id,
                ),
            )
        }

        val featureDrafts = ArrayList<Draft>()
        for (hazard in analysis.hazards) {
            val start = hazard.startOffsetMeters ?: continue
            if (!start.isFinite()) continue
            val end = (hazard.endOffsetMeters ?: start).let { if (it.isFinite()) max(it, start) else start }
            val mapped = featuresForHazard(hazard)
            val safeFeatures = mapped.features.filter { it !in publicRoadForbiddenFeatures }
            val hasCaution = mapped.caution != null
            if (safeFeatures.isEmpty() && !hasCaution) continue
            if (hazard.mapping == MappingStatus.INFERRED && hazard.source == HazardSource.GEOMETRY_ANALYSIS) continue
            if (hazard.mapping == MappingStatus.INFERRED && hazard.source == HazardSource.ELEVATION_ANALYSIS && hazard.confidence < 0.5) continue
            val source = when {
                hazard.mapping == MappingStatus.EXPLICITLY_MAPPED -> RallyNoteSource.EXPLICIT_MAP_DATA
                hazard.source == HazardSource.ELEVATION_ANALYSIS -> RallyNoteSource.ELEVATION_DATA
                else -> RallyNoteSource.GEOMETRY
            }
            // Elevation abrupt gradient changes describe a crest/dip at the change midpoint.
            val anchorStart = if (hazard.type == HazardType.ABRUPT_GRADIENT_CHANGE && end > start) (start + end) / 2.0 else start
            val anchorEnd = if (safeFeatures.any { it in surfaceOrIntervalFeatures } && end > start) end else anchorStart
            featureDrafts.add(
                Draft(
                    id = "rally:feature:${hazard.id}",
                    kind = RallyPaceNoteKind.FEATURE,
                    start = anchorStart,
                    end = anchorEnd,
                    caution = mapped.caution,
                    features = safeFeatures,
                    source = source,
                ),
            )
        }
        for (segment in analysis.roadSegments) {
            val attrs = segment.attributes ?: continue
            val start = segment.startMeters
            if (!start.isFinite()) continue
            val features = ArrayList<RallyFeature>()
            if (attrs.bridge == true) features.add(RallyFeature.BRIDGE)
            if (attrs.roundabout) features.add(RallyFeature.ROUNDABOUT)
            if (attrs.junction != null && !attrs.roundabout && !attrs.junction.equals("roundabout", true)) features.add(RallyFeature.JUNCTION)
            if (attrs.tunnel == true) features.add(RallyFeature.TUNNEL)
            if (attrs.ford == true) features.add(RallyFeature.FORD)
            if (attrs.construction) features.add(RallyFeature.ROADWORKS)
            if (features.isNotEmpty()) {
                featureDrafts.add(
                    Draft(
                        id = "rally:segment:${segment.roadId}:${start.roundToInt()}",
                        kind = RallyPaceNoteKind.FEATURE,
                        start = start,
                        end = start,
                        features = features.distinct(),
                        source = RallyNoteSource.EXPLICIT_MAP_DATA,
                    ),
                )
            }
        }

        val mergedFeatures = mergeFeatureDrafts(featureDrafts)
        val remainingFeatures = ArrayList<Draft>()
        val finalCurves = ArrayList<Draft>()
        for (curve in curveDrafts) {
            var draft = curve
            val matching = ArrayList<Draft>()
            val it = mergedFeatures.iterator()
            while (it.hasNext()) {
                val feature = it.next()
                val curveEnd = draft.end
                val before = feature.start >= draft.start - 30.0 && feature.start < draft.start - 4.0
                val inside = feature.start >= draft.start - 4.0 && feature.start <= curveEnd + 8.0
                if (feature.features != listOf(RallyFeature.ROUNDABOUT) && (before || inside)) {
                    // A feature that starts immediately before or within a corner is attached to that
                    // corner's call (e.g. "Right 3, narrows" or "over crest, Left 2"). Broad intervals
                    // that start near the corner inherit the same call instead of being repeated.
                    matching.add(feature)
                    it.remove()
                }
            }
            if (matching.isNotEmpty()) {
                val prefix = ArrayList<RallyFeature>()
                val inside = ArrayList<RallyFeature>()
                var caution = draft.caution
                for (f in matching.sortedBy { it.start }) {
                    if (f.caution != null && (caution == null || f.caution.ordinal > caution.ordinal)) caution = f.caution
                    if (f.start < draft.start - 4.0) prefix.addAll(f.features)
                    else inside.addAll(f.features)
                }
                draft = draft.copy(
                    prefixFeatures = (draft.prefixFeatures + prefix).distinct(),
                    features = (draft.features + inside).distinct(),
                    caution = caution,
                )
            }
            finalCurves.add(draft)
        }
        remainingFeatures.addAll(mergedFeatures)

        // Also apply explicit hazard cautions to the curve they are related to (e.g. blind bend).
        val cautionByCurve = HashMap<String, RallyCautionLevel>()
        for (hazard in analysis.hazards) {
            if (hazard.mapping != MappingStatus.EXPLICITLY_MAPPED) continue
            val curveId = hazard.relatedCurveId ?: continue
            val level = cautionFor(hazard) ?: continue
            val previous = cautionByCurve[curveId]
            if (previous == null || level.ordinal > previous.ordinal) cautionByCurve[curveId] = level
        }
        val withCurveCautions = finalCurves.map { draft ->
            val related = draft.curveId?.let { cautionByCurve[it] }
            if (related != null && (draft.caution == null || related.ordinal > draft.caution.ordinal)) {
                draft.copy(caution = related)
            } else draft
        }

        val allDrafts = ArrayList<Draft>()
        allDrafts.addAll(withCurveCautions)
        allDrafts.addAll(remainingFeatures)
        if (allDrafts.isEmpty()) return emptyList()
        allDrafts.sortWith(compareBy<Draft>({ it.start }, { when (it.kind) { RallyPaceNoteKind.FEATURE -> 0; RallyPaceNoteKind.CORNER -> 1; RallyPaceNoteKind.FINISH -> 2 } }, { it.id }))

        // Add a finish call only when real road notes exist and there is meaningful distance left.
        val lastEnd = allDrafts.maxOf { it.end }
        if (total > lastEnd + 15.0) {
            allDrafts.add(
                Draft(
                    id = "rally:finish", kind = RallyPaceNoteKind.FINISH,
                    start = total, end = total, source = RallyNoteSource.ROUTE_STRUCTURE,
                ),
            )
        }

        val notes = ArrayList<RallyPaceNote>()
        var previousEnd: Double? = null
        for (draft in allDrafts) {
            val connector = if (previousEnd == null) {
                RallyConnector(RallyConnectorType.NONE)
            } else {
                val gap = (draft.start - previousEnd).coerceAtLeast(0.0)
                when {
                    gap <= RallyVoiceProfile.INTO_MAX_GAP_METERS -> RallyConnector(RallyConnectorType.INTO)
                    gap <= RallyVoiceProfile.AND_MAX_GAP_METERS -> RallyConnector(RallyConnectorType.AND)
                    else -> RallyConnector(RallyConnectorType.DISTANCE, roundPaceDistance(gap))
                }
            }
            val textPt = render(draft, connector, pt = true)
            val textEn = render(draft, connector, pt = false)
            notes.add(
                RallyPaceNote(
                    id = draft.id,
                    kind = draft.kind,
                    targetOffsetMeters = draft.start,
                    endOffsetMeters = draft.end,
                    connector = connector,
                    direction = draft.direction,
                    grade = draft.grade,
                    descriptors = draft.descriptors,
                    caution = draft.caution,
                    features = draft.features,
                    prefixFeatures = draft.prefixFeatures,
                    textPt = textPt,
                    textEn = textEn,
                    source = draft.source,
                ),
            )
            previousEnd = max(previousEnd ?: draft.end, draft.end)
        }
        return notes
    }

    private fun render(draft: Draft, connector: RallyConnector, pt: Boolean): String {
        val body = when (draft.kind) {
            RallyPaceNoteKind.CORNER -> RallyVocabulary.cornerPhrase(
                direction = draft.direction ?: com.roadcopilot.curve.CurveDirection.RIGHT,
                grade = draft.grade,
                descriptors = draft.descriptors,
                caution = draft.caution,
                features = draft.features,
                prefixFeatures = draft.prefixFeatures,
                pt = pt,
            )
            RallyPaceNoteKind.FEATURE -> RallyVocabulary.featureNotePhrase(draft.features, draft.caution, pt)
            RallyPaceNoteKind.FINISH -> RallyVocabulary.finishPhrase(pt)
        }
        return RallyVocabulary.assemble(connector, body, pt)
    }

    private fun roundPaceDistance(meters: Double): Int = when {
        meters >= 200.0 -> ((meters / 50.0).roundToInt() * 50).coerceAtLeast(200)
        else -> ((meters / 10.0).roundToInt() * 10).coerceAtLeast(10)
    }

    private fun cornerDescriptors(curve: com.roadcopilot.curve.CurveSegment, geometry: List<GeoPoint>): List<RallyCornerDescriptor> {
        val out = ArrayList<RallyCornerDescriptor>()
        if (curve.shape == CurveShape.HAIRPIN) {
            out.add(RallyCornerDescriptor.HAIRPIN)
        } else {
            val heading = abs(curve.totalHeadingChangeDeg)
            val length = curve.lengthMeters.takeIf { it.isFinite() && it > 0.0 } ?: (curve.endOffsetMeters - curve.startOffsetMeters)
            if (heading in 78.0..102.0 && length in 5.0..55.0 && curve.shape != CurveShape.HAIRPIN) {
                out.add(RallyCornerDescriptor.SQUARE)
            }
            when (curve.shape) {
                CurveShape.TIGHTENING -> out.add(
                    if (tightensLate(curve, geometry)) RallyCornerDescriptor.TIGHTENS_LATE
                    else RallyCornerDescriptor.TIGHTENS,
                )
                CurveShape.OPENING -> out.add(RallyCornerDescriptor.OPENS)
                else -> Unit
            }
        }
        val length = curve.lengthMeters
        if (length >= 320.0) out.add(RallyCornerDescriptor.VERY_LONG)
        else if (length >= 160.0) out.add(RallyCornerDescriptor.LONG)
        else if (length <= 35.0 && curve.shape != CurveShape.HAIRPIN) out.add(RallyCornerDescriptor.SHORT)
        return out
    }

    private fun tightensLate(curve: com.roadcopilot.curve.CurveSegment, geometry: List<GeoPoint>): Boolean {
        if (curve.shape != CurveShape.TIGHTENING) return false
        if (geometry.size < 2) return false
        val total = Polyline.lengthMeters(geometry)
        val start = curve.startOffsetMeters
        val end = curve.endOffsetMeters
        if (!start.isFinite() || !end.isFinite() || total <= 1.0) return false
        if (start < 0.0 || end > total + 2.0 || end - start < 20.0) return false
        val mid = start + (end - start) * 0.55
        return runCatching {
            val hStart = Polyline.headingAt(geometry, start.coerceIn(0.0, total))
            val hMid = Polyline.headingAt(geometry, mid.coerceIn(0.0, total))
            val hEnd = Polyline.headingAt(geometry, end.coerceIn(0.0, total))
            fun delta(a: Double, b: Double): Double {
                var d = (b - a) % 360.0
                if (d > 180.0) d -= 360.0
                if (d < -180.0) d += 360.0
                return abs(d)
            }
            val early = delta(hStart, hMid)
            val late = delta(hMid, hEnd)
            val measured = early + late
            measured >= 15.0 && late > early * 1.6 && late >= measured * 0.55
        }.getOrDefault(false)
    }

    private fun roundaboutSpans(analysis: RouteAnalysis): List<ClosedFloatingPointRange<Double>> =
        analysis.hazards.filter { it.type == HazardType.ROUNDABOUT && it.mapping == MappingStatus.EXPLICITLY_MAPPED }
            .mapNotNull { hazard ->
                val start = hazard.startOffsetMeters ?: return@mapNotNull null
                val end = hazard.endOffsetMeters ?: start
                if (end > start + 1.0) start..end else start..(start + 35.0)
            } + analysis.roadSegments.filter { it.attributes?.roundabout == true }
            .mapNotNull { seg -> if (seg.endMeters > seg.startMeters + 1.0) seg.startMeters..seg.endMeters else null }

    private fun insideRoundabout(start: Double, end: Double, spans: List<ClosedFloatingPointRange<Double>>): Boolean {
        val mid = (start + end) / 2.0
        return spans.any { mid in it || start in it }
    }

    private data class HazardFeatures(val features: List<RallyFeature>, val caution: RallyCautionLevel?)

    private fun featuresForHazard(hazard: Hazard): HazardFeatures {
        val text = hazard.attributes.values.joinToString(" ").lowercase(Locale.ROOT)
        val caution = cautionFor(hazard)
        val features = ArrayList<RallyFeature>()
        when (hazard.type) {
            HazardType.HAIRPIN, HazardType.SHARP_BEND, HazardType.CONSECUTIVE_BENDS,
            HazardType.SUDDEN_CURVATURE_CHANGE, HazardType.WINDING_ROAD,
            HazardType.DESCENT_BEFORE_SHARP_CURVE, HazardType.MOUNTAIN_ROAD -> Unit
            HazardType.ABRUPT_GRADIENT_CHANGE -> {
                if (hazard.source == HazardSource.ELEVATION_ANALYSIS) {
                    val delta = parseAttributeDouble(hazard, "meanGradientPercent")
                        ?: parseAttributeDouble(hazard, "extremeGradientPercent")
                    when {
                        delta != null && delta <= -4.5 -> features.add(RallyFeature.CREST)
                        delta != null && delta >= 4.5 -> features.add(RallyFeature.DIP)
                    }
                }
            }
            HazardType.BLIND_BEND -> features.add(RallyFeature.BLIND)
            HazardType.STEEP_DESCENT -> features.add(RallyFeature.STEEP_DESCENT)
            HazardType.STEEP_CLIMB -> features.add(RallyFeature.STEEP_CLIMB)
            HazardType.NARROW_BRIDGE -> { features.add(RallyFeature.BRIDGE); features.add(RallyFeature.NARROWS) }
            HazardType.NARROW_ROAD -> features.add(RallyFeature.NARROWS)
            HazardType.SINGLE_LANE_ROAD -> if (hazard.mapping == MappingStatus.EXPLICITLY_MAPPED) features.add(RallyFeature.NARROWS)
            HazardType.TUNNEL -> features.add(RallyFeature.TUNNEL)
            HazardType.RAILWAY_CROSSING -> features.add(RallyFeature.RAILWAY_CROSSING)
            HazardType.FORD -> features.add(RallyFeature.FORD)
            HazardType.ROADWORKS -> features.add(RallyFeature.ROADWORKS)
            HazardType.SPEED_BUMP -> features.add(RallyFeature.BUMP)
            HazardType.TRAFFIC_CALMING -> {
                val raw = hazard.attributes["traffic_calming"].orEmpty().lowercase(Locale.ROOT)
                if (raw in setOf("bump", "table", "cushion", "hump", "rumble_strip", "raised_table", "yes")) {
                    features.add(RallyFeature.BUMP)
                }
            }
            HazardType.PEDESTRIAN_CROSSING -> features.add(RallyFeature.PEDESTRIAN_CROSSING)
            HazardType.JUNCTION, HazardType.INTERSECTION -> features.add(RallyFeature.JUNCTION)
            HazardType.ROUNDABOUT -> features.add(RallyFeature.ROUNDABOUT)
            HazardType.FALLING_ROCKS -> features.add(RallyFeature.FALLING_ROCKS)
            HazardType.LANDSLIDE -> features.add(RallyFeature.LANDSLIDE)
            HazardType.CLIFF -> features.add(RallyFeature.CLIFF)
            HazardType.FLOOD_PRONE_CROSSING -> features.add(RallyFeature.FLOOD)
            HazardType.ANIMAL_CROSSING -> features.add(RallyFeature.ANIMAL)
            HazardType.DANGEROUS_SECTION -> features.add(RallyFeature.DANGEROUS_SECTION)
            HazardType.GRAVEL_ROAD -> features.addAll(parseExplicitFeatureText(text).ifEmpty { listOf(RallyFeature.GRAVEL) })
            HazardType.UNPAVED_ROAD -> features.addAll(parseExplicitFeatureText(text).ifEmpty { listOf(RallyFeature.UNPAVED) })
            HazardType.COBBLESTONE_ROAD -> features.addAll(parseExplicitFeatureText(text).ifEmpty { listOf(RallyFeature.COBBLESTONE) })
            HazardType.SAND_ROAD -> features.addAll(parseExplicitFeatureText(text).ifEmpty { listOf(RallyFeature.SAND) })
            HazardType.MUD_ROAD -> features.addAll(parseExplicitFeatureText(text).ifEmpty { listOf(RallyFeature.MUD) })
            HazardType.POOR_SURFACE -> features.addAll(parseExplicitFeatureText(text).ifEmpty { listOf(RallyFeature.POOR_SURFACE) })
            HazardType.OTHER -> features.addAll(parseExplicitFeatureText(text))
        }
        val safe = features.distinct().filter { it !in publicRoadForbiddenFeatures }
        val cautionResult = caution ?: if (safe.any { it in dangerFeatures }) RallyCautionLevel.CAUTION else null
        return HazardFeatures(safe, cautionResult)
    }

    private fun cautionFor(hazard: Hazard): RallyCautionLevel? {
        if (hazard.mapping != MappingStatus.EXPLICITLY_MAPPED) return null
        val raw = hazard.attributes.values.joinToString(" ").lowercase(Locale.ROOT)
        if (raw.contains("triple_caution") || raw.contains("triple caution")) return RallyCautionLevel.TRIPLE_CAUTION
        if (raw.contains("double_caution") || raw.contains("double caution")) return RallyCautionLevel.DOUBLE_CAUTION
        return when {
            hazard.severity == HazardSeverity.CRITICAL -> RallyCautionLevel.DOUBLE_CAUTION
            hazard.severity == HazardSeverity.HIGH || hazard.type in explicitCautionTypes -> RallyCautionLevel.CAUTION
            hazard.type == HazardType.DANGEROUS_SECTION -> RallyCautionLevel.CAUTION
            else -> null
        }
    }

    private fun parseExplicitFeatureText(raw: String): List<RallyFeature> {
        if (raw.isBlank()) return emptyList()
        val normalized = raw.lowercase(Locale.ROOT).replace('-', '_')
        val out = LinkedHashSet<RallyFeature>()
        fun has(vararg tokens: String) = tokens.any { normalized.contains(it) }
        if (has("don't cut", "dont_cut", "do_not_cut", "no_cut")) out.add(RallyFeature.DONT_CUT)
        if (has("keep_left", "keep left")) out.add(RallyFeature.KEEP_LEFT)
        if (has("keep_right", "keep right")) out.add(RallyFeature.KEEP_RIGHT)
        if (has("obstacle_inside", "obstacle inside", "inside obstacle")) out.add(RallyFeature.OBSTACLE_INSIDE)
        if (has("obstacle_outside", "obstacle outside", "outside obstacle")) out.add(RallyFeature.OBSTACLE_OUTSIDE)
        if (has("unseen")) out.add(RallyFeature.UNSEEN)
        if (has("blind")) out.add(RallyFeature.BLIND)
        if (has("off_camber", "off camber", "offcamber")) out.add(RallyFeature.OFF_CAMBER)
        if (has("uneven", "bumpy")) out.add(RallyFeature.UNEVEN)
        if (has("poor_grip", "poor grip", "low_grip", "low grip")) out.add(RallyFeature.POOR_GRIP)
        if (has("changing_grip", "changing grip", "grip_change", "grip change")) out.add(RallyFeature.CHANGING_GRIP)
        if (has("tarmac")) out.add(RallyFeature.TARMAC)
        if (has("chicane")) out.add(RallyFeature.CHICANE)
        if (has("compression")) out.add(RallyFeature.COMPRESSION)
        if (has("jump")) out.add(RallyFeature.JUMP)
        if (has("crest")) out.add(RallyFeature.CREST)
        if (has("dip")) out.add(RallyFeature.DIP)
        if (has("narrows", "narrow")) out.add(RallyFeature.NARROWS)
        if (has("widen")) out.add(RallyFeature.WIDENS)
        if (has("ice", "icy")) out.add(RallyFeature.ICE)
        if (has("slippery")) out.add(RallyFeature.SLIPPERY)
        if (has("loose_gravel", "loose")) out.add(RallyFeature.LOOSE)
        if (!out.contains(RallyFeature.LOOSE) && has("gravel", "fine_gravel", "pebblestone", "compacted")) out.add(RallyFeature.GRAVEL)
        if (has("mud")) out.add(RallyFeature.MUD)
        if (has("sand")) out.add(RallyFeature.SAND)
        if (has("cobblestone", "cobbles", "sett")) out.add(RallyFeature.COBBLESTONE)
        if (has("unpaved", "dirt", "earth", "ground", "grass", "clay")) out.add(RallyFeature.UNPAVED)
        if (has("rough", "pothole", "bad_surface", "poor_surface")) out.add(RallyFeature.POOR_SURFACE)
        if (has("tunnel")) out.add(RallyFeature.TUNNEL)
        if (has("ford")) out.add(RallyFeature.FORD)
        if (has("bridge")) out.add(RallyFeature.BRIDGE)
        if (has("railway", "level_crossing", "crossing")) out.add(RallyFeature.RAILWAY_CROSSING)
        if (has("roadworks", "road_works", "construction")) out.add(RallyFeature.ROADWORKS)
        if (has("pedestrian", "crossing")) out.add(RallyFeature.PEDESTRIAN_CROSSING)
        if (has("roundabout")) out.add(RallyFeature.ROUNDABOUT)
        if (has("junction", "intersection", "crossroads")) out.add(RallyFeature.JUNCTION)
        if (has("falling_rocks", "rockfall")) out.add(RallyFeature.FALLING_ROCKS)
        if (has("landslide")) out.add(RallyFeature.LANDSLIDE)
        if (has("cliff")) out.add(RallyFeature.CLIFF)
        if (has("flood")) out.add(RallyFeature.FLOOD)
        if (has("animal")) out.add(RallyFeature.ANIMAL)
        if (has("dangerous", "blackspot")) out.add(RallyFeature.DANGEROUS_SECTION)
        if (has("steep_descent", "steep descent")) out.add(RallyFeature.STEEP_DESCENT)
        if (has("steep_climb", "steep climb")) out.add(RallyFeature.STEEP_CLIMB)
        return out.toList()
    }

    private fun parseAttributeDouble(hazard: Hazard, key: String): Double? =
        hazard.attributes[key]?.trim()?.toDoubleOrNull()

    private fun mergeFeatureDrafts(drafts: List<Draft>): ArrayList<Draft> {
        val sorted = drafts.sortedWith(compareBy<Draft>({ it.start }, { it.id }))
        val result = ArrayList<Draft>()
        val used = BooleanArray(sorted.size)
        for (i in sorted.indices) {
            if (used[i]) continue
            val first = sorted[i]
            val features = LinkedHashSet<RallyFeature>(first.features)
            var end = first.end
            var caution = first.caution
            var source = first.source
            used[i] = true
            for (j in i + 1 until sorted.size) {
                if (used[j]) continue
                val other = sorted[j]
                if (other.start - first.start > 50.0) break
                val sameRoundabout = features.contains(RallyFeature.ROUNDABOUT) && other.features.contains(RallyFeature.ROUNDABOUT)
                val compatible = other.features.any { it in features } && other.features.all { it in surfaceOrIntervalFeatures || it in features || it in setOf(RallyFeature.NARROWS, RallyFeature.BRIDGE) }
                if (sameRoundabout || compatible) {
                    used[j] = true
                    features.addAll(other.features)
                    end = max(end, other.end)
                    if (other.caution != null && (caution == null || other.caution.ordinal > caution.ordinal)) caution = other.caution
                    if (other.source == RallyNoteSource.EXPLICIT_MAP_DATA) source = other.source
                }
            }
            result.add(first.copy(features = features.toList(), end = end, caution = caution, source = source))
        }
        return result
    }

    private val surfaceOrIntervalFeatures = setOf(
        RallyFeature.GRAVEL, RallyFeature.UNPAVED, RallyFeature.MUD, RallyFeature.SAND,
        RallyFeature.COBBLESTONE, RallyFeature.POOR_SURFACE, RallyFeature.LOOSE,
        RallyFeature.ICE, RallyFeature.SLIPPERY, RallyFeature.NARROWS,
        RallyFeature.BRIDGE, RallyFeature.TUNNEL, RallyFeature.FORD, RallyFeature.ROADWORKS,
        RallyFeature.STEEP_DESCENT, RallyFeature.STEEP_CLIMB, RallyFeature.DANGEROUS_SECTION,
    )
}

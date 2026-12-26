package com.roadcopilot.copilot.rally

import com.roadcopilot.curve.CurveCategory
import com.roadcopilot.curve.CurveDirection
import com.roadcopilot.curve.CurveProvenance
import com.roadcopilot.curve.CurveSegment
import com.roadcopilot.curve.CurveShape
import com.roadcopilot.geo.GeoMath
import com.roadcopilot.geo.GeoPoint
import com.roadcopilot.geo.Polyline
import com.roadcopilot.geo.toDegrees
import com.roadcopilot.geo.toRadians
import com.roadcopilot.hazard.Hazard
import com.roadcopilot.hazard.HazardCategory
import com.roadcopilot.hazard.HazardSeverity
import com.roadcopilot.hazard.HazardSource
import com.roadcopilot.hazard.HazardType
import com.roadcopilot.hazard.MappingStatus
import com.roadcopilot.hazard.RoadAttributes
import com.roadcopilot.profile.RallyGradingSystem
import com.roadcopilot.road.DataQuality
import com.roadcopilot.road.RouteAnalysis
import com.roadcopilot.road.RouteCurve
import com.roadcopilot.road.RouteRoadSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class RallyPaceNoteGeneratorTest {
    private val origin = GeoPoint(38.70, -9.14)
    private fun pointAt(m: Double) = GeoMath.destination(origin, 90.0, m)

    private fun curve(
        id: String,
        start: Double,
        end: Double,
        direction: CurveDirection = CurveDirection.RIGHT,
        category: CurveCategory = CurveCategory.MODERATE,
        radius: Double = 150.0,
        shape: CurveShape = CurveShape.CONSTANT_RADIUS,
        headingDeg: Double = 70.0,
        confidence: Double = 0.9,
        lengthMeters: Double = end - start,
        avgRadius: Double = radius,
    ): RouteCurve {
        val segment = CurveSegment(
            id = id, roadId = "road", start = pointAt(start), end = pointAt(end),
            entry = pointAt(start), exit = pointAt(end), direction = direction,
            category = category, baseCategory = category, shape = shape, lengthMeters = lengthMeters,
            minRadiusMeters = radius, avgRadiusMeters = avgRadius,
            maxCurvature = if (radius > 0) 1.0 / radius else 0.0,
            totalHeadingChangeDeg = headingDeg, confidence = confidence,
            provenance = CurveProvenance.OSM_ROUTE_GEOMETRY,
            startOffsetMeters = start, endOffsetMeters = end,
        )
        return RouteCurve(segment)
    }

    private fun hazard(
        id: String,
        type: HazardType,
        start: Double,
        end: Double? = start,
        mapping: MappingStatus = MappingStatus.EXPLICITLY_MAPPED,
        source: HazardSource = if (mapping == MappingStatus.EXPLICITLY_MAPPED) HazardSource.OSM_TAG else HazardSource.ELEVATION_ANALYSIS,
        severity: HazardSeverity = type.defaultSeverity,
        attributes: Map<String, String> = emptyMap(),
        confidence: Double = 0.9,
        relatedCurveId: String? = null,
        category: HazardCategory = type.category,
    ): Hazard = Hazard(
        id = id, type = type, category = category, severity = severity, confidence = confidence,
        source = source, mapping = mapping, roadId = "road", location = pointAt(start),
        startCoord = pointAt(start), endCoord = pointAt(end ?: start),
        startOffsetMeters = start, endOffsetMeters = end ?: start,
        relatedCurveId = relatedCurveId, attributes = attributes,
    )

    private fun analysis(
        total: Double = 1_000.0,
        geometry: List<GeoPoint> = listOf(pointAt(0.0), pointAt(total / 2), pointAt(total)),
        curves: List<RouteCurve> = emptyList(),
        hazards: List<Hazard> = emptyList(),
        roadSegments: List<RouteRoadSegment> = emptyList(),
        elevationAvailable: Boolean = hazards.any { it.source == HazardSource.ELEVATION_ANALYSIS },
    ): RouteAnalysis = RouteAnalysis(
        routeId = "rally-test", analysisVersion = 1, geometry = geometry, distanceMeters = total,
        curves = curves, sequences = emptyList(), hazards = hazards, maneuvers = emptyList(),
        roadSegments = roadSegments, elevationProfile = null, elevationAnalysis = null,
        dataQuality = DataQuality(
            corridorAvailable = roadSegments.isNotEmpty(), matchedWayFraction = if (roadSegments.isEmpty()) 0.0 else 1.0,
            speedLimitCoverageFraction = 0.0, elevationAvailable = elevationAvailable,
        ),
    )

    // ------------------------------------------------------------------ grading

    @Test
    fun gradingIsMonotonicGeometryBasedAndSupportsSixAndNineScales() {
        val radii = listOf(18.0, 30.0, 55.0, 80.0, 140.0, 260.0, 600.0)
        for (system in RallyGradingSystem.entries) {
            val grades = radii.map { r ->
                RallyGrading.grade(curve("c", 0.0, 100.0, radius = r).curve, system).value
            }
            assertEquals(system.maxGrade, grades.maxOrNull())
            assertTrue("grades should be non-decreasing with radius for $system: $grades", grades.zipWithNext().all { (a, b) -> a <= b })
            assertTrue(grades.all { it in 1..system.maxGrade })
        }
        val hairpin = curve("h", 100.0, 120.0, radius = 18.0, shape = CurveShape.HAIRPIN, headingDeg = 170.0)
        assertEquals(1, RallyGrading.grade(hairpin.curve, RallyGradingSystem.SIX).value)
        assertEquals(1, RallyGrading.grade(hairpin.curve, RallyGradingSystem.NINE).value)
        assertNull(RallyGrading.grade(hairpin.curve, RallyGradingSystem.NINE).modifier)

        // A curve with a smaller radius cannot receive a faster grade on the same scale.
        val sharp = RallyGrading.grade(curve("a", 0.0, 50.0, radius = 45.0).curve, RallyGradingSystem.SIX)
        val open = RallyGrading.grade(curve("b", 0.0, 50.0, radius = 240.0).curve, RallyGradingSystem.SIX)
        assertTrue(sharp.value < open.value)
        // 1–9 provides finer discrimination between the same radii.
        val sharp9 = RallyGrading.grade(curve("a", 0.0, 50.0, radius = 45.0).curve, RallyGradingSystem.NINE)
        val open9 = RallyGrading.grade(curve("b", 0.0, 50.0, radius = 240.0).curve, RallyGradingSystem.NINE)
        assertTrue(sharp9.value < open9.value)
        assertTrue(open9.value - sharp9.value >= open.value - sharp.value)
    }

    @Test
    fun plusAndMinusReflectBoundaryProximityConsistently() {
        // 1–6: grade 3 covers 70..110 m; 71 is near tighter boundary (3-), 108 near faster boundary (3+).
        val tightEdge = RallyGrading.grade(curve("a", 0.0, 50.0, radius = 71.0).curve, RallyGradingSystem.SIX)
        val openEdge = RallyGrading.grade(curve("b", 0.0, 50.0, radius = 108.0).curve, RallyGradingSystem.SIX)
        assertEquals(3, tightEdge.value)
        assertEquals(RallyGradeModifier.MINUS, tightEdge.modifier)
        assertEquals(3, openEdge.value)
        assertEquals(RallyGradeModifier.PLUS, openEdge.modifier)
        assertEquals("3-", tightEdge.display())
        assertEquals("3+", openEdge.display())
    }

    // ------------------------------------------------------------------ isolated corners / phrases

    @Test
    fun generatesTerseLocalizedCallsFromIsolatedCornersWithGrades() {
        val a = analysis(
            total = 800.0,
            curves = listOf(
                curve("c1", 120.0, 175.0, CurveDirection.LEFT, radius = 65.0, headingDeg = 65.0),
                curve("c2", 500.0, 560.0, CurveDirection.RIGHT, radius = 300.0, headingDeg = 45.0),
            ),
        )
        val pt = RallyPaceNoteGenerator.generate(a, RallyGradingSystem.SIX, "pt-PT")
        val en = RallyPaceNoteGenerator.generate(a, RallyGradingSystem.SIX, "en-GB")
        assertEquals(3, pt.size) // corner, corner, finish
        assertEquals(RallyPaceNoteKind.CORNER, pt[0].kind)
        assertEquals(RallyPaceNoteKind.CORNER, pt[1].kind)
        assertEquals(RallyPaceNoteKind.FINISH, pt[2].kind)
        assertTrue(pt[0].textPt.contains("esquerda", ignoreCase = true))
        assertTrue(pt[0].textPt.contains("2"))
        assertTrue(en[0].textEn.contains("left", ignoreCase = true))
        assertTrue(en[0].textEn.contains("2"))
        // 500 - 175 = 325 m measured gap -> rounded 350 m on the 50 m grid above 200 m.
        assertEquals(RallyConnectorType.DISTANCE, pt[1].connector.type)
        assertEquals(350, pt[1].connector.distanceMeters)
        assertTrue(pt[1].textPt.startsWith("350"))
        assertTrue(en[1].textEn.startsWith("350"))
        // Distance is measured on an actual 50 m grid when geometry gap is 150 m.
        val b = analysis(curves = listOf(
            curve("c1", 100.0, 160.0, radius = 180.0),
            curve("c2", 310.0, 370.0, radius = 180.0),
        ))
        val nb = RallyPaceNoteGenerator.generate(b, RallyGradingSystem.SIX, "en")
        assertEquals(150, nb[1].connector.distanceMeters)
        assertTrue(nb[1].textEn.startsWith("150, "))
        // Conventional GPS phrasing is not used.
        assertFalse(nb.joinToString(" ") { it.textEn }.contains("In 150 meters"))
        assertFalse(nb.joinToString(" ") { it.textPt }.contains("Em 150 metros"))
    }

    @Test
    fun hairpinSquareShapeAndDurationDescriptorsFollowGeometry() {
        val hairpin = analysis(curves = listOf(curve("h", 100.0, 125.0, CurveDirection.LEFT, CurveCategory.VERY_SHARP, radius = 15.0, shape = CurveShape.HAIRPIN, headingDeg = 170.0, lengthMeters = 25.0)))
        val hn = RallyPaceNoteGenerator.generate(hairpin, RallyGradingSystem.SIX, "en").first()
        assertTrue(hn.textEn.contains("hairpin", ignoreCase = true))
        assertTrue(hn.textEn.contains("1"))
        assertEquals(1, hn.grade?.value)
        assertTrue(RallyCornerDescriptor.HAIRPIN in hn.descriptors)
        val hpt = RallyPaceNoteGenerator.generate(hairpin, RallyGradingSystem.SIX, "pt").first()
        assertTrue(hpt.textPt.contains("gancho", ignoreCase = true))

        val square = analysis(curves = listOf(curve("sq", 100.0, 128.0, CurveDirection.RIGHT, CurveCategory.SHARP, radius = 25.0, headingDeg = 90.0, lengthMeters = 28.0)))
        val sq = RallyPaceNoteGenerator.generate(square, RallyGradingSystem.SIX, "en").first()
        assertTrue(RallyCornerDescriptor.SQUARE in sq.descriptors)
        assertTrue(sq.textEn.contains("square"))
        assertTrue(RallyCornerDescriptor.SHORT in sq.descriptors)

        val tightening = analysis(curves = listOf(curve("t", 100.0, 300.0, radius = 90.0, shape = CurveShape.TIGHTENING, lengthMeters = 200.0)))
        val tn = RallyPaceNoteGenerator.generate(tightening, RallyGradingSystem.SIX, "en").first()
        assertTrue(RallyCornerDescriptor.TIGHTENS in tn.descriptors)
        assertTrue(RallyCornerDescriptor.LONG in tn.descriptors)
        assertTrue(tn.textEn.contains("tightens"))

        val opening = analysis(curves = listOf(curve("o", 100.0, 500.0, radius = 90.0, shape = CurveShape.OPENING, lengthMeters = 400.0)))
        val op = RallyPaceNoteGenerator.generate(opening, RallyGradingSystem.SIX, "en").first()
        assertTrue(RallyCornerDescriptor.OPENS in op.descriptors)
        assertTrue(RallyCornerDescriptor.VERY_LONG in op.descriptors)
        assertTrue(op.textEn.contains("opens"))
    }

    @Test
    fun detectsLateTighteningOnlyFromActualGeometry() {
        // Path: 20 m shallow arc (radius 100), then 30 m tight arc (radius 15): most rotation is late.
        val pts = ArrayList<GeoPoint>()
        var pos = origin
        var heading = 90.0
        pts.add(pos)
        fun advanceArc(radius: Double, length: Double) {
            var remaining = length
            while (remaining > 1e-9) {
                val ds = minOf(1.0, remaining)
                heading += toDegrees(ds / radius)
                pos = GeoMath.destination(pos, heading, ds)
                pts.add(pos)
                remaining -= ds
            }
        }
        advanceArc(100.0, 20.0)
        advanceArc(15.0, 30.0)
        val total = Polyline.lengthMeters(pts)
        val c = curve("late", 0.0, 50.0, radius = 15.0, shape = CurveShape.TIGHTENING, headingDeg = 120.0, lengthMeters = 50.0)
            .let { it.curve.copy(totalHeadingChangeDeg = abs(120.0)) }
        val route = RouteAnalysis(
            routeId = "late", analysisVersion = 1, geometry = pts, distanceMeters = total,
            curves = listOf(RouteCurve(c)), sequences = emptyList(), hazards = emptyList(), maneuvers = emptyList(),
            roadSegments = emptyList(), elevationProfile = null, elevationAnalysis = null,
            dataQuality = DataQuality(false, 0.0, 0.0, false),
        )
        val note = RallyPaceNoteGenerator.generate(route, RallyGradingSystem.SIX, "en").first()
        assertTrue("expected tightens late, got ${note.textEn}", RallyCornerDescriptor.TIGHTENS_LATE in note.descriptors)
        assertTrue(note.textEn.contains("tightens late"))
        // Same curve descriptor on synthetic straight geometry must not claim "late".
        val fake = analysis(curves = listOf(curve("t", 100.0, 150.0, radius = 30.0, shape = CurveShape.TIGHTENING, headingDeg = 90.0)))
        val fakeNote = RallyPaceNoteGenerator.generate(fake, RallyGradingSystem.SIX, "en").first()
        assertFalse(RallyCornerDescriptor.TIGHTENS_LATE in fakeNote.descriptors)
        assertTrue(RallyCornerDescriptor.TIGHTENS in fakeNote.descriptors)
    }

    // ------------------------------------------------------------------ sequences and distances

    @Test
    fun consecutiveCornersUseIntoAndAndFromMeasuredGaps() {
        val a = analysis(curves = listOf(
            curve("c1", 100.0, 140.0),
            curve("c2", 160.0, 200.0), // gap 20 -> into
            curve("c3", 240.0, 280.0), // gap 40 -> and
            curve("c4", 430.0, 470.0), // gap 150 -> distance 150
        ))
        val notes = RallyPaceNoteGenerator.generate(a, RallyGradingSystem.SIX, "en")
        val corners = notes.filter { it.kind == RallyPaceNoteKind.CORNER }
        assertEquals(4, corners.size)
        assertEquals(RallyConnectorType.INTO, corners[1].connector.type)
        assertTrue(corners[1].textEn.startsWith("Into "))
        assertEquals(RallyConnectorType.AND, corners[2].connector.type)
        assertTrue(corners[2].textEn.startsWith("And "))
        assertEquals(RallyConnectorType.DISTANCE, corners[3].connector.type)
        assertEquals(150, corners[3].connector.distanceMeters)
        assertTrue(corners[3].textEn.startsWith("150, "))

        val pt = RallyPaceNoteGenerator.generate(a, RallyGradingSystem.SIX, "pt").filter { it.kind == RallyPaceNoteKind.CORNER }
        assertTrue(pt[1].textPt.startsWith("Emenda "))
        assertTrue(pt[2].textPt.startsWith("E "))
        assertTrue(pt[3].textPt.startsWith("150, "))
    }

    @Test
    fun mixedComplexSequenceStaysOrderedAndClosedWithFinish() {
        val a = analysis(
            total = 1_200.0,
            curves = listOf(
                curve("c1", 80.0, 130.0, CurveDirection.RIGHT, radius = 90.0),
                curve("c2", 150.0, 190.0, CurveDirection.LEFT, radius = 35.0, shape = CurveShape.HAIRPIN, headingDeg = 150.0),
                curve("c3", 300.0, 420.0, CurveDirection.RIGHT, radius = 300.0, shape = CurveShape.OPENING, lengthMeters = 120.0),
                curve("c4", 520.0, 700.0, CurveDirection.LEFT, radius = 180.0, shape = CurveShape.TIGHTENING, lengthMeters = 180.0),
            ),
        )
        val notes = RallyPaceNoteGenerator.generate(a, RallyGradingSystem.NINE, "en")
        assertEquals(notes.map { it.targetOffsetMeters }.sorted(), notes.map { it.targetOffsetMeters })
        assertTrue(notes.all { it.textEn.isNotBlank() && it.textPt.isNotBlank() })
        assertEquals(RallyPaceNoteKind.FINISH, notes.last().kind)
        assertEquals(1_200.0, notes.last().targetOffsetMeters, 1e-9)
        // All grades on the route come from the same configured system.
        assertTrue(notes.filter { it.kind == RallyPaceNoteKind.CORNER }.all { it.grade!!.value in 1..9 })
        assertEquals(1, notes[1].grade!!.value)
        assertEquals(RallyConnectorType.INTO, notes[1].connector.type)
    }

    // ------------------------------------------------------------------ map features & hazards

    @Test
    fun roundaboutsJunctionsNarrowingAndExplicitInfrastructureAreCalledOnce() {
        val a = analysis(
            total = 900.0,
            curves = listOf(
                curve("inside-roundabout", 300.0, 330.0, radius = 20.0, headingDeg = 90.0),
                curve("c-sharp", 600.0, 640.0, radius = 50.0),
            ),
            hazards = listOf(
                hazard("rb", HazardType.ROUNDABOUT, 290.0, 340.0),
                hazard("junc", HazardType.JUNCTION, 450.0, 450.0, severity = HazardSeverity.LOW),
                hazard("narrow", HazardType.NARROW_ROAD, 520.0, 570.0, severity = HazardSeverity.MEDIUM),
                hazard("bridge", HazardType.NARROW_BRIDGE, 680.0, 690.0, severity = HazardSeverity.MEDIUM),
            ),
            roadSegments = listOf(
                RouteRoadSegment(
                    roadId = "seg1", wayId = 1L, name = "Rua", roadClass = "primary", maxspeedKph = 50.0,
                    surface = "asphalt", widthMeters = 5.0, startMeters = 0.0, endMeters = 900.0, matchConfidence = 0.9,
                    attributes = RoadAttributes(highwayClass = "primary", surface = "asphalt", widthMeters = 5.0, bridge = false),
                ),
            ),
        )
        val notes = RallyPaceNoteGenerator.generate(a, RallyGradingSystem.SIX, "en")
        val texts = notes.map { it.textEn }
        assertTrue(texts.any { it.contains("roundabout", true) })
        assertTrue(texts.any { it.contains("junction", true) })
        assertTrue(texts.any { it.contains("narrows", true) })
        assertTrue(texts.any { it.contains("bridge", true) })
        // Curves inside the explicit roundabout span are represented by the roundabout call, not duplicated.
        assertTrue(notes.none { it.id == "rally:corner:inside-roundabout" })
        assertTrue(notes.any { it.id == "rally:corner:c-sharp" })
        // Same feature is not repeated by both hazard and road-segment extraction.
        assertEquals(1, notes.count { it.kind == RallyPaceNoteKind.FEATURE && it.features.contains(RallyFeature.ROUNDABOUT) })
        // No invented crest/jump/tunnel/ford for an ordinary asphalt road.
        val all = texts.joinToString(" | ")
        listOf("crest", "dip", "jump", "tunnel", "ford", "ice", "off-camber", "chicane").forEach {
            assertFalse("unexpected invented '$it' in: $all", all.contains(it, ignoreCase = true))
        }
    }

    @Test
    fun explicitRoadAttributesProduceFeaturesOnlyWhenPresent() {
        val a = analysis(
            total = 600.0,
            roadSegments = listOf(
                RouteRoadSegment("s1", 1L, "A", "primary", 50.0, "asphalt", 5.0, 0.0, 200.0, 0.9,
                    RoadAttributes(bridge = true)),
                RouteRoadSegment("s2", 2L, "B", "primary", 50.0, "asphalt", 5.0, 220.0, 400.0, 0.9,
                    RoadAttributes(roundabout = true)),
                RouteRoadSegment("s3", 3L, "C", "primary", 50.0, "asphalt", 5.0, 430.0, 600.0, 0.9,
                    RoadAttributes(junction = "yes", tunnel = true, ford = true, construction = true)),
            ),
        )
        val notes = RallyPaceNoteGenerator.generate(a, RallyGradingSystem.SIX, "pt")
        val joined = notes.joinToString(" | ") { it.textPt }
        listOf("ponte", "rotunda", "cruzamento", "túnel", "vau", "obras").forEach {
            assertTrue("missing '$it' in: $joined", joined.contains(it, ignoreCase = true))
        }
        // Features used as standalone calls even with no curves detected.
        assertTrue(notes.isNotEmpty())
        assertTrue(notes.none { it.kind == RallyPaceNoteKind.CORNER })
    }

    @Test
    fun elevationCrestAndDipRequireReliableElevationAnalysisAndJumpRequiresExplicitData() {
        val elevation = analysis(
            total = 800.0,
            curves = listOf(curve("c", 520.0, 560.0, radius = 70.0)),
            hazards = listOf(
                hazard("crest", HazardType.ABRUPT_GRADIENT_CHANGE, 200.0, 300.0, mapping = MappingStatus.INFERRED,
                    source = HazardSource.ELEVATION_ANALYSIS, severity = HazardSeverity.MEDIUM,
                    attributes = mapOf("meanGradientPercent" to "-6.5")),
                hazard("dip", HazardType.ABRUPT_GRADIENT_CHANGE, 380.0, 460.0, mapping = MappingStatus.INFERRED,
                    source = HazardSource.ELEVATION_ANALYSIS, severity = HazardSeverity.MEDIUM,
                    attributes = mapOf("meanGradientPercent" to "6.0")),
            ),
        )
        val notes = RallyPaceNoteGenerator.generate(elevation, RallyGradingSystem.SIX, "en")
        val crest = notes.firstOrNull { it.id == "rally:feature:crest" }
        val dip = notes.firstOrNull { it.id == "rally:feature:dip" }
        assertNotNull(crest)
        assertNotNull(dip)
        assertTrue(crest!!.textEn.contains("crest", true))
        assertTrue(dip!!.textEn.contains("dip", true))
        assertEquals(RallyNoteSource.ELEVATION_DATA, crest.source)
        // No elevation hazards -> no crest/dip, even if curves exist.
        val noElevation = analysis(curves = listOf(curve("c", 200.0, 250.0)))
        val flat = RallyPaceNoteGenerator.generate(noElevation, RallyGradingSystem.SIX, "en")
        assertTrue(flat.none { it.features.contains(RallyFeature.CREST) || it.features.contains(RallyFeature.DIP) || it.prefixFeatures.contains(RallyFeature.CREST) })
        assertFalse(flat.joinToString(" ") { it.textEn }.contains("crest", true))
        // Inferred geometry hazards must not fabricate map features.
        val inferredGeometry = analysis(
            curves = listOf(curve("c", 200.0, 250.0, radius = 30.0)),
            hazards = listOf(
                hazard("inf", HazardType.SHARP_BEND, 200.0, 250.0, mapping = MappingStatus.INFERRED,
                    source = HazardSource.GEOMETRY_ANALYSIS, severity = HazardSeverity.HIGH,
                    attributes = mapOf("hazard" to "jump")),
            ),
        )
        val noJump = RallyPaceNoteGenerator.generate(inferredGeometry, RallyGradingSystem.SIX, "en")
        assertTrue(noJump.none { it.features.contains(RallyFeature.JUMP) || it.textEn.contains("jump", true) })
        // Explicit jump/crest hazard from map data is allowed.
        val explicitJump = analysis(
            total = 400.0,
            hazards = listOf(
                hazard("jump", HazardType.OTHER, 150.0, 150.0, mapping = MappingStatus.EXPLICITLY_MAPPED,
                    source = HazardSource.OSM_TAG, attributes = mapOf("hazard" to "jump"), severity = HazardSeverity.MEDIUM),
            ),
        )
        val jumpNotes = RallyPaceNoteGenerator.generate(explicitJump, RallyGradingSystem.SIX, "en")
        assertTrue(jumpNotes.any { it.features.contains(RallyFeature.JUMP) && it.textEn.contains("jump", true) })
    }

    @Test
    fun surfaceConditionsAndPositioningComeOnlyFromExplicitMapData() {
        val a = analysis(
            total = 900.0,
            hazards = listOf(
                hazard("gravel", HazardType.GRAVEL_ROAD, 100.0, 200.0, severity = HazardSeverity.LOW),
                hazard("ice", HazardType.POOR_SURFACE, 300.0, 340.0, severity = HazardSeverity.HIGH,
                    attributes = mapOf("hazard" to "ice")),
                hazard("loose", HazardType.POOR_SURFACE, 420.0, 450.0, severity = HazardSeverity.MEDIUM,
                    attributes = mapOf("hazard" to "loose_gravel")),
                hazard("dontcut", HazardType.OTHER, 520.0, 520.0, severity = HazardSeverity.MEDIUM,
                    attributes = mapOf("hazard" to "dont_cut")),
                hazard("keepleft", HazardType.OTHER, 560.0, 560.0, severity = HazardSeverity.LOW,
                    attributes = mapOf("hazard" to "keep_left")),
                hazard("cut", HazardType.OTHER, 620.0, 620.0, severity = HazardSeverity.LOW,
                    attributes = mapOf("hazard" to "cut")),
                hazard("unsafe-inferred", HazardType.POOR_SURFACE, 700.0, 730.0, mapping = MappingStatus.INFERRED,
                    source = HazardSource.GEOMETRY_ANALYSIS, severity = HazardSeverity.HIGH,
                    attributes = mapOf("hazard" to "ice")),
            ),
        )
        val notes = RallyPaceNoteGenerator.generate(a, RallyGradingSystem.SIX, "en")
        val joined = notes.joinToString(" | ") { it.textEn }
        assertTrue(joined.contains("gravel", true))
        assertTrue(joined.contains("ice", true))
        assertTrue(joined.contains("loose", true))
        assertTrue(joined.contains("don't cut", true))
        assertTrue(joined.contains("keep left", true))
        // Positive "cut" is never emitted on public roads; inferred surface data is ignored.
        assertFalse(joined.contains("cut", true) && !joined.contains("don't cut", true))
        assertFalse(Regex("\\bcut\\b", RegexOption.IGNORE_CASE).find(notes.filter { !it.textEn.contains("don't cut", true) }.joinToString(" ") { it.textEn }) != null)
        assertEquals(1, notes.count { it.textEn.contains("ice", true) })
        // All surface/positioning features carry explicit map provenance.
        val featureNotes = notes.filter { it.kind == RallyPaceNoteKind.FEATURE }
        assertTrue(featureNotes.all { it.source == RallyNoteSource.EXPLICIT_MAP_DATA })
    }

    @Test
    fun extendedGlossaryTermsRequireExplicitMapEvidenceAndLocalize() {
        fun other(id: String, at: Double, hazard: String, severity: HazardSeverity = HazardSeverity.MEDIUM) =
            hazard(id, HazardType.OTHER, at, at, mapping = MappingStatus.EXPLICITLY_MAPPED,
                source = HazardSource.OSM_TAG, severity = severity, attributes = mapOf("hazard" to hazard))
        val a = analysis(
            total = 900.0,
            hazards = listOf(
                other("unseen", 100.0, "unseen"),
                other("grip", 220.0, "changing_grip"),
                other("tarmac", 340.0, "tarmac"),
                other("obstacle", 460.0, "obstacle_inside"),
                other("dontcut", 580.0, "don't cut"),
                other("doub", 700.0, "double_caution"),
                other("trip", 820.0, "triple_caution"),
            ),
        )
        val en = RallyPaceNoteGenerator.generate(a, RallyGradingSystem.SIX, "en")
        val pt = RallyPaceNoteGenerator.generate(a, RallyGradingSystem.SIX, "pt")
        val enText = en.joinToString(" | ") { it.textEn }
        val ptText = pt.joinToString(" | ") { it.textPt }
        assertTrue(enText.contains("unseen", true))
        assertTrue(enText.contains("changing grip", true))
        assertTrue(enText.contains("tarmac", true))
        assertTrue(enText.contains("obstacle inside", true))
        assertTrue(enText.contains("don't cut", true))
        assertTrue(enText.contains("double caution", true))
        assertTrue(enText.contains("triple caution", true))
        assertTrue(ptText.contains("sem visibilidade", true))
        assertTrue(ptText.contains("adesão variável", true))
        assertTrue(ptText.contains("asfalto", true))
        assertTrue(ptText.contains("obstáculo por dentro", true))
        assertTrue(ptText.contains("não cortar", true))
        assertTrue(ptText.contains("dupla atenção", true))
        assertTrue(ptText.contains("tripla atenção", true))
        // None of these appear without explicit evidence.
        val plain = RallyPaceNoteGenerator.generate(
            analysis(total = 500.0, curves = listOf(curve("c", 150.0, 200.0))), RallyGradingSystem.SIX, "en",
        )
        val plainText = plain.joinToString(" | ") { it.textEn.lowercase() }
        listOf("unseen", "changing grip", "tarmac", "obstacle", "caution", "don't cut").forEach {
            assertFalse("unexpected '$it' without explicit evidence", plainText.contains(it))
        }
    }

    @Test
    fun missingOrUnreliableDataStaysSilentAndNeverInventsCalls() {
        assertTrue(RallyPaceNoteGenerator.generate(analysis(curves = emptyList(), hazards = emptyList()), RallyGradingSystem.SIX).isEmpty())
        val lowConfidence = analysis(curves = listOf(curve("c", 100.0, 150.0, confidence = 0.1)))
        assertTrue(RallyPaceNoteGenerator.generate(lowConfidence, RallyGradingSystem.SIX).isEmpty())
        val degenerate = analysis(total = 2.0, geometry = listOf(origin))
        assertTrue(RallyPaceNoteGenerator.generate(degenerate, RallyGradingSystem.SIX).isEmpty())
        // Long route with no detected curves or features: no fabricated corner/feature notes.
        val straight = analysis(total = 2_000.0, curves = emptyList(), hazards = emptyList())
        assertTrue(RallyPaceNoteGenerator.generate(straight, RallyGradingSystem.SIX).isEmpty())
    }

    @Test
    fun publicRoadSafetyWordingNeverEncouragesSpeedingCuttingOrDangerousDriving() {
        val a = analysis(
            total = 700.0,
            curves = listOf(
                curve("c1", 100.0, 140.0, CurveDirection.RIGHT, CurveCategory.VERY_SHARP, radius = 25.0, shape = CurveShape.HAIRPIN, headingDeg = 160.0),
                curve("c2", 300.0, 340.0, radius = 60.0),
            ),
            hazards = listOf(hazard("cut", HazardType.OTHER, 420.0, 420.0, attributes = mapOf("hazard" to "cut"))),
        )
        val notes = RallyPaceNoteGenerator.generate(a, RallyGradingSystem.NINE, "pt")
        val pt = notes.joinToString(" | ") { it.textPt.lowercase() }
        val en = notes.joinToString(" | ") { it.textEn.lowercase() }
        listOf("acelere", "acelerar", "mais rápido", "a fundo", "drift", "derrap", "corte a curva", "cortar a curva", "salte").forEach {
            assertFalse("unsafe PT phrase '$it'", pt.contains(it))
        }
        listOf("speed up", "accelerate", "flat out", "drift", "cut the corner", "jump").forEach {
            assertFalse("unsafe EN phrase '$it'", en.contains(it))
        }
        // Dedicated vocabulary and safety disclosures exist in both languages.
        assertTrue(RallySafety.DISCLOSURE_PT.contains("estimativas"))
        assertTrue(RallySafety.DISCLOSURE_PT.contains("código da estrada"))
        assertTrue(RallySafety.DISCLOSURE_EN.contains("estimates"))
        assertTrue(RallySafety.DISCLOSURE_EN.contains("traffic law"))
        // All terminology descriptors are localizable (coverage check).
        RallyCornerDescriptor.entries.forEach { d ->
            assertTrue(RallyVocabulary.descriptorPhrase(d, true).isNotBlank())
            assertTrue(RallyVocabulary.descriptorPhrase(d, false).isNotBlank())
        }
        RallyFeature.entries.forEach { f ->
            assertTrue(RallyVocabulary.featurePhrase(f, true).isNotBlank())
            assertTrue(RallyVocabulary.featurePhrase(f, false).isNotBlank())
        }
        RallyCautionLevel.entries.forEach { c ->
            assertTrue(RallyVocabulary.cautionPhrase(c, true).isNotBlank())
            assertTrue(RallyVocabulary.cautionPhrase(c, false).isNotBlank())
        }
    }
}

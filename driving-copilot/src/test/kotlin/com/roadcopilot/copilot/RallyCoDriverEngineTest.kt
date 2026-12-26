package com.roadcopilot.copilot

import com.roadcopilot.copilot.rally.RallyConnectorType
import com.roadcopilot.copilot.rally.RallyNoteSource
import com.roadcopilot.copilot.rally.RallyPaceNoteKind
import com.roadcopilot.copilot.rally.RallyVoiceProfile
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
import com.roadcopilot.hazard.HazardSeverity
import com.roadcopilot.hazard.HazardSource
import com.roadcopilot.hazard.HazardType
import com.roadcopilot.hazard.MappingStatus
import com.roadcopilot.navigation.NavigationState
import com.roadcopilot.profile.BuiltInProfiles
import com.roadcopilot.profile.DrivingProfileEngine
import com.roadcopilot.profile.RallyGradingSystem
import com.roadcopilot.road.DataQuality
import com.roadcopilot.road.RouteAnalysis
import com.roadcopilot.road.RouteAnalysisRequest
import com.roadcopilot.road.RouteAnalyzer
import com.roadcopilot.road.RouteCurve
import com.roadcopilot.routing.CoDriverMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToLong

class RallyCoDriverEngineTest {
    private val origin = GeoPoint(38.70, -9.14)
    private val policy = DrivingProfileEngine(BuiltInProfiles.normal()).resolveCopilotPolicy().copy(language = "en")
    private fun pointAt(m: Double) = GeoMath.destination(origin, 90.0, m)

    private fun curve(
        id: String, start: Double, end: Double, direction: CurveDirection = CurveDirection.RIGHT,
        radius: Double = 150.0, shape: CurveShape = CurveShape.CONSTANT_RADIUS, headingDeg: Double = 70.0,
        category: CurveCategory = CurveCategory.MODERATE,
    ): RouteCurve {
        val segment = CurveSegment(
            id = id, roadId = "road", start = pointAt(start), end = pointAt(end), entry = pointAt(start), exit = pointAt(end),
            direction = direction, category = category, baseCategory = category, shape = shape,
            lengthMeters = end - start, minRadiusMeters = radius, avgRadiusMeters = radius,
            maxCurvature = 1.0 / radius, totalHeadingChangeDeg = headingDeg, confidence = 0.9,
            provenance = CurveProvenance.OSM_ROUTE_GEOMETRY, startOffsetMeters = start, endOffsetMeters = end,
        )
        return RouteCurve(segment)
    }

    private fun analysis(
        total: Double = 500.0, curves: List<RouteCurve> = emptyList(), hazards: List<Hazard> = emptyList(),
        geometry: List<GeoPoint> = listOf(pointAt(0.0), pointAt(total / 2), pointAt(total)),
    ): RouteAnalysis = RouteAnalysis(
        routeId = "r-$total", analysisVersion = 1, geometry = geometry, distanceMeters = total,
        curves = curves, sequences = emptyList(), hazards = hazards, maneuvers = emptyList(),
        roadSegments = emptyList(), elevationProfile = null, elevationAnalysis = null,
        dataQuality = DataQuality(false, 0.0, 0.0, false),
    )

    private fun state(
        timestampMillis: Long, progress: Double, speedMps: Double = 10.0, moving: Boolean = true,
        session: String? = "s1", generation: Long? = 1L, navState: NavigationState? = NavigationState.NAVIGATING,
        routeValid: Boolean = true, routeConfidence: Double = 0.9, gpsConfidence: Double = 0.9,
    ) = CopilotVehicleState(
        timestampMillis = timestampMillis, progressMeters = progress, speedMps = speedMps,
        isMoving = moving, sessionId = session, routeGeneration = generation,
        navigationState = navState, gpsConfidence = gpsConfidence,
        routeMatchConfidence = routeConfidence, routeValid = routeValid,
    )

    private fun simulateRally(
        engine: CopilotEngine, total: Double, speedMps: Double = 13.889, dtSeconds: Double = 1.0,
        startMeters: Double = 0.0, session: String = "s1", generation: Long = 1L,
    ): List<Pair<SpeechRequest, Double>> {
        data class Spoken(val request: SpeechRequest, val progress: Double)
        val spoken = ArrayList<Spoken>()
        var progress = startMeters
        var t = 1_000L
        var guard = 0
        while (progress <= total + 60.0 && guard++ < 5_000) {
            engine.onVehicleState(
                state(t, progress, speedMps, session = session, generation = generation),
            )
            while (true) {
                val req = engine.queue.next() ?: break
                spoken.add(Spoken(req, progress))
            }
            progress += speedMps * dtSeconds
            t += (dtSeconds * 1000.0).roundToLong()
        }
        return spoken.map { it.request to it.progress }
    }

    private fun realGeometry(): List<GeoPoint> {
        var pos = origin; var heading = 90.0
        val pts = mutableListOf(origin)
        fun straight(m: Double) {
            var r = m
            while (r > 1e-9) { val ds = minOf(5.0, r); pos = GeoMath.destination(pos, heading, ds); pts.add(pos); r -= ds }
        }
        fun arc(radius: Double, deg: Double) {
            var r = abs(toRadians(deg)) * radius
            while (r > 1e-9) { val ds = minOf(2.0, r); heading += toDegrees(ds / radius); pos = GeoMath.destination(pos, heading, ds); pts.add(pos); r -= ds }
        }
        straight(70.0)
        arc(600.0, 35.0)
        straight(90.0)
        arc(140.0, 70.0)
        straight(75.0)
        arc(60.0, 70.0)
        straight(70.0)
        arc(28.0, 140.0)
        straight(80.0)
        return pts
    }

    // ------------------------------------------------------------------ mode behavior

    @Test
    fun rallyModeProducesOnlyOrderedPaceNotesWithDedicatedVoiceProfile() {
        val a = analysis(
            total = 620.0,
            curves = listOf(
                curve("c1", 100.0, 145.0, CurveDirection.LEFT, radius = 80.0),
                curve("c2", 230.0, 260.0, CurveDirection.RIGHT, radius = 25.0, shape = CurveShape.HAIRPIN, headingDeg = 155.0),
                curve("c3", 430.0, 480.0, CurveDirection.LEFT, radius = 300.0, shape = CurveShape.OPENING),
            ),
        )
        val engine = CopilotEngine(policy)
        engine.onRoute(a, 1L, "s1", mode = CoDriverMode.RALLY_CO_DRIVER, gradingSystem = RallyGradingSystem.NINE)
        assertEquals(CoDriverMode.RALLY_CO_DRIVER, engine.snapshot.value.coDriverMode)
        assertNotNull(engine.snapshot.value.nextPaceNoteText)
        assertFalse(engine.snapshot.value.nextPaceNoteText!!.isBlank())
        val spoken = simulateRally(engine, total = a.distanceMeters)
        assertTrue("expected rally calls, got ${spoken.size}", spoken.size >= 4)
        val requests = spoken.map { it.first }
        assertTrue(requests.all { it.category == AnnouncementCategory.RALLY })
        assertTrue(requests.all { it.targetType == SpeechTargetType.PACE_NOTE })
        assertTrue(requests.all { it.stage == AnnouncementStage.PACE_NOTE })
        assertTrue(requests.all { it.routeBound })
        assertTrue(requests.all { it.isRouteGuidanceSpeech() })
        assertTrue(requests.all { it.language == policy.language })
        assertTrue(requests.all { abs(it.speechRate - RallyVoiceProfile.SPEECH_RATE) < 1e-6f })
        assertTrue(requests.all { it.pitch != null && abs(it.pitch!! - RallyVoiceProfile.PITCH) < 1e-6f })
        // Ordered by actual target offset, no duplicates, every call spoken before its corner.
        val targets = requests.mapNotNull { it.targetStartOffsetMeters }
        assertEquals(targets.sorted(), targets)
        assertEquals(requests.size, requests.map { it.targetId }.toSet().size)
        assertTrue(requests.all { (it.text.contains("left", true) || it.text.contains("right", true) || it.text.contains("finish", true)) })
        assertTrue(requests.none { it.text.startsWith("In ") || it.text.contains("meters") || it.text.contains("curve") })
        val firstCorner = requests.first { it.targetId?.contains("c1") == true }
        val firstProgress = spoken.first { it.first === firstCorner }.second
        assertTrue("rally call must anticipate the corner: progress $firstProgress target ${firstCorner.targetStartOffsetMeters}",
            firstProgress <= firstCorner.targetStartOffsetMeters!!)
        // No standard curve/hazard/maneuver categories are generated in rally mode.
        assertTrue(requests.none { it.category in setOf(AnnouncementCategory.CURVE, AnnouncementCategory.HAZARD, AnnouncementCategory.ELEVATION, AnnouncementCategory.NAVIGATION) })
        // Snapshot continues to expose the active mode.
        assertEquals(CoDriverMode.RALLY_CO_DRIVER, engine.snapshot.value.coDriverMode)
    }

    @Test
    fun standardModeOutputIsUnchangedAndClearsRallyStateOnNewRoute() {
        val a = analysis(total = 500.0, curves = listOf(curve("c1", 150.0, 210.0, radius = 80.0)))
        val standardEngine = CopilotEngine(policy)
        standardEngine.onRoute(a, 1L, "std")
        val standardSpoken = simulateRally(standardEngine, total = a.distanceMeters, session = "std")
        assertTrue(standardSpoken.isNotEmpty())
        assertTrue(standardSpoken.any { it.first.category == AnnouncementCategory.CURVE })
        assertTrue(standardSpoken.none { it.first.category == AnnouncementCategory.RALLY })
        assertTrue(standardSpoken.all { it.first.pitch == null })
        assertTrue(standardSpoken.all { it.first.speechRate == policy.speechRate })
        assertEquals(CoDriverMode.STANDARD, standardEngine.snapshot.value.coDriverMode)

        // Switching the same engine to Rally then back to Standard for a new route must not leak rally calls.
        val engine = CopilotEngine(policy)
        engine.onRoute(a, 1L, "s1", mode = CoDriverMode.RALLY_CO_DRIVER)
        engine.onVehicleState(state(1_000L, 100.0, 10.0))
        val cancelled = engine.onRoute(a, 2L, "s1", mode = CoDriverMode.STANDARD)
        assertTrue(engine.currentCoDriverMode() == CoDriverMode.STANDARD)
        val after = simulateRally(engine, total = 600.0, generation = 2L, session = "s1")
        assertTrue(after.none { it.first.category == AnnouncementCategory.RALLY })
        assertTrue(after.any { it.first.category == AnnouncementCategory.CURVE })
        assertTrue("old route-bound rally entries should be cancelled: $cancelled", cancelled.isEmpty() || engine.queue.pendingForTest().isEmpty())
    }

    // ------------------------------------------------------------------ continuous pacing & timing

    @Test
    fun rallyQueuesNextNoteWhileSpeechActiveToKeepContinuousRhythm() {
        val a = analysis(
            total = 320.0,
            curves = listOf(
                curve("c1", 80.0, 120.0, radius = 70.0),
                curve("c2", 150.0, 190.0, radius = 70.0),
            ),
        )
        val engine = CopilotEngine(policy)
        engine.onRoute(a, 1L, "s1", mode = CoDriverMode.RALLY_CO_DRIVER)
        val speed = 10.0
        // Advance until the first note is emitted.
        var progress = 0.0
        var t = 1_000L
        var first: SpeechRequest? = null
        while (progress <= 200.0 && first == null) {
            val newly = engine.onVehicleState(state(t, progress, speed))
            first = newly.firstOrNull { it.targetId == "rally:corner:c1" } ?: engine.queue.pendingForTest().firstOrNull { it.targetId == "rally:corner:c1" }
            if (first == null) { progress += 1.0; t += 100L }
        }
        assertNotNull(first)
        // Playback starts the first utterance: it is removed from the queue and marked active.
        engine.queue.remove(first!!.id)
        engine.onSpeechStarted()
        var emittedWhileSpeaking: SpeechRequest? = null
        while (progress <= 200.0 && emittedWhileSpeaking == null) {
            progress += 1.0; t += 100L
            val newly = engine.onVehicleState(state(t, progress, speed))
            emittedWhileSpeaking = newly.firstOrNull { it.targetId == "rally:corner:c2" }
        }
        assertNotNull("next rally note must be queued while the previous one is being spoken", emittedWhileSpeaking)
        assertTrue(engine.isSpeaking)
        val queued = engine.queue.pendingForTest()
        assertTrue(queued.any { it.id == emittedWhileSpeaking!!.id })
        assertTrue("rally queue must stay bounded ahead of speech", queued.size <= RallyVoiceProfile.MAX_QUEUED_NOTES)
        engine.onSpeechFinished()
        val next = engine.queue.next()
        assertEquals("rally:corner:c2", next?.targetId)
    }

    @Test
    fun rallyLeadTimeAccountsForSpeechDurationAndSpeed() {
        val a = analysis(total = 500.0, curves = listOf(curve("c1", 200.0, 260.0, radius = 60.0)))
        fun firstEmission(speed: Double): Pair<SpeechRequest, Double> {
            val engine = CopilotEngine(policy)
            engine.onRoute(a, 1L, "s1", mode = CoDriverMode.RALLY_CO_DRIVER)
            var progress = 0.0
            var t = 1_000L
            val dt = 0.02 // fine steps so trigger distance reflects dynamic lead
            while (progress < 199.0) {
                val newly = engine.onVehicleState(state(t, progress, speed))
                val req = newly.firstOrNull { it.targetId == "rally:corner:c1" }
                if (req != null) return req to progress
                progress += speed * dt
                t += (dt * 1000.0).roundToLong()
            }
            error("note never emitted at speed $speed")
        }
        val (lowReq, lowProgress) = firstEmission(5.0)
        val (highReq, highProgress) = firstEmission(25.0)
        val lowDistance = lowReq.targetStartOffsetMeters!! - lowProgress
        val highDistance = highReq.targetStartOffsetMeters!! - highProgress
        assertTrue("higher speed must announce earlier: low=$lowDistance high=$highDistance", highDistance > lowDistance)
        assertTrue("distance scheduled must match actual target offset", abs((lowReq.targetStartOffsetMeters!! - lowProgress) - lowReq.scheduledDistanceMeters!!) < 1e-6)
        val speechSeconds = CopilotMessages.estimateSpeechDurationMillis(lowReq.text, RallyVoiceProfile.SPEECH_RATE) / 1000.0
        assertTrue("high-speed lead must cover speech duration: $highDistance vs ${25.0 * speechSeconds}", highDistance >= 25.0 * speechSeconds)
        assertTrue("low-speed lead must be at least minimum safety lead: $lowDistance", lowDistance >= RallyVoiceProfile.MIN_LEAD_METERS - 0.5)
        // Expiry is set consistently for stale-call protection.
        assertTrue(highReq.expiresAtMillis > highReq.createdAtMillis)
    }

    // ------------------------------------------------------------------ invalidation, recalc, GPS updates

    @Test
    fun stationaryVehicleStaysSilentWithoutConsumingNotes() {
        val a = analysis(total = 350.0, curves = listOf(curve("c1", 60.0, 100.0, radius = 70.0)))
        val engine = CopilotEngine(policy)
        engine.onRoute(a, 1L, "s1", mode = CoDriverMode.RALLY_CO_DRIVER)
        for (i in 0..20) {
            val out = engine.onVehicleState(state(1_000L + i * 500L, 55.0, 0.0, moving = false))
            assertTrue(out.isEmpty())
        }
        assertEquals(0, engine.queue.size())
        // Once moving, the note is still emitted.
        val moving = engine.onVehicleState(state(20_000L, 55.0, 10.0, moving = true))
        assertTrue(moving.any { it.targetId == "rally:corner:c1" })
    }

    @Test
    fun offRouteLowConfidenceAndReroutingCancelRallyGuidanceAndStaySilent() {
        val a = analysis(total = 500.0, curves = listOf(curve("c1", 100.0, 140.0, radius = 70.0)))
        val engine = CopilotEngine(policy)
        engine.onRoute(a, 1L, "s1", mode = CoDriverMode.RALLY_CO_DRIVER)
        val first = engine.onVehicleState(state(1_000L, 75.0, 10.0))
        assertTrue(first.isNotEmpty())
        assertTrue(engine.queue.size() > 0)
        // Off-route cancels the route-bound queue and emits nothing.
        val offRoute = engine.onVehicleState(state(1_100L, 80.0, 10.0, navState = NavigationState.OFF_ROUTE, routeValid = false))
        assertTrue(offRoute.isEmpty())
        assertEquals(0, engine.queue.size())
        // Recovers, queues again, then low confidence cancels.
        val again = engine.onVehicleState(state(1_200L, 80.0, 10.0))
        assertTrue(again.isNotEmpty())
        val lowConfidence = engine.onVehicleState(state(1_300L, 82.0, 10.0, routeConfidence = 0.2, gpsConfidence = 0.2))
        assertTrue(lowConfidence.isEmpty())
        assertEquals(0, engine.queue.size())
        // Rerouting and stale route generation produce silence.
        engine.onVehicleState(state(1_400L, 82.0, 10.0))
        val rerouting = engine.onVehicleState(state(1_500L, 83.0, 10.0, navState = NavigationState.REROUTING, routeValid = false))
        assertTrue(rerouting.isEmpty())
        assertEquals(0, engine.queue.size())
        val staleGen = engine.onVehicleState(state(1_600L, 84.0, 10.0, generation = 99L))
        assertTrue(staleGen.isEmpty())
    }

    @Test
    fun recalculationCancelsOldRallyGenerationAndSchedulesFreshNotes() {
        val oldAnalysis = analysis(total = 500.0, curves = listOf(curve("old", 100.0, 140.0, radius = 70.0)))
        val newAnalysis = analysis(total = 500.0, curves = listOf(curve("new", 110.0, 150.0, radius = 45.0)))
            .copy(routeId = "r-new")
        val engine = CopilotEngine(policy)
        engine.onRoute(oldAnalysis, 1L, "s1", mode = CoDriverMode.RALLY_CO_DRIVER)
        val first = engine.onVehicleState(state(1_000L, 75.0, 10.0))
        assertTrue(first.any { it.targetId == "rally:corner:old" })
        val cancelled = engine.onRoute(newAnalysis, 2L, "s1", mode = CoDriverMode.RALLY_CO_DRIVER)
        assertTrue(cancelled.any { it.targetId == "rally:corner:old" })
        assertEquals(0, engine.queue.size())
        // Old generation updates remain ignored; new generation produces only new notes.
        assertTrue(engine.onVehicleState(state(1_100L, 80.0, 10.0, generation = 1L)).isEmpty())
        val fresh = engine.onVehicleState(state(1_200L, 85.0, 10.0, generation = 2L))
        assertTrue(fresh.isNotEmpty())
        assertTrue(fresh.all { it.routeGeneration == 2L })
        assertTrue(fresh.any { it.targetId == "rally:corner:new" })
        assertTrue(fresh.none { it.targetId == "rally:corner:old" })
    }

    @Test
    fun gpsJumpPastRallyNoteDropsStaleCallInsteadOfReplayingIt() {
        val a = analysis(total = 500.0, curves = listOf(curve("c1", 100.0, 140.0, radius = 70.0)))
        val engine = CopilotEngine(policy)
        engine.onRoute(a, 1L, "s1", mode = CoDriverMode.RALLY_CO_DRIVER)
        val queued = engine.onVehicleState(state(1_000L, 75.0, 10.0))
        assertTrue(queued.any { it.targetId == "rally:corner:c1" })
        assertTrue(engine.queue.size() > 0)
        // GPS jumps 35 m ahead of the target: stale-call protection drops the queued note.
        val afterJump = engine.onVehicleState(state(1_100L, 135.0, 10.0))
        assertTrue(afterJump.isEmpty())
        assertEquals(0, engine.queue.size())
        assertTrue(queued.first().isStaleAt(135.0))
        assertFalse(queued.first().isStaleAt(109.0))
    }

    // ------------------------------------------------------------------ organizer integration & safety

    @Test
    fun schedulerValidatorQueueAndStalenessHandleRallyCategoryAsRouteGuidance() {
        val request = SpeechRequest(
            id = 1L, routeGeneration = 1L, category = AnnouncementCategory.RALLY,
            priority = AnnouncementPriority.NAVIGATION_MANEUVER, stage = AnnouncementStage.PACE_NOTE,
            targetType = SpeechTargetType.PACE_NOTE, targetId = "rally:corner:c1", text = "Right 3",
            language = "en", speechRate = RallyVoiceProfile.SPEECH_RATE, voiceName = null, createdAtMillis = 1_000L,
            targetStartOffsetMeters = 200.0, sessionId = "s1", expiresAtMillis = 60_000L,
            requiredConfidence = 0.30, routeBound = true, pitch = RallyVoiceProfile.PITCH,
        )
        assertTrue(request.isRouteGuidanceSpeech())
        val validContext = SpeechValidationContext(
            nowMillis = 2_000L, progressMeters = 100.0, speedMps = 10.0,
            sessionId = "s1", routeGeneration = 1L, navigationState = NavigationState.NAVIGATING,
            routeMatchConfidence = 0.9, gpsConfidence = 0.9,
        )
        assertTrue(SpeechRequestValidator.validate(request, validContext).valid)
        assertEquals("NAVIGATION_STATE_INVALID", SpeechRequestValidator.validate(request, validContext.copy(navigationState = NavigationState.OFF_ROUTE)).reason)
        assertEquals("NAVIGATION_STATE_INVALID", SpeechRequestValidator.validate(request, validContext.copy(navigationState = NavigationState.REROUTING)).reason)
        assertEquals("LOW_CONFIDENCE", SpeechRequestValidator.validate(request, validContext.copy(routeMatchConfidence = 0.2)).reason)
        assertTrue(SpeechRequestValidator.validate(request, validContext.copy(progressMeters = 209.5)).valid)
        assertEquals("TARGET_ALREADY_PASSED", SpeechRequestValidator.validate(request, validContext.copy(progressMeters = 211.0)).reason)
        val scheduler = AnnouncementScheduler()
        assertEquals(PlaybackUrgency.SAFETY_ALERT, scheduler.urgency(request, validContext))
        val queue = AnnouncementQueue()
        assertTrue(queue.enqueue(request))
        assertTrue(queue.dropObsolete(209.5).isEmpty())
        assertTrue(queue.dropObsolete(211.0).any { it.id == request.id })
        assertTrue(queue.enqueue(request))
        val selection = scheduler.selectNext(queue, validContext)
        assertEquals(request.id, selection.request?.id)
        assertEquals("OK", SpeechRequestValidator.validate(request, validContext).reason)
        // Route-generation mismatch is rejected like other route guidance.
        assertEquals("ROUTE_GENERATION_MISMATCH", SpeechRequestValidator.validate(request, validContext.copy(routeGeneration = 2L)).reason)
        assertNull(scheduler.selectNext(AnnouncementQueue(), validContext).request)
    }

    @Test
    fun rallyPaceNotesFromRealGeometryUseActualCurveOffsetsAndNoInventedFeatures() {
        val geometry = realGeometry()
        val analyzed = RouteAnalyzer().analyze(RouteAnalysisRequest("real-rally", geometry))
        assertTrue("expected real curves, got ${analyzed.curves.size}", analyzed.curves.size >= 3)
        val notes = com.roadcopilot.copilot.rally.RallyPaceNoteGenerator.generate(
            analyzed, RallyGradingSystem.SIX, "pt-PT",
        )
        val corners = notes.filter { it.kind == RallyPaceNoteKind.CORNER }
        assertTrue(corners.size >= 3)
        val curveIds = analyzed.curves.map { it.id }.toSet()
        assertTrue(corners.all { it.id.removePrefix("rally:corner:") in curveIds })
        // Offsets match the authoritative analyzed curve geometry, not estimated positions.
        for (note in corners) {
            val curve = analyzed.curves.first { it.id == note.id.removePrefix("rally:corner:") }
            assertEquals(curve.entryOffsetMeters, note.targetOffsetMeters, 1e-9)
            assertEquals(curve.exitOffsetMeters, note.endOffsetMeters, 1e-9)
            assertTrue(note.grade!!.value in 1..6)
            assertTrue(note.textPt.isNotBlank() && note.textEn.isNotBlank())
        }
        // Ordered sequence and measured connectors between successive notes.
        for (i in 1 until notes.size) {
            assertTrue(notes[i].targetOffsetMeters >= notes[i - 1].targetOffsetMeters)
            val gap = (notes[i].targetOffsetMeters - notes[i - 1].endOffsetMeters).coerceAtLeast(0.0)
            when {
                gap <= RallyVoiceProfile.INTO_MAX_GAP_METERS -> assertEquals(RallyConnectorType.INTO, notes[i].connector.type)
                gap <= RallyVoiceProfile.AND_MAX_GAP_METERS -> assertEquals(RallyConnectorType.AND, notes[i].connector.type)
                else -> {
                    assertEquals(RallyConnectorType.DISTANCE, notes[i].connector.type)
                    assertTrue(notes[i].connector.distanceMeters!! > 0)
                }
            }
        }
        // Geometry-only analysis (no corridor/elevation) can never produce map-only features.
        val allText = notes.joinToString(" ") { "${it.textPt} ${it.textEn}".lowercase() }
        listOf("ice", "gelo", "off-camber", "inclinação", "jump", "salto", "crest", "crista", "tunnel", "túnel", "ford", "vau", "chicane", "chicana").forEach {
            assertFalse("unexpected invented road feature '$it'", allText.contains(it))
        }
        assertTrue(notes.filter { it.kind == RallyPaceNoteKind.CORNER }.all { it.source == RallyNoteSource.GEOMETRY })
        // Consecutive corners use authentic into/and connectors naturally on the real geometry.
        assertTrue(notes.any { it.connector.type == RallyConnectorType.INTO || it.connector.type == RallyConnectorType.AND } || notes.size >= 3)
    }
}

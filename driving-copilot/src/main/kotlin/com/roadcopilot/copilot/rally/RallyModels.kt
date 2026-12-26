package com.roadcopilot.copilot.rally

import com.roadcopilot.curve.CurveDirection
import java.util.Locale

/** Plus/minus qualifiers used by international pace-note grading (e.g. 3+ is slightly faster than 3). */
enum class RallyGradeModifier(val symbol: String) {
    PLUS("+"),
    MINUS("-"),
}

/** Geometry-derived grade. Lower numbers are tighter; the maximum depends on [RallyGradingSystem]. */
data class RallyGrade(val value: Int, val modifier: RallyGradeModifier? = null) {
    fun display(): String = "$value${modifier?.symbol ?: ""}"
}

enum class RallyCornerDescriptor {
    HAIRPIN, SQUARE, TIGHTENS, TIGHTENS_LATE, OPENS, LONG, VERY_LONG, SHORT,
}

enum class RallyCautionLevel { CAUTION, DOUBLE_CAUTION, TRIPLE_CAUTION }

/**
 * Rally vocabulary. Generation only emits a feature when the route analysis or explicitly mapped
 * map data supports it; descriptors such as ICE, OFF_CAMBER or JUMP are never invented.
 *
 * Public-road safety: [CUT] exists for terminology completeness, but the generator never emits a
 * positive "cut" instruction; only safety-oriented positioning/obstacle notes are generated from
 * explicit data.
 */
enum class RallyFeature {
    CREST, DIP, NARROWS, WIDENS, BRIDGE, TUNNEL, FORD, JUNCTION, ROUNDABOUT,
    GRAVEL, TARMAC, UNPAVED, MUD, SAND, COBBLESTONE, POOR_SURFACE, LOOSE, ICE, SLIPPERY,
    OFF_CAMBER, UNEVEN, POOR_GRIP, CHANGING_GRIP, CHICANE, BUMP, COMPRESSION, JUMP, RAILWAY_CROSSING,
    ROADWORKS, PEDESTRIAN_CROSSING, STEEP_DESCENT, STEEP_CLIMB, FALLING_ROCKS,
    LANDSLIDE, CLIFF, FLOOD, ANIMAL, DANGEROUS_SECTION, KEEP_LEFT, KEEP_RIGHT,
    DONT_CUT, CUT, OBSTACLE_INSIDE, OBSTACLE_OUTSIDE, BLIND, UNSEEN,
}

enum class RallyConnectorType { NONE, INTO, AND, DISTANCE }

data class RallyConnector(val type: RallyConnectorType, val distanceMeters: Int? = null)

enum class RallyPaceNoteKind { CORNER, FEATURE, FINISH }

enum class RallyNoteSource { GEOMETRY, ELEVATION_DATA, EXPLICIT_MAP_DATA, ROUTE_STRUCTURE }

/** One self-contained, terse pace-note utterance. */
data class RallyPaceNote(
    val id: String,
    val kind: RallyPaceNoteKind,
    val targetOffsetMeters: Double,
    val endOffsetMeters: Double,
    val connector: RallyConnector = RallyConnector(RallyConnectorType.NONE),
    val direction: CurveDirection? = null,
    val grade: RallyGrade? = null,
    val descriptors: List<RallyCornerDescriptor> = emptyList(),
    val caution: RallyCautionLevel? = null,
    val features: List<RallyFeature> = emptyList(),
    val prefixFeatures: List<RallyFeature> = emptyList(),
    val textPt: String,
    val textEn: String,
    val source: RallyNoteSource = RallyNoteSource.GEOMETRY,
) {
    fun text(language: String): String =
        if (language.lowercase(Locale.ROOT).startsWith("pt")) textPt else textEn
}

/**
 * Dedicated Rally Co-Driver delivery profile: confident, focused, direct and energetic, paced as a
 * continuous sequence of short pace-note utterances instead of conventional GPS sentences.
 */
object RallyVoiceProfile {
    const val SPEECH_RATE: Float = 1.12f
    const val PITCH: Float = 1.06f
    const val MAX_QUEUED_NOTES: Int = 2
    const val RESPONSE_MARGIN_SECONDS: Double = 1.1
    const val MIN_LEAD_METERS: Double = 25.0
    const val MAX_LEAD_METERS: Double = 420.0
    const val STALE_PAST_METERS: Double = 10.0
    const val INTO_MAX_GAP_METERS: Double = 25.0
    const val AND_MAX_GAP_METERS: Double = 65.0
}

/** Public-road safety disclosure for the route-creation UI and documentation. */
object RallySafety {
    const val DISCLOSURE_PT =
        "Os apelos de co-piloto Rally são estimativas geradas automaticamente a partir da geometria " +
            "da rota e de dados do mapa (incluindo elevação quando disponível); não são notas de " +
            "reconhecimento certificadas. Cumpra sempre o código da estrada, os limites legais e as " +
            "condições reais da via. Nunca acelere, corte curvas ou realize manobras de risco."
    const val DISCLOSURE_EN =
        "Rally Co-Driver calls are estimates generated automatically from route geometry and map " +
            "data (including elevation when available); they are not certified recce pace notes. " +
            "Always obey traffic law, legal speed limits and actual road conditions. Never speed, " +
            "cut corners or perform dangerous manoeuvres."
}

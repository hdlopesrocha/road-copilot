package com.roadcopilot.copilot.rally

import com.roadcopilot.curve.CurveDirection
import java.util.Locale

/** Localized PT/EN pace-note phrasing. All phrases are descriptive, never speed instructions. */
object RallyVocabulary {
    fun isPortuguese(language: String): Boolean = language.lowercase(Locale.ROOT).startsWith("pt")

    fun directionWord(direction: CurveDirection, pt: Boolean): String = when (direction) {
        CurveDirection.RIGHT -> if (pt) "direita" else "right"
        CurveDirection.LEFT -> if (pt) "esquerda" else "left"
    }

    fun descriptorPhrase(descriptor: RallyCornerDescriptor, pt: Boolean): String = when (descriptor) {
        RallyCornerDescriptor.HAIRPIN -> if (pt) "gancho" else "hairpin"
        RallyCornerDescriptor.SQUARE -> if (pt) "esquadria" else "square"
        RallyCornerDescriptor.TIGHTENS -> if (pt) "aperta" else "tightens"
        RallyCornerDescriptor.TIGHTENS_LATE -> if (pt) "aperta no fim" else "tightens late"
        RallyCornerDescriptor.OPENS -> if (pt) "abre" else "opens"
        RallyCornerDescriptor.LONG -> if (pt) "longa" else "long"
        RallyCornerDescriptor.VERY_LONG -> if (pt) "muito longa" else "very long"
        RallyCornerDescriptor.SHORT -> if (pt) "curta" else "short"
    }

    fun cautionPhrase(level: RallyCautionLevel, pt: Boolean): String = when (level) {
        RallyCautionLevel.CAUTION -> if (pt) "atenção" else "caution"
        RallyCautionLevel.DOUBLE_CAUTION -> if (pt) "dupla atenção" else "double caution"
        RallyCautionLevel.TRIPLE_CAUTION -> if (pt) "tripla atenção" else "triple caution"
    }

    fun featurePhrase(feature: RallyFeature, pt: Boolean): String = when (feature) {
        RallyFeature.CREST -> if (pt) "crista" else "crest"
        RallyFeature.DIP -> if (pt) "depressão" else "dip"
        RallyFeature.NARROWS -> if (pt) "estreita" else "narrows"
        RallyFeature.WIDENS -> if (pt) "alarga" else "widens"
        RallyFeature.BRIDGE -> if (pt) "ponte" else "bridge"
        RallyFeature.TUNNEL -> if (pt) "túnel" else "tunnel"
        RallyFeature.FORD -> if (pt) "vau" else "ford"
        RallyFeature.JUNCTION -> if (pt) "cruzamento" else "junction"
        RallyFeature.ROUNDABOUT -> if (pt) "rotunda" else "roundabout"
        RallyFeature.GRAVEL -> if (pt) "gravilha" else "gravel"
        RallyFeature.TARMAC -> if (pt) "asfalto" else "tarmac"
        RallyFeature.UNPAVED -> if (pt) "piso de terra" else "unpaved"
        RallyFeature.MUD -> if (pt) "lama" else "mud"
        RallyFeature.SAND -> if (pt) "areia" else "sand"
        RallyFeature.COBBLESTONE -> if (pt) "calçada" else "cobbles"
        RallyFeature.POOR_SURFACE -> if (pt) "piso degradado" else "rough surface"
        RallyFeature.LOOSE -> if (pt) "solto" else "loose"
        RallyFeature.ICE -> if (pt) "gelo" else "ice"
        RallyFeature.SLIPPERY -> if (pt) "escorregadio" else "slippery"
        RallyFeature.OFF_CAMBER -> if (pt) "inclinação" else "off-camber"
        RallyFeature.UNEVEN -> if (pt) "irregular" else "uneven"
        RallyFeature.POOR_GRIP -> if (pt) "pouca aderência" else "poor grip"
        RallyFeature.CHANGING_GRIP -> if (pt) "adesão variável" else "changing grip"
        RallyFeature.CHICANE -> if (pt) "chicana" else "chicane"
        RallyFeature.BUMP -> if (pt) "lombada" else "bump"
        RallyFeature.COMPRESSION -> if (pt) "compressão" else "compression"
        RallyFeature.JUMP -> if (pt) "salto" else "jump"
        RallyFeature.RAILWAY_CROSSING -> if (pt) "passagem de nível" else "railway crossing"
        RallyFeature.ROADWORKS -> if (pt) "obras" else "roadworks"
        RallyFeature.PEDESTRIAN_CROSSING -> if (pt) "passagem de peões" else "pedestrian crossing"
        RallyFeature.STEEP_DESCENT -> if (pt) "descida acentuada" else "steep descent"
        RallyFeature.STEEP_CLIMB -> if (pt) "subida acentuada" else "steep climb"
        RallyFeature.FALLING_ROCKS -> if (pt) "quedas de pedra" else "falling rocks"
        RallyFeature.LANDSLIDE -> if (pt) "derrocada" else "landslide"
        RallyFeature.CLIFF -> if (pt) "falésia" else "cliff"
        RallyFeature.FLOOD -> if (pt) "inundação" else "flood"
        RallyFeature.ANIMAL -> if (pt) "animais" else "animals"
        RallyFeature.DANGEROUS_SECTION -> if (pt) "troço perigoso" else "dangerous section"
        RallyFeature.KEEP_LEFT -> if (pt) "manter esquerda" else "keep left"
        RallyFeature.KEEP_RIGHT -> if (pt) "manter direita" else "keep right"
        RallyFeature.DONT_CUT -> if (pt) "não cortar" else "don't cut"
        RallyFeature.CUT -> if (pt) "cortar" else "cut"
        RallyFeature.OBSTACLE_INSIDE -> if (pt) "obstáculo por dentro" else "obstacle inside"
        RallyFeature.OBSTACLE_OUTSIDE -> if (pt) "obstáculo por fora" else "obstacle outside"
        RallyFeature.BLIND -> if (pt) "sem visibilidade" else "blind"
        RallyFeature.UNSEEN -> if (pt) "sem visibilidade" else "unseen"
    }

    fun prefixFeaturePhrase(feature: RallyFeature, pt: Boolean): String = when (feature) {
        RallyFeature.CREST -> if (pt) "sobre crista" else "over crest"
        RallyFeature.DIP -> if (pt) "sobre depressão" else "over dip"
        else -> featurePhrase(feature, pt)
    }

    fun connectorPrefix(connector: RallyConnector, pt: Boolean): String = when (connector.type) {
        RallyConnectorType.NONE -> ""
        RallyConnectorType.INTO -> if (pt) "emenda " else "into "
        RallyConnectorType.AND -> if (pt) "e " else "and "
        RallyConnectorType.DISTANCE -> "${connector.distanceMeters ?: 0}, "
    }

    fun cornerPhrase(
        direction: CurveDirection,
        grade: RallyGrade?,
        descriptors: List<RallyCornerDescriptor>,
        caution: RallyCautionLevel?,
        features: List<RallyFeature>,
        prefixFeatures: List<RallyFeature>,
        pt: Boolean,
    ): String {
        val dir = directionWord(direction, pt)
        val hairpin = RallyCornerDescriptor.HAIRPIN in descriptors
        val gradeText = grade?.display() ?: ""
        val base = when {
            hairpin && pt -> "gancho à $dir" + if (gradeText.isNotEmpty()) ", $gradeText" else ""
            hairpin -> "hairpin $dir" + if (gradeText.isNotEmpty()) ", $gradeText" else ""
            gradeText.isNotEmpty() -> "$dir $gradeText"
            else -> dir
        }
        val parts = ArrayList<String>()
        if (prefixFeatures.isNotEmpty()) {
            parts.add(prefixFeatures.joinToString(", ") { prefixFeaturePhrase(it, pt) })
        }
        parts.add(base)
        val after = ArrayList<String>()
        descriptors.filter { it != RallyCornerDescriptor.HAIRPIN }.forEach { after.add(descriptorPhrase(it, pt)) }
        caution?.let { after.add(cautionPhrase(it, pt)) }
        features.forEach { after.add(featurePhrase(it, pt)) }
        if (after.isNotEmpty()) parts.add(after.joinToString(", "))
        return parts.joinToString(", ")
    }

    fun featureNotePhrase(
        features: List<RallyFeature>,
        caution: RallyCautionLevel?,
        pt: Boolean,
    ): String {
        val parts = ArrayList<String>()
        caution?.let { parts.add(cautionPhrase(it, pt)) }
        features.forEach { parts.add(featurePhrase(it, pt)) }
        return parts.joinToString(", ")
    }

    fun finishPhrase(pt: Boolean): String = if (pt) "chegada" else "finish"

    fun capitalize(text: String): String =
        if (text.isEmpty()) text else text.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }

    fun assemble(connector: RallyConnector, body: String, pt: Boolean): String {
        val raw = connectorPrefix(connector, pt) + body
        val index = raw.indexOfFirst { it.isLetter() }
        if (index < 0) return raw
        return raw.substring(0, index) + raw[index].uppercaseChar() + raw.substring(index + 1)
    }
}

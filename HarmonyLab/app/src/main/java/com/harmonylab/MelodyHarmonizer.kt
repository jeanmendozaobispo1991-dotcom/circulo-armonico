package com.harmonylab

import kotlin.math.abs

/** Intervalos expresados en grados diatónicos desde la nota de la melodía. */
enum class HarmonyInterval(val label: String, val diatonicSteps: Int) {
    THIRD_UP("Tercera arriba", 2),
    THIRD_DOWN("Tercera abajo", -2),
    FIFTH_UP("Quinta arriba", 4),
    FIFTH_DOWN("Quinta abajo", -4),
    SIXTH_UP("Sexta arriba", 5),
    SIXTH_DOWN("Sexta abajo", -5),
    OCTAVE_UP("Octava arriba", 7),
    OCTAVE_DOWN("Octava abajo", -7)
}

/**
 * Genera una segunda voz usando la escala mayor de la tonalidad elegida en el círculo.
 * Las alteraciones cromáticas de la melodía se conservan como desplazamiento respecto
 * al grado de escala más cercano.
 */
object MelodyHarmonizer {
    private val majorScale = intArrayOf(0, 2, 4, 5, 7, 9, 11)

    fun generate(
        melody: List<NoteEvent>,
        keyIndex: Int,
        interval: HarmonyInterval
    ): List<NoteEvent> {
        if (melody.isEmpty()) return emptyList()
        val tonic = (keyIndex.coerceIn(0, 11) * 7) % 12
        val scalePitches = ArrayList<Int>()
        for (octave in 0..10) {
            for (degree in majorScale) {
                val pitch = octave * 12 + tonic + degree
                if (pitch in ComposerView.MIN_P..ComposerView.MAX_P) {
                    scalePitches.add(pitch)
                }
            }
        }
        if (scalePitches.isEmpty()) return emptyList()

        return melody.mapNotNull { note ->
            val nearestIndex = scalePitches.indices.minByOrNull {
                abs(scalePitches[it] - note.pitch)
            } ?: return@mapNotNull null
            val chromaticOffset = note.pitch - scalePitches[nearestIndex]
            val targetIndex = nearestIndex + interval.diatonicSteps
            if (targetIndex !in scalePitches.indices) return@mapNotNull null
            val targetPitch = scalePitches[targetIndex] + chromaticOffset
            if (targetPitch !in ComposerView.MIN_P..ComposerView.MAX_P) return@mapNotNull null
            note.copy(pitch = targetPitch, group = -1, locked = false)
        }
    }
}

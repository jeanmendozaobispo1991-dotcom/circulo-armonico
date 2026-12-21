package com.harmonylab

/** Intervalos contados por grados de la escala, no por semitonos fijos. */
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
 * Armoniza contando grados reales de la escala mayor asociada al círculo de quintas.
 *
 * El índice de tonalidad sigue el orden de ComposerView.keyNames:
 * C, G, D, A, E, B, F#, Db, Ab, Eb, Bb, F.
 *
 * Las notas diatónicas se identifican por su posición exacta en la escala.
 * Si la melodía contiene una nota cromática, se conserva su alteración respecto
 * al grado diatónico inmediatamente inferior; ya no se aproxima al grado más cercano.
 */
object MelodyHarmonizer {
    private val majorScale = intArrayOf(0, 2, 4, 5, 7, 9, 11)

    fun generate(
        melody: List<NoteEvent>,
        keyIndex: Int,
        interval: HarmonyInterval
    ): List<NoteEvent> {
        if (melody.isEmpty()) return emptyList()

        // Misma fórmula de raíz que utiliza ComposerView para el círculo de quintas.
        val tonic = ((keyIndex.coerceIn(0, 11) * 7) % 12)
        val scalePitches = buildList {
            // Extender la escala por ambos extremos evita errores al armonizar
            // notas cercanas al límite visible del piano roll.
            for (octave in -2..12) {
                for (degree in majorScale) {
                    add(octave * 12 + tonic + degree)
                }
            }
        }

        return melody.mapNotNull { note ->
            // Encontrar el grado de escala situado inmediatamente debajo
            // de la nota. El desplazamiento cromático se conserva explícitamente.
            val sourceDegreeIndex = scalePitches.indexOfLast { it <= note.pitch }
            if (sourceDegreeIndex < 0) return@mapNotNull null

            val chromaticAlteration = note.pitch - scalePitches[sourceDegreeIndex]
            val targetDegreeIndex = sourceDegreeIndex + interval.diatonicSteps
            if (targetDegreeIndex !in scalePitches.indices) return@mapNotNull null

            val targetPitch = scalePitches[targetDegreeIndex] + chromaticAlteration
            if (targetPitch !in ComposerView.MIN_P..ComposerView.MAX_P) {
                return@mapNotNull null
            }

            note.copy(pitch = targetPitch, group = -1, locked = false)
        }
    }
}

package com.harmonylab

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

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
 * Usa la escala para definir el intervalo y la progresión real del piano roll
 * para escoger notas compatibles con cada acorde. Solo genera copias de la
 * melodía seleccionada: nunca altera las notas originales ni los acordes.
 */
object MelodyHarmonizer {
    private val majorScale = intArrayOf(0, 2, 4, 5, 7, 9, 11)

    private data class ChordWindow(
        val start: Float,
        val end: Float,
        val pitchClasses: Set<Int>
    )

    private data class Candidate(val pitch: Int, val localCost: Double)

    fun generate(
        melody: List<NoteEvent>,
        keyIndex: Int,
        interval: HarmonyInterval,
        composition: List<NoteEvent>
    ): List<NoteEvent> {
        if (melody.isEmpty()) return emptyList()

        val tonic = ((keyIndex.coerceIn(0, 11) * 7) % 12)
        val scalePitches = buildList {
            for (octave in -2..12) {
                for (degree in majorScale) {
                    val pitch = octave * 12 + tonic + degree
                    if (pitch in ComposerView.MIN_P..ComposerView.MAX_P) add(pitch)
                }
            }
        }

        // Los acordes se almacenan como grupos positivos; las voces generadas
        // usan group=-1 y las notas melódicas normales group=0.
        val chords = composition
            .filter { it.group > 0 }
            .groupBy { it.group }
            .values
            .map { group ->
                ChordWindow(
                    start = group.minOf { it.start },
                    end = group.maxOf { it.start + it.length },
                    pitchClasses = group.map { ((it.pitch % 12) + 12) % 12 }.toSet()
                )
            }

        val orderedMelody = melody
            .filter { it.group == 0 }
            .sortedWith(compareBy<NoteEvent> { it.start }.thenBy { it.pitch })
        if (orderedMelody.isEmpty()) return emptyList()

        val expectedPitches = orderedMelody.map { note ->
            val sourceDegreeIndex = scalePitches.indexOfLast { it <= note.pitch }
            if (sourceDegreeIndex < 0) return@map null
            val chromaticAlteration = note.pitch - scalePitches[sourceDegreeIndex]
            val targetIndex = sourceDegreeIndex + interval.diatonicSteps
            scalePitches.getOrNull(targetIndex)?.plus(chromaticAlteration)
        }
        if (expectedPitches.all { it == null }) return emptyList()

        val candidateLists = orderedMelody.mapIndexed { index, note ->
            val expected = expectedPitches[index] ?: note.pitch
            val activeChord = chords
                .mapNotNull { chord ->
                    val overlap = max(
                        0f,
                        min(note.start + note.length, chord.end) - max(note.start, chord.start)
                    )
                    if (overlap > 0f) chord to overlap else null
                }
                .maxByOrNull { it.second }
                ?.first

            val possible = linkedSetOf<Int>()
            scalePitches.filterTo(possible) { abs(it - expected) <= 7 }
            possible.add(expected)
            if (activeChord != null) {
                for (pc in activeChord.pitchClasses) {
                    for (octave in -1..9) {
                        val pitch = octave * 12 + pc
                        if (pitch in ComposerView.MIN_P..ComposerView.MAX_P &&
                            abs(pitch - expected) <= 7) possible.add(pitch)
                    }
                }
            }

            possible
                .filter { it in ComposerView.MIN_P..ComposerView.MAX_P }
                .map { pitch ->
                    val distanceFromInterval = abs(pitch - expected).toDouble()
                    val nonChordPenalty = if (
                        activeChord != null &&
                        (((pitch % 12) + 12) % 12) !in activeChord.pitchClasses
                    ) 4.0 else 0.0
                    Candidate(pitch, distanceFromInterval * 1.35 + nonChordPenalty)
                }
                .ifEmpty {
                    listOf(Candidate(expected.coerceIn(ComposerView.MIN_P, ComposerView.MAX_P), 0.0))
                }
        }

        // Programación dinámica: conserva el intervalo elegido, pero evita
        // saltos innecesarios y favorece notas del acorde que suena en ese momento.
        val costs = candidateLists.map { DoubleArray(it.size) { Double.POSITIVE_INFINITY } }
        val previous = candidateLists.map { IntArray(it.size) { -1 } }

        for (i in candidateLists.indices) {
            for (j in candidateLists[i].indices) {
                val current = candidateLists[i][j]
                if (i == 0) {
                    costs[i][j] = current.localCost
                } else {
                    val expectedMotion = (expectedPitches[i] ?: current.pitch) -
                        (expectedPitches[i - 1] ?: orderedMelody[i - 1].pitch)
                    for (k in candidateLists[i - 1].indices) {
                        val prior = candidateLists[i - 1][k]
                        val actualMotion = current.pitch - prior.pitch
                        val motionCost = abs(actualMotion - expectedMotion) * 0.35 +
                            max(0, abs(actualMotion) - 7) * 0.25
                        val total = costs[i - 1][k] + current.localCost + motionCost
                        if (total < costs[i][j]) {
                            costs[i][j] = total
                            previous[i][j] = k
                        }
                    }
                }
            }
        }

        val chosen = IntArray(candidateLists.size)
        var best = costs.last().indices.minByOrNull { costs.last()[it] } ?: 0
        for (i in candidateLists.indices.reversed()) {
            chosen[i] = candidateLists[i][best].pitch
            best = if (i > 0) previous[i][best].coerceAtLeast(0) else 0
        }

        return orderedMelody.mapIndexedNotNull { index, note ->
            val pitch = chosen[index]
            if (pitch !in ComposerView.MIN_P..ComposerView.MAX_P) null
            else note.copy(pitch = pitch, group = -1, locked = false)
        }
    }
}

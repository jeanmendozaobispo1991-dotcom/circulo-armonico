package com.harmonylab

/**
 * Intervalos contados en GRADOS de la escala, no en semitonos.
 * "Tercera arriba" = sumar 2 grados: I→III, II→IV, III→V, IV→VI, V→VII, VI→I, VII→II.
 * Así cada tercera sale mayor o menor según lo que dicte la escala.
 */
enum class HarmonyInterval(val label: String, val diatonicSteps: Int) {
    THIRD_UP("Tercera arriba (+2 grados)", 2),
    THIRD_DOWN("Tercera abajo (−2 grados)", -2),
    FOURTH_UP("Cuarta arriba (+3 grados)", 3),
    FOURTH_DOWN("Cuarta abajo (−3 grados)", -3),
    FIFTH_UP("Quinta arriba (+4 grados)", 4),
    FIFTH_DOWN("Quinta abajo (−4 grados)", -4),
    SIXTH_UP("Sexta arriba (+5 grados)", 5),
    SIXTH_DOWN("Sexta abajo (−5 grados)", -5),
    OCTAVE_UP("Octava arriba (+7 grados)", 7),
    OCTAVE_DOWN("Octava abajo (−7 grados)", -7)
}

/**
 * Armonización basada solo en la escala mayor de la tonalidad y sus grados.
 *
 * Para cada nota de la melodía:
 *  1. Se busca su grado en la escala (I–VII) y su octava.
 *  2. Se suman los grados del intervalo elegido, dando la vuelta a la escala
 *     cuando se pasa del VII al I (cambiando de octava).
 *  3. La nota resultante es SIEMPRE una nota de la escala.
 *
 * No se miran los acordes del piano roll ni se "corrige" nada hacia ellos:
 * el resultado depende únicamente de la tonalidad, el grado y el intervalo.
 *
 * Si la melodía tiene una nota fuera de la escala (cromática), se armoniza
 * desde el grado inmediatamente inferior y se le aplica la misma alteración,
 * para que la segunda voz siga el mismo movimiento cromático.
 *
 * El índice de tonalidad sigue el orden del círculo de quintas de ComposerView:
 * C, G, D, A, E, B, F♯, D♭, A♭, E♭, B♭, F.
 */
object MelodyHarmonizer {
    /** Semitonos de cada grado (I..VII) sobre la tónica en la escala mayor. */
    private val majorScale = intArrayOf(0, 2, 4, 5, 7, 9, 11)

    /** Tónica (0..11) de la tonalidad mayor en la posición del círculo de quintas. */
    fun tonicOf(keyIndex: Int): Int = (keyIndex.coerceIn(0, 11) * 7) % 12

    /** Grado (0 = I .. 6 = VII) de un tono, o -1 si no pertenece a la escala. */
    fun degreeOf(pitch: Int, keyIndex: Int): Int {
        val rel = Math.floorMod(pitch - tonicOf(keyIndex), 12)
        return majorScale.indexOf(rel)
    }

    fun generate(
        melody: List<NoteEvent>,
        keyIndex: Int,
        interval: HarmonyInterval
    ): List<NoteEvent> {
        val tonic = tonicOf(keyIndex)

        return melody
            .filter { it.group == 0 }
            .sortedWith(compareBy<NoteEvent> { it.start }.thenBy { it.pitch })
            .mapNotNull { note ->
                // Posición de la nota respecto a la tónica, en semitonos.
                val fromTonic = note.pitch - tonic
                val octave = Math.floorDiv(fromTonic, 12)
                val within = Math.floorMod(fromTonic, 12)

                // Grado de la escala igual o inmediatamente inferior a la nota.
                val degree = majorScale.indexOfLast { it <= within }
                val alteration = within - majorScale[degree] // 0 si es diatónica

                // Sumar grados con vuelta de escala (VII + 1 = I de la octava siguiente).
                val targetAbs = octave * 7 + degree + interval.diatonicSteps
                val targetOctave = Math.floorDiv(targetAbs, 7)
                val targetDegree = Math.floorMod(targetAbs, 7)

                val pitch = tonic + targetOctave * 12 + majorScale[targetDegree] + alteration
                if (pitch !in ComposerView.MIN_P..ComposerView.MAX_P) null
                else note.copy(pitch = pitch, group = -1, locked = false)
            }
    }
}

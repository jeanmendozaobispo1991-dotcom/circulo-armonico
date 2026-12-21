package com.harmonylab

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Tipo de segunda voz. Solo consonancias imperfectas (3ª y 6ª): son las que la
 * teoría permite encadenar en paralelo. 5ª y 8ª paralelas están prohibidas, por
 * eso no se ofrecen como modo de armonización.
 */
enum class HarmonyInterval(val label: String, val diatonicSteps: Int) {
    THIRD_UP("Terceras arriba", 2),
    THIRD_DOWN("Terceras abajo", -2),
    SIXTH_UP("Sextas arriba", 5),
    SIXTH_DOWN("Sextas abajo", -5);

    val up: Boolean get() = diatonicSteps > 0
}

/** Clasificación de cada nota de la melodía respecto al acorde que suena. */
enum class NoteRole(val label: String) {
    CHORD_TONE("nota real"),
    PASSING("nota de paso"),
    NEIGHBOR("bordadura"),
    APPOGGIATURA("apoyatura"),
    ANTICIPATION("anticipación"),
    OTHER_NON_CHORD("nota extraña"),
    NO_CHORD("sin acorde")
}

/**
 * Armonizador de una segunda voz basado en teoría musical.
 *
 * Presupone que la melodía se escribió sobre una progresión de acordes ya
 * colocada en el piano roll (grupos con group > 0).
 *
 * CRITERIOS (en orden de aplicación):
 *
 *  1. Armonía diatónica: la tonalidad mayor define la escala y sus grados I–VII.
 *     Los intervalos se cuentan en grados de la escala, nunca en semitonos fijos.
 *
 *  2. Acorde vigente: para cada nota se toma el acorde que más tiempo suena
 *     bajo ella y se identifica su fundamental y su grado (I, ii, iii, IV, V, vi, vii°).
 *
 *  3. Nota real / nota extraña: si la nota de la melodía pertenece al acorde es
 *     nota real; si no, es nota extraña (de paso, bordadura, apoyatura o
 *     anticipación), según cómo llega, cómo sale y si cae en tiempo fuerte.
 *
 *  4. Notas reales: la segunda voz toma OTRA nota del mismo acorde, en la
 *     dirección elegida. Primero la 3ª/6ª diatónica si es nota del acorde; si no,
 *     la nota del acorde más cercana a esa 3ª/6ª (a igual distancia, primero la
 *     consonancia imperfecta y luego la 4ª/5ª, válidas entre voces superiores).
 *
 *  5. Notas extrañas: 3ª o 6ª diatónica paralela a la melodía (paralelismo de
 *     terceras/sextas), como se armonizan las notas de paso y bordaduras.
 *
 *  6. Conducción de voces: se rechaza todo candidato que produzca 5ª u 8ª
 *     paralelas, unísono, 2ª/7ª/tritono con la melodía en tiempo fuerte, o un
 *     salto mayor de una 6ª en la segunda voz; se pasa al siguiente candidato.
 *
 *  7. Sensible: sobre V o vii° la sensible no se duplica; si la segunda voz
 *     tenía la sensible y el acorde siguiente es I, resuelve subiendo a la tónica.
 *
 *  8. Sin acorde debajo: se usa solo la escala (3ª/6ª diatónica).
 *
 * Nunca se modifican la melodía ni los acordes: solo se añaden notas nuevas.
 */
object MelodyHarmonizer {
    /** Semitonos de cada grado (I..VII) sobre la tónica en la escala mayor. */
    private val majorScale = intArrayOf(0, 2, 4, 5, 7, 9, 11)
    private val romanDegrees = arrayOf("I", "ii", "iii", "IV", "V", "vi", "vii°")

    private const val EPS = 0.001f

    /** Tónica (0..11) de la tonalidad mayor en la posición del círculo de quintas. */
    fun tonicOf(keyIndex: Int): Int = (keyIndex.coerceIn(0, 11) * 7) % 12

    private fun pc(p: Int): Int = Math.floorMod(p, 12)

    /** Grado (0 = I .. 6 = VII) de una clase de altura, o -1 si es cromática. */
    private fun degreeOfPc(pitchClass: Int, tonic: Int): Int =
        majorScale.indexOf(Math.floorMod(pitchClass - tonic, 12))

    /** Mueve una nota los grados indicados dentro de la escala (con vuelta de octava). */
    fun diatonicShift(pitch: Int, tonic: Int, steps: Int): Int {
        val fromTonic = pitch - tonic
        val octave = Math.floorDiv(fromTonic, 12)
        val within = Math.floorMod(fromTonic, 12)
        val degree = majorScale.indexOfLast { it <= within }
        val alteration = within - majorScale[degree] // 0 si la nota es diatónica
        val targetAbs = octave * 7 + degree + steps
        return tonic + Math.floorDiv(targetAbs, 7) * 12 +
            majorScale[Math.floorMod(targetAbs, 7)] + alteration
    }

    // ---------- Acordes ----------

    private class Chord(
        val start: Float,
        val end: Float,
        val pitchClasses: Set<Int>,
        val root: Int,          // clase de altura de la fundamental
        val degree: Int         // 0..6, o -1 si el acorde no es diatónico
    ) {
        fun name(): String = if (degree >= 0) romanDegrees[degree] else "acorde cromático"
    }

    /** Fundamental de una tríada: la nota que tiene 3ª y 5ª encima dentro del acorde. */
    private fun findRoot(pcs: Set<Int>, lowestPc: Int): Int {
        for (r in pcs) {
            val hasThird = pcs.contains(pc(r + 3)) || pcs.contains(pc(r + 4))
            val hasFifth = pcs.contains(pc(r + 6)) || pcs.contains(pc(r + 7))
            if (hasThird && hasFifth) return r
        }
        return lowestPc
    }

    private fun readChords(composition: List<NoteEvent>, tonic: Int): List<Chord> =
        composition
            .filter { it.group > 0 }
            .groupBy { it.group }
            .values
            .map { notes ->
                val pcs = notes.map { pc(it.pitch) }.toSet()
                val root = findRoot(pcs, pc(notes.minOf { it.pitch }))
                Chord(
                    start = notes.minOf { it.start },
                    end = notes.maxOf { it.start + it.length },
                    pitchClasses = pcs,
                    root = root,
                    degree = degreeOfPc(root, tonic)
                )
            }
            .sortedBy { it.start }

    /** Acorde que suena más tiempo bajo la nota. */
    private fun chordUnder(note: NoteEvent, chords: List<Chord>): Chord? =
        chords
            .map { c ->
                val overlap = min(note.start + note.length, c.end) - max(note.start, c.start)
                c to overlap
            }
            .filter { it.second > EPS }
            .maxByOrNull { it.second }
            ?.first

    // ---------- Métrica ----------

    /** Compás de 4/4: tiempos 1 y 3 son fuertes. */
    private fun isStrongBeat(start: Float): Boolean {
        val r = start % 2f
        return r < EPS || r > 2f - EPS
    }

    // ---------- Clasificación de notas ----------

    private fun classify(
        i: Int,
        melody: List<NoteEvent>,
        chordsPerNote: List<Chord?>
    ): NoteRole {
        val chord = chordsPerNote[i] ?: return NoteRole.NO_CHORD
        val note = melody[i]
        if (chord.pitchClasses.contains(pc(note.pitch))) return NoteRole.CHORD_TONE

        val prev = melody.getOrNull(i - 1)
        val next = melody.getOrNull(i + 1)
        val inMotion = prev?.let { note.pitch - it.pitch }
        val outMotion = next?.let { it.pitch - note.pitch }
        val stepIn = inMotion != null && abs(inMotion) in 1..2
        val stepOut = outMotion != null && abs(outMotion) in 1..2

        // Anticipación: adelanta la nota siguiente, que es real en el acorde siguiente.
        val nextChord = chordsPerNote.getOrNull(i + 1)
        if (next != null && outMotion == 0 && nextChord != null && nextChord !== chord &&
            nextChord.pitchClasses.contains(pc(next.pitch))
        ) return NoteRole.ANTICIPATION

        if (stepIn && stepOut) {
            // Mismo sentido = de paso; vuelve a la nota de partida = bordadura.
            return if ((inMotion!! > 0) == (outMotion!! > 0)) NoteRole.PASSING
            else NoteRole.NEIGHBOR
        }
        // Apoyatura: en tiempo fuerte, llega por salto (o sin preparación) y resuelve por grado.
        if (isStrongBeat(note.start) && stepOut) return NoteRole.APPOGGIATURA
        return NoteRole.OTHER_NON_CHORD
    }

    // ---------- Reglas de conducción de voces ----------

    /** Intervalo armónico simple en semitonos (0..11) entre las dos voces. */
    private fun simpleInterval(a: Int, b: Int): Int = Math.floorMod(abs(a - b), 12)

    private fun isPerfect(interval: Int): Boolean = interval == 0 || interval == 7

    /** Disonancias con la melodía: 2ª, 7ª o tritono. */
    private fun isDissonant(interval: Int): Boolean =
        interval == 1 || interval == 2 || interval == 10 || interval == 11 || interval == 6

    private class Pair2(val melody: Int, val harmony: Int)

    private fun violatesRules(
        melodyPitch: Int,
        candidate: Int,
        previous: Pair2?,
        strong: Boolean,
        mode: HarmonyInterval
    ): Boolean {
        // La voz debe quedar en la dirección elegida y nunca en unísono.
        if (mode.up && candidate <= melodyPitch) return true
        if (!mode.up && candidate >= melodyPitch) return true
        // Distancia máxima: una 6ª mayor en modo 3ª, una 8ª en modo 6ª.
        val span = abs(candidate - melodyPitch)
        if (span > (if (abs(mode.diatonicSteps) == 2) 9 else 12)) return true

        val interval = simpleInterval(melodyPitch, candidate)
        if (interval == 0) return true                       // 8ª / unísono
        if (strong && isDissonant(interval)) return true      // disonancia en tiempo fuerte

        if (previous != null) {
            val prevInterval = simpleInterval(previous.melody, previous.harmony)
            val mMotion = melodyPitch - previous.melody
            val hMotion = candidate - previous.harmony
            // 5ª u 8ª paralelas (o directas por movimiento similar).
            if (isPerfect(interval) && isPerfect(prevInterval) && prevInterval == interval &&
                mMotion != 0 && hMotion != 0 && (mMotion > 0) == (hMotion > 0)
            ) return true
            // Saltos mayores de una 6ª en la segunda voz.
            if (abs(hMotion) > 9) return true
        }
        return false
    }

    // ---------- Armonización ----------

    fun generate(
        melody: List<NoteEvent>,
        keyIndex: Int,
        mode: HarmonyInterval,
        composition: List<NoteEvent>
    ): List<NoteEvent> = analyze(melody, keyIndex, mode, composition).map { it.note }

    /** Resultado con la regla que produjo cada nota (útil para mostrar o depurar). */
    class HarmonyResult(val sourcePitch: Int, val note: NoteEvent, val role: NoteRole, val chord: String, val rule: String)

    fun analyze(
        melody: List<NoteEvent>,
        keyIndex: Int,
        mode: HarmonyInterval,
        composition: List<NoteEvent>
    ): List<HarmonyResult> {
        val tonic = tonicOf(keyIndex)
        val leadingTone = pc(tonic + 11)
        val chords = readChords(composition, tonic)

        val ordered = melody
            .filter { it.group == 0 }
            .sortedWith(compareBy<NoteEvent> { it.start }.thenBy { it.pitch })
        if (ordered.isEmpty()) return emptyList()

        val chordsPerNote = ordered.map { chordUnder(it, chords) }
        val results = ArrayList<HarmonyResult>()
        var previous: Pair2? = null
        var previousChord: Chord? = null

        for (i in ordered.indices) {
            val note = ordered[i]
            val chord = chordsPerNote[i]
            val role = classify(i, ordered, chordsPerNote)
            val strong = isStrongBeat(note.start)
            val diatonicTarget = diatonicShift(note.pitch, tonic, mode.diatonicSteps)

            // Lista de candidatos en orden de preferencia teórica, con su regla.
            val candidates = ArrayList<kotlin.Pair<Int, String>>()

            // Regla 7: resolución de la sensible (V/vii° → I).
            val prevHarmony = previous?.harmony
            if (prevHarmony != null && chord != null && previousChord != null &&
                pc(prevHarmony) == leadingTone &&
                (previousChord.degree == 4 || previousChord.degree == 6) &&
                previousChord !== chord && chord.degree == 0
            ) {
                candidates.add((prevHarmony + 1) to "sensible resuelve a la tónica")
            }

            if (role == NoteRole.CHORD_TONE && chord != null) {
                // Regla 4: otra nota del mismo acorde.
                val chordTones = ArrayList<Int>()
                for (p in (note.pitch - 12)..(note.pitch + 12)) {
                    if (p != note.pitch && chord.pitchClasses.contains(pc(p))) chordTones.add(p)
                }
                if (chord.pitchClasses.contains(pc(diatonicTarget))) {
                    candidates.add(diatonicTarget to "nota del acorde a distancia de ${label(mode)}")
                }
                // Si la 3ª/6ª no es del acorde: la nota del acorde más cercana a ella,
                // en la misma dirección. A igual distancia, primero la consonancia
                // imperfecta (3ª/6ª) y luego la perfecta (4ª/5ª entre voces superiores).
                chordTones
                    .filter { simpleInterval(note.pitch, it) in setOf(3, 4, 5, 7, 8, 9) }
                    .sortedWith(
                        compareBy<Int> { abs(it - diatonicTarget) }
                            .thenBy { if (simpleInterval(note.pitch, it) in setOf(3, 4, 8, 9)) 0 else 1 }
                    )
                    .forEach { p ->
                        val kind = when (simpleInterval(note.pitch, p)) {
                            3, 4 -> "3ª"
                            5 -> "4ª"
                            7 -> "5ª"
                            else -> "6ª"
                        }
                        candidates.add(p to "${label(mode)} no es del acorde: nota del acorde más cercana ($kind)")
                    }
            } else {
                // Reglas 5 y 8: paralelismo diatónico de 3ª/6ª.
                candidates.add(diatonicTarget to "${label(mode)} diatónica paralela")
            }
            // Último recurso: la nota de la escala (siempre consonancia imperfecta).
            candidates.add(diatonicTarget to "${label(mode)} diatónica")

            // Regla 7 (no duplicar la sensible sobre V/vii°) y regla 6 (conducción de voces).
            val leadingInMelody = pc(note.pitch) == leadingTone
            val valid = candidates.filter { (p, _) ->
                p in ComposerView.MIN_P..ComposerView.MAX_P &&
                    !(leadingInMelody && pc(p) == leadingTone) &&
                    !violatesRules(note.pitch, p, previous, strong, mode)
            }

            // Los candidatos ya están en orden de preferencia teórica: el primero válido.
            val chosen = valid.firstOrNull() ?: continue // ninguno cumple: silencio

            val harmonyNote = note.copy(pitch = chosen.first, group = -1, locked = false)
            results.add(
                HarmonyResult(note.pitch, harmonyNote, role, chord?.name() ?: "—", chosen.second)
            )
            previous = Pair2(note.pitch, chosen.first)
            previousChord = chord
        }
        return results
    }

    private fun label(mode: HarmonyInterval): String =
        if (abs(mode.diatonicSteps) == 2) "3ª" else "6ª"
}

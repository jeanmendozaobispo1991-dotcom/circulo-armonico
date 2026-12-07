package com.harmonylab

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.*

/**
 * Sintetizador de piano (síntesis aditiva). No es un piano grabado, pero tiene
 * ataque suave, armónicos, cuerdas ligeramente desafinadas y una caída natural
 * (los graves duran más que los agudos).
 *
 * Baja latencia:
 *  - Las notas tocadas con el dedo van a UN solo flujo de audio que queda abierto
 *    (modo de baja latencia de Android), en vez de crear un AudioTrack por nota.
 *  - Se usa la frecuencia de muestreo nativa del teléfono, para que Android no
 *    tenga que convertirla (eso le quita la ruta rápida de audio).
 *  - Las notas se pre-calculan en segundo plano al abrir la app.
 */
object PianoSynth {
    /** Frecuencia nativa del dispositivo (normalmente 48000). */
    private val SR: Int = try {
        AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC)
            .takeIf { it in 22050..96000 } ?: 48000
    } catch (e: Exception) { 48000 }

    private const val RELEASE = 0.3f   // segundos que tarda en apagarse una nota al terminar
    private const val TAP_HOLD = 1.3f
    private const val TAP_REL = 0.7f
    private const val PREWARM_LOW = 36
    private const val PREWARM_HIGH = 96

    private val cache = ConcurrentHashMap<Int, FloatArray>()

    private const val CHUNK = 512

    private fun lowLatencyTrack(bufBytes: Int): AudioTrack =
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SR)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(bufBytes)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

    private fun minBufBytes(): Int = max(
        AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT),
        CHUNK * 2
    )

    // ---------- Motor en vivo (notas tocadas con el dedo) ----------

    private class Voice(val buf: FloatArray) { var pos = 0 }

    private val incoming = ConcurrentLinkedQueue<FloatArray>()
    private val lock = Object()
    @Volatile private var engineThread: Thread? = null
    @Volatile private var prewarmed = false
    private const val MAX_VOICES = 16
    private const val IDLE_PAUSE_SEC = 8

    /** Llamar al abrir la app: abre el audio y pre-calcula las notas. */
    fun warmUp() {
        ensureEngine()
        if (prewarmed) return
        prewarmed = true
        Thread({
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            } catch (e: Exception) { }
            // Primero la zona central (la más usada), luego hacia los extremos
            val order = (PREWARM_LOW..PREWARM_HIGH).sortedBy { abs(it - 64) }
            for (m in order) tapNote(m)
        }, "HarmonyLabPrewarm").start()
    }

    private fun tapNote(m: Int): FloatArray = cache.getOrPut(m) { renderNote(m, TAP_HOLD, TAP_REL) }

    private fun ensureEngine() {
        if (engineThread != null) return
        synchronized(this) {
            if (engineThread != null) return
            val t = Thread({ engineLoop() }, "HarmonyLabLive")
            engineThread = t
            t.start()
        }
    }

    private fun engineLoop() {
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
        } catch (e: Exception) { }
        var track: AudioTrack? = null
        try {
            track = lowLatencyTrack(minBufBytes())
            val voices = ArrayList<Voice>()
            val mix = FloatArray(CHUNK)
            val out = ShortArray(CHUNK)
            var idleFrames = 0L
            var playing = false
            while (true) {
                // Nada que tocar por un rato: pausar y dormir hasta la próxima nota
                if (voices.isEmpty() && incoming.isEmpty() &&
                    (!playing || idleFrames > IDLE_PAUSE_SEC.toLong() * SR)) {
                    if (playing) {
                        track.pause()
                        track.flush()
                        playing = false
                    }
                    synchronized(lock) {
                        while (incoming.isEmpty()) lock.wait()
                    }
                }
                while (true) {
                    val b = incoming.poll() ?: break
                    if (voices.size >= MAX_VOICES) voices.removeAt(0)
                    voices.add(Voice(b))
                }
                if (!playing) {
                    track.play()
                    playing = true
                }
                java.util.Arrays.fill(mix, 0f)
                val it = voices.iterator()
                while (it.hasNext()) {
                    val v = it.next()
                    val n = min(CHUNK, v.buf.size - v.pos)
                    for (i in 0 until n) mix[i] += v.buf[v.pos + i]
                    v.pos += n
                    if (v.pos >= v.buf.size) it.remove()
                }
                idleFrames = if (voices.isEmpty()) idleFrames + CHUNK else 0
                for (i in 0 until CHUNK) {
                    var x = mix[i]
                    // Limitador suave: evita saturar cuando se juntan muchas notas
                    if (x > 0.9f) x = 0.9f + 0.1f * tanh((x - 0.9f) / 0.1f)
                    else if (x < -0.9f) x = -0.9f + 0.1f * tanh((x + 0.9f) / 0.1f)
                    out[i] = (x * 32767f).toInt().coerceIn(-32767, 32767).toShort()
                }
                var off = 0
                while (off < CHUNK) {
                    val w = track.write(out, off, CHUNK - off)
                    if (w < 0) throw IllegalStateException("write $w")
                    off += w
                }
            }
        } catch (e: Throwable) {
        } finally {
            try { track?.stop() } catch (e: Exception) { }
            try { track?.release() } catch (e: Exception) { }
            incoming.clear()
            engineThread = null
        }
    }

    private fun enqueue(buf: FloatArray) {
        ensureEngine()
        incoming.add(buf)
        synchronized(lock) { lock.notifyAll() }
    }

    /**
     * Secuencia en reproducción. Usa un flujo de audio continuo para poder cambiar
     * el contenido del loop, sin cortes, cuando termina cada vuelta.
     */
    class Sequence(private val firstBuf: ShortArray, private val firstBpm: Int, val isLoop: Boolean) {
        private class Seg(val start: Long, val frames: Int, val bpm: Int)

        private val track: AudioTrack
        private val segs = ArrayList<Seg>()
        @Volatile private var pending: ShortArray? = null
        @Volatile private var pendingBpm = firstBpm
        @Volatile private var running = true
        @Volatile private var doneWriting = false
        @Volatile private var released = false
        @Volatile private var totalWritten = 0L

        init {
            // ~40 ms de colchón: suficiente para no cortarse, poco para no atrasarse
            val bufBytes = max(minBufBytes() * 2, (SR / 25) * 2)
            track = lowLatencyTrack(bufBytes)
            synchronized(segs) { segs.add(Seg(0L, firstBuf.size, firstBpm)) }
        }

        fun start() {
            track.play()
            Thread({ pump() }, "HarmonyLabPlayer").start()
        }

        /** Nuevo contenido del loop: entra al terminar la vuelta actual. */
        fun queue(shorts: ShortArray, bpm: Int) {
            pendingBpm = bpm
            pending = shorts
        }

        private fun pump() {
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
            } catch (e: Exception) { }
            var buf = firstBuf
            var pos = 0
            try {
                while (running) {
                    val n = min(CHUNK, buf.size - pos)
                    val w = track.write(buf, pos, n)
                    if (w < 0) break
                    pos += w
                    totalWritten += w
                    if (pos >= buf.size) {
                        if (!isLoop) {
                            doneWriting = true
                            break
                        }
                        val p = pending
                        if (p != null) {
                            pending = null
                            buf = p
                            val sb = pendingBpm
                            synchronized(segs) { segs.add(Seg(totalWritten, p.size, sb)) }
                        }
                        pos = 0
                    }
                }
                // Sin loop: esperar a que termine de sonar lo ya escrito
                if (doneWriting) {
                    while (running && track.playbackHeadPosition < totalWritten) Thread.sleep(20)
                }
            } catch (e: Exception) {
            } finally {
                released = true
                try { track.stop() } catch (e: Exception) { }
                try { track.release() } catch (e: Exception) { }
            }
        }

        /** Posición actual en pulsos, leída del audio real (sincronía exacta). */
        fun beat(): Float {
            if (released) return 0f
            val head = track.playbackHeadPosition.toLong()
            var seg: Seg? = null
            synchronized(segs) { for (s in segs) if (s.start <= head) seg = s }
            val sg = seg ?: return 0f
            val f = if (isLoop) (head - sg.start) % sg.frames
                    else min(head - sg.start, sg.frames.toLong())
            return f.toFloat() / SR * sg.bpm / 60f
        }

        fun finished(): Boolean {
            if (isLoop || !doneWriting) return false
            return released || track.playbackHeadPosition >= totalWritten
        }

        fun release() {
            running = false
            try { track.pause() } catch (e: Exception) { }
            try { track.flush() } catch (e: Exception) { }
        }
    }

    /** Una sola nota (al tocar con el dedo). */
    fun play(midi: Int) = playChord(intArrayOf(midi))

    /** Varias notas exactamente al mismo tiempo (acordes). */
    fun playChord(midis: IntArray) {
        if (midis.isEmpty()) return
        ensureEngine()
        // Nota ya calculada (lo normal tras abrir la app): sale al instante
        val ready = midis.map { cache[it] }
        if (ready.all { it != null }) {
            enqueue(mixChord(ready.map { it!! }))
            return
        }
        Thread({
            try {
                enqueue(mixChord(midis.map { tapNote(it) }))
            } catch (e: Exception) { }
        }, "HarmonyLabRender").start()
    }

    /** Mezcla las notas de un acorde y baja el volumen si satura (como antes). */
    private fun mixChord(bufs: List<FloatArray>): FloatArray {
        if (bufs.size == 1) return bufs[0]
        val len = bufs.maxOf { it.size }
        val mix = FloatArray(len)
        for (b in bufs) for (i in b.indices) mix[i] += b[i]
        var peak = 0f
        for (v in mix) peak = max(peak, abs(v))
        if (peak > 0.92f) {
            val s = 0.92f / peak
            for (i in mix.indices) mix[i] *= s
        }
        return mix
    }

    /**
     * Renderiza todo el piano roll con la duración real de cada nota según el BPM.
     * Es pesado: llamar desde un hilo secundario.
     */
    fun renderSequence(notes: List<NoteEvent>, bpm: Int, loop: Boolean): ShortArray? {
        if (notes.isEmpty() && !loop) return null
        val spb = 60.0 / bpm
        var endBeat = 0f
        for (n in notes) endBeat = max(endBeat, n.start + n.length)

        val frames: Int
        if (loop) {
            val loopBeats = max(4f, ceil(endBeat / 4f) * 4f)
            frames = (loopBeats * spb * SR).toInt()
        } else {
            frames = ((endBeat * spb + RELEASE + 0.1) * SR).toInt()
        }
        if (frames <= 0) return null

        val mix = FloatArray(frames)
        // Notas iguales (mismo tono y duración) se calculan una sola vez
        val local = HashMap<Long, FloatArray>()
        for (n in notes) {
            val hold = (n.length * spb).toFloat()
            val key = (n.pitch.toLong() shl 32) or (hold * 10000f).roundToLong()
            val buf = local.getOrPut(key) { seqCache.get(key) ?: renderNote(n.pitch, hold, RELEASE).also { seqCache.put(key, it) } }
            val s0 = (n.start * spb * SR).toInt()
            for (i in buf.indices) {
                var idx = s0 + i
                if (idx >= frames) {
                    if (loop) idx %= frames else break
                }
                mix[idx] += buf[i]
            }
        }
        return toShorts(mix)
    }

    fun createSequence(shorts: ShortArray, bpm: Int, loop: Boolean): Sequence =
        Sequence(shorts, bpm, loop)

    // ---------- Síntesis ----------

    /** Una nota: se mantiene holdSec segundos y luego se apaga en relSec. */
    private fun renderNote(midi: Int, holdSec: Float, relSec: Float): FloatArray {
        val hold = max(holdSec, 0.05f)
        val total = ((hold + relSec) * SR).toInt()
        val out = FloatArray(total)

        // Forma de volumen: ataque suave y apagado final
        val shape = FloatArray(total)
        val holdN = min((hold * SR).toInt(), total)
        val att = max(1, (0.004 * SR).toInt())
        val relN = total - holdN
        for (i in 0 until total) {
            var g = 1f
            if (i < att) g = i.toFloat() / att
            if (i >= holdN && relN > 0) {
                val r = 1f - (i - holdN).toFloat() / relN
                g *= r * r
            }
            shape[i] = g
        }

        val f0 = 440.0 * 2.0.pow((midi - 69) / 12.0)
        // Los graves se sostienen más que los agudos
        val tau = (2.4 * 2.0.pow((60 - midi) / 30.0)).coerceIn(0.9, 6.0)
        val inharm = 0.0001 * exp((midi - 60) / 18.0)
        val amps = doubleArrayOf(1.0, 0.62, 0.38, 0.24, 0.14, 0.09, 0.06)
        val nyquist = SR * 0.45

        for (k in 1..7) {
            val fk = f0 * k * sqrt(1.0 + inharm * k * k)
            if (fk > nyquist) break
            val tauK = tau / (1.0 + 0.7 * (k - 1))
            val decay = exp(-1.0 / (tauK * SR))
            // Los dos primeros armónicos llevan dos "cuerdas" casi iguales: da cuerpo
            val mults = if (k <= 2) doubleArrayOf(1.0, 1.0007) else doubleArrayOf(1.0)
            val sAmp = if (k <= 2) doubleArrayOf(0.6, 0.5) else doubleArrayOf(1.0)
            for (s in mults.indices) {
                val w = 2.0 * PI * fk * mults[s] / SR
                val cw = cos(w)
                val sw = sin(w)
                var x = 0.0
                var y = 1.0
                var env = amps[k - 1] * sAmp[s] * 0.2
                for (i in 0 until total) {
                    out[i] += (x * env).toFloat() * shape[i]
                    val nx = x * cw + y * sw
                    val ny = y * cw - x * sw
                    x = nx
                    y = ny
                    env *= decay
                }
            }
        }
        return out
    }

    private fun toShorts(mix: FloatArray): ShortArray {
        var peak = 0f
        for (v in mix) peak = max(peak, abs(v))
        val scale = if (peak > 0.92f) 0.92f / peak else 1f
        return ShortArray(mix.size) {
            (mix[it] * scale * 32767f).toInt().coerceIn(-32767, 32767).toShort()
        }
    }

    /** Notas de la secuencia ya calculadas, para que darle Play otra vez sea rápido. */
    private val seqCache = object {
        private val map = LinkedHashMap<Long, FloatArray>(64, 0.75f, true)
        private var total = 0L
        private val limit = 6_000_000L   // muestras (~24 MB como máximo)
        @Synchronized fun get(k: Long): FloatArray? = map[k]
        @Synchronized fun put(k: Long, v: FloatArray) {
            if (v.size > limit / 4) return
            map.put(k, v)?.let { total -= it.size }
            total += v.size
            val it = map.entries.iterator()
            while (total > limit && it.hasNext()) {
                val e = it.next()
                if (e.key == k) continue
                total -= e.value.size
                it.remove()
            }
        }
    }
}

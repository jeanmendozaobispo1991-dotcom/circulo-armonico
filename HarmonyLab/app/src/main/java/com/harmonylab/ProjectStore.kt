package com.harmonylab

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class ProjectData(
    val bpm: Int,
    val gridIdx: Int,
    val snapOn: Boolean,
    val loop: Boolean,
    val key: Int,
    val notes: List<NoteEvent>
)

class ProjectInfo(val name: String, val modified: Long)

/** Guarda y lee proyectos en la memoria interna de la app (un archivo .json por proyecto). */
object ProjectStore {
    const val AUTOSAVE = "_autosave"

    private fun dir(ctx: Context): File {
        val d = File(ctx.filesDir, "projects")
        if (!d.exists()) d.mkdirs()
        return d
    }

    private fun file(ctx: Context, name: String) =
        File(dir(ctx), URLEncoder.encode(name, "UTF-8") + ".json")

    fun exists(ctx: Context, name: String) = file(ctx, name).exists()

    fun delete(ctx: Context, name: String) {
        try { file(ctx, name).delete() } catch (e: Exception) { }
    }

    fun save(ctx: Context, name: String, data: ProjectData): Boolean {
        return try {
            val arr = JSONArray()
            for (n in data.notes) {
                val a = JSONArray()
                a.put(n.pitch)
                a.put(n.start.toDouble())
                a.put(n.length.toDouble())
                a.put(n.velocity)
                a.put(n.group)
                a.put(if (n.locked) 1 else 0)
                arr.put(a)
            }
            val o = JSONObject()
            o.put("v", 1)
            o.put("bpm", data.bpm)
            o.put("grid", data.gridIdx)
            o.put("snap", data.snapOn)
            o.put("loop", data.loop)
            o.put("key", data.key)
            o.put("notes", arr)

            val target = file(ctx, name)
            val tmp = File(target.parentFile, target.name + ".tmp")
            tmp.writeText(o.toString(), Charsets.UTF_8)
            if (target.exists()) target.delete()
            tmp.renameTo(target)
        } catch (e: Exception) {
            false
        }
    }

    fun load(ctx: Context, name: String): ProjectData? {
        return try {
            val f = file(ctx, name)
            if (!f.exists()) return null
            val o = JSONObject(f.readText(Charsets.UTF_8))
            val arr = o.getJSONArray("notes")
            val notes = ArrayList<NoteEvent>()
            for (i in 0 until arr.length()) {
                val a = arr.getJSONArray(i)
                notes.add(
                    NoteEvent(
                        a.getInt(0), a.getDouble(1).toFloat(), a.getDouble(2).toFloat(),
                        a.optInt(3, 100), a.optInt(4, 0), a.optInt(5, 0) == 1
                    )
                )
            }
            ProjectData(
                o.optInt("bpm", 120), o.optInt("grid", 2), o.optBoolean("snap", true),
                o.optBoolean("loop", false), o.optInt("key", 0), notes
            )
        } catch (e: Exception) {
            null
        }
    }

    fun list(ctx: Context): List<ProjectInfo> {
        val files = dir(ctx).listFiles { f -> f.name.endsWith(".json") } ?: return emptyList()
        return files
            .map { ProjectInfo(URLDecoder.decode(it.name.removeSuffix(".json"), "UTF-8"), it.lastModified()) }
            .filter { it.name != AUTOSAVE }
            .sortedByDescending { it.modified }
    }
}

class MidiImport(
    val notes: List<NoteEvent>,
    val bpm: Int?,
    val outOfRange: Int,
    val outOfTime: Int,
    val drums: Int,
    val tooMany: Int
)

/** Lee archivos MIDI estándar (formato 0 y 1) y los convierte en notas del piano roll. */
object MidiImporter {
    private const val MAX_NOTES = 800

    private class R(val d: ByteArray, var p: Int = 0) {
        fun has(n: Int) = p + n <= d.size
        fun u8(): Int {
            if (p >= d.size) throw IllegalStateException("fin")
            return d[p++].toInt() and 0xFF
        }
        fun u16(): Int = (u8() shl 8) or u8()
        fun u32(): Long = (u16().toLong() shl 16) or u16().toLong()
        fun vlq(): Int {
            var v = 0
            for (i in 0 until 4) {
                val b = u8()
                v = (v shl 7) or (b and 0x7F)
                if ((b and 0x80) == 0) return v
            }
            return v
        }
    }

    private class Raw(val startTick: Long, val lenTick: Long, val pitch: Int)

    fun parse(data: ByteArray): MidiImport? {
        return try {
            if (data.size < 14) return null
            if (data[0].toInt() != 'M'.code || data[1].toInt() != 'T'.code ||
                data[2].toInt() != 'h'.code || data[3].toInt() != 'd'.code) return null
            val r = R(data, 4)
            val hlen = r.u32().toInt()
            r.u16() // formato
            r.u16() // número de pistas
            val div = r.u16()
            r.p = 8 + hlen
            val ppq = if ((div and 0x8000) != 0) 480 else max(1, div)

            val raws = ArrayList<Raw>()
            var drums = 0
            var tempoUs = 0
            var tempoTick = Long.MAX_VALUE

            while (r.has(8)) {
                val id = String(data, r.p, 4, Charsets.ISO_8859_1)
                r.p += 4
                val len = r.u32()
                val end = min(r.p.toLong() + len, data.size.toLong()).toInt()
                if (id != "MTrk") {
                    r.p = end
                    continue
                }
                var tick = 0L
                var running = 0
                val open = HashMap<Int, ArrayList<Long>>()
                while (r.p < end) {
                    tick += r.vlq().toLong()
                    var st = r.u8()
                    if (st < 0x80) {
                        if (running == 0) throw IllegalStateException("estado")
                        st = running
                        r.p--
                    } else if (st < 0xF0) {
                        running = st
                    }
                    if (st == 0xFF) {
                        val type = r.u8()
                        val l = r.vlq()
                        val start = r.p
                        if (type == 0x51 && l == 3) {
                            val us = (r.u8() shl 16) or (r.u8() shl 8) or r.u8()
                            if (tick < tempoTick && us > 0) { tempoUs = us; tempoTick = tick }
                        }
                        r.p = start + l
                        if (type == 0x2F) break
                    } else if (st == 0xF0 || st == 0xF7) {
                        val l = r.vlq()
                        r.p += l
                    } else {
                        val hi = st and 0xF0
                        val ch = st and 0x0F
                        val d1 = r.u8()
                        val d2 = if (hi == 0xC0 || hi == 0xD0) 0 else r.u8()
                        val isOn = hi == 0x90 && d2 > 0
                        val isOff = hi == 0x80 || (hi == 0x90 && d2 == 0)
                        if (isOn) {
                            if (ch == 9) drums++
                            else open.getOrPut(ch * 128 + d1) { ArrayList() }.add(tick)
                        } else if (isOff && ch != 9) {
                            val list = open[ch * 128 + d1]
                            if (list != null && list.isNotEmpty()) {
                                val s = list.removeAt(0)
                                raws.add(Raw(s, max(1L, tick - s), d1))
                            }
                        }
                    }
                }
                // Notas que quedaron abiertas: se cierran al final de la pista
                for ((k, list) in open) {
                    for (s in list) raws.add(Raw(s, max(1L, tick - s), k % 128))
                }
                r.p = end
            }

            var outOfRange = 0
            var outOfTime = 0
            val notes = ArrayList<NoteEvent>()
            for (raw in raws.sortedBy { it.startTick }) {
                val start = raw.startTick.toFloat() / ppq
                if (start >= ComposerView.TOTAL) { outOfTime++; continue }
                if (raw.pitch < ComposerView.MIN_P || raw.pitch > ComposerView.MAX_P) { outOfRange++; continue }
                var length = raw.lenTick.toFloat() / ppq
                length = max(0.0625f, min(length, ComposerView.TOTAL - start))
                notes.add(NoteEvent(raw.pitch, start, length, 100, 0, false))
            }
            var tooMany = 0
            val finalNotes = if (notes.size > MAX_NOTES) {
                tooMany = notes.size - MAX_NOTES
                notes.subList(0, MAX_NOTES).toList()
            } else notes
            val bpm = if (tempoUs > 0) (60_000_000.0 / tempoUs).roundToInt().coerceIn(40, 240) else null
            MidiImport(finalNotes, bpm, outOfRange, outOfTime, drums, tooMany)
        } catch (e: Exception) {
            null
        }
    }
}

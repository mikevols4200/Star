package com.mikevols.star

import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Notices Bone talking over Star. The microphone hears her too, so this learns how loud she comes back through it
 * and only reacts to something clearly louder. One frame = 20 ms. No Android here, so test/run.sh can check it.
 */
class BargeIn {
    private var echo = Double.NaN       // how much louder (or quieter) she is in the mic than in her own recording
    private var learned = 0
    private var floor = -60.0           // the room when nobody talks
    private val recent = ArrayDeque<Boolean>()
    private var caution = 0.0           // goes up after a false alarm (a hammer, a truck), back down over time

    fun newClip() { recent.clear() }
    fun falseAlarm() { caution = minOf(caution + 4.0, 12.0) }
    fun realVoice() { caution = 0.0 }

    /** [mic] and [her] are loudness in dB; [her] is null when she isn't making a sound. True = that's him. */
    fun frame(mic: Double, her: Double?): Boolean {
        floor = if (mic < floor) floor + 0.2 * (mic - floor) else floor + 0.01 * (mic - floor).coerceAtMost(10.0)
        val loud = her != null && her > -45
        if (loud && learned < LEARN) {
            val d = mic - her!!
            echo = if (echo.isNaN()) d else maxOf(echo, d)
            learned++; recent.clear(); return false
        }
        // Not learned yet but she's nearly silent: just the room to compare with.
        val expected = if (her != null && !echo.isNaN()) her + echo else -90.0
        val bar = maxOf(expected + 6.0, floor + 12.0, -48.0) + caution
        val over = mic > bar
        if (loud && !over) { val d = mic - her!!; echo += if (d > echo) 0.1 * (d - echo) else -0.02 }
        if (caution > 0) caution = maxOf(0.0, caution - 0.002)
        recent.addLast(over); if (recent.size > WINDOW) recent.removeFirst()
        if (recent.count { it } >= NEED) { recent.clear(); return true }
        return false
    }

    companion object {
        private const val LEARN = 25; private const val WINDOW = 16; private const val NEED = 11    // 220 ms out of 320

        fun db(b: ShortArray, from: Int, n: Int): Double {
            var s = 0.0; for (i in from until from + n) s += b[i].toDouble() * b[i]
            return 20 * log10(maxOf(sqrt(s / maxOf(n, 1)) / 32768.0, 1e-5))
        }

        /** Loudness of a plain 16-bit WAV every 20 ms, or null if it's some other kind of file. */
        fun loudness(w: ByteArray): DoubleArray? {
            fun u16(i: Int) = (w[i].toInt() and 255) or ((w[i + 1].toInt() and 255) shl 8)
            fun u32(i: Int) = u16(i).toLong() or (u16(i + 2).toLong() shl 16)
            if (w.size < 44 || String(w, 0, 4) != "RIFF" || String(w, 8, 4) != "WAVE") return null
            var p = 12; var rate = 0; var ch = 0; var ok = false
            while (p + 8 <= w.size) {
                val id = String(w, p, 4); val len = u32(p + 4); p += 8
                if (id == "fmt " && p + 16 <= w.size) { ch = u16(p + 2); rate = u32(p + 4).toInt(); ok = u16(p + 14) == 16 && ch in 1..2 && rate > 0 }
                if (id == "data") {
                    if (!ok) return null
                    val n = (minOf(len, (w.size - p).toLong()) / 2).toInt()
                    val s = ShortArray(n) { u16(p + it * 2).toShort() }
                    val f = rate / 50 * ch
                    return DoubleArray(n / f) { db(s, it * f, f) }
                }
                if (len > w.size) return null
                p += (len + (len and 1)).toInt()
            }
            return null
        }
    }
}

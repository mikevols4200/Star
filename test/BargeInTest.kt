// Checks that Star hears Bone over her own voice, but doesn't cut herself off.
package com.mikevols.star

import kotlin.random.Random

fun good(name: String, ok: Boolean) { println((if (ok) "ok    " else "FAIL  ") + name); if (!ok) kotlin.system.exitProcess(1) }
fun sum(vararg db: Double) = 10 * kotlin.math.log10(db.sumOf { Math.pow(10.0, it / 10) })

/** Plays [secs] of her talking, with him joining at [at] (or never). Returns the second she notices, or -1. */
fun play(b: BargeIn, r: Random, secs: Double, echo: Double, him: Double, at: Double, known: Boolean): Double {
    b.newClip(); var syl = -15.0
    val her = DoubleArray((secs * 50).toInt()) { if (it % 9 == 0) syl = if (r.nextInt(6) == 0) -50.0 else -14 - r.nextDouble() * 12; syl }
    for (i in her.indices) {
        val level = if (known) (maxOf(0, i - 20)..minOf(her.size - 1, i + 5)).maxOf { her[it] } else -20.0
        val t = i / 50.0; val delayed = if (i >= 6) her[i - 6] else -90.0
        val his = if (at >= 0 && t >= at && (i / 10) % 5 != 4) him + r.nextDouble() * 8 - 4 else -90.0
        if (b.frame(sum(delayed + echo + r.nextDouble() * 6 - 3, his, -58 + r.nextDouble() * 4), level)) return t
    }
    return -1.0
}

fun main() {
    for (known in listOf(true, false)) for (echo in listOf(-30.0, -15.0, -8.0)) {
        val how = "echo $echo${if (known) "" else ", phone voice"}"
        var self = 0; var caught = 0; var slow = 0.0
        for (seed in 1..200) {
            val r = Random(seed); val b = BargeIn()
            if (play(b, r, 20.0, echo, 0.0, -1.0, known) >= 0) self++
            val t = play(b, r, 8.0, echo, echo - 4, 3.0, known)
            if (t >= 3.0) { caught++; slow = maxOf(slow, t - 3.0) }
        }
        println("      $how: cut herself off $self/200, heard him $caught/200, slowest ${"%.2f".format(slow)} s")
        good("$how: doesn't cut herself off", self <= 4)
        good("$how: hears him quickly", caught >= 195 && slow < 1.5)
    }
    val b = BargeIn(); val r = Random(1)
    repeat(200) { b.frame(-58 + r.nextDouble() * 4, null) }
    good("a click or a bang isn't a voice", (0 until 200).none { b.frame(if (it in 50..56) -15.0 else -57.0, null) })
    good("he can cut in before she starts", (0 until 30).any { b.frame(-28.0, null) })

    val s = ShortArray(4800) { if (it < 2400) 0 else (if (it % 2 == 0) 8000 else -8000).toShort() }
    val w = java.nio.ByteBuffer.allocate(44 + 9600).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    w.put("RIFF".toByteArray()).putInt(36 + 9600).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(24000).putInt(48000).putShort(2).putShort(16).put("data".toByteArray()).putInt(9600)
    s.forEach { w.putShort(it) }
    val l = BargeIn.loudness(w.array())!!
    good("reads how loud a clip is", l.size == 10 && l[0] < -90 && l[9] > -13 && l[9] < -12)
    good("other kinds of file are left alone", BargeIn.loudness(ByteArray(100)) == null)
}

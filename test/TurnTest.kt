// Checks that Star waits for Bone to finish, and can tell his voice from her own.
package com.mikevols.star

fun ok(name: String, good: Boolean) { println((if (good) "ok    " else "FAIL  ") + name); if (!good) kotlin.system.exitProcess(1) }

fun main() {
    val t = Turn()
    t.partial("I need you to", 1000); t.partial("I need you to text Joe", 2000); t.piece("I need you to text Joe", 2900)
    ok("a short pause isn't the end", t.dueAt == 3200L)
    t.began(3100); ok("a new sound holds her off", t.dueAt == 4600L)
    t.partial("and tell him I'll be late", 4500); ok("still talking", t.dueAt == 8000L)
    t.piece("and tell him I'll be late", 5400)
    ok("then she answers about 1.2 s after his last word", t.dueAt == 5700L)
    ok("both pieces are joined", t.take() == "I need you to text Joe and tell him I'll be late" && t.isEmpty())
    t.piece("can you um", 20000); ok("trailing off gets longer", t.dueAt >= 24000); t.clear()
    t.partial("what's the weather", 30000); t.failed(30500)
    ok("nothing is lost if the recognizer quits", t.take() == "what's the weather")
    t.partial("yes", 40000); t.piece("yes", 41000); ok("a plain yes is quick", t.dueAt == 41200L); t.clear()

    val hers = "It's 72 degrees in Niceville right now, with a 20% chance of rain this afternoon. Want me to set a reminder?"
    fun his(h: String, done: Boolean = false) = Overheard.his(h, hers, done)
    ok("her own voice is ignored", his("it's seventy two degrees in Niceville right now with a 20 percent chance of rain") == null)
    ok("slightly misheard too", his("it's 72 degrees and nice vill right now with a chance of rains this afternoon") == null)
    ok("hush", his("it's 72 degrees in Niceville hush") == "hush")
    ok("shut up", his("it's 72 degrees shut up") == "shut up")
    ok("her name", his("72 degrees in hey Star") == "hey Star")
    ok("real words cut in", his("it's 72 degrees in Niceville no I meant Pensacola tomorrow")!!.endsWith("I meant Pensacola tomorrow"))
    ok("a yes right after she asks", his("want me to set a reminder yes", true) == "yes" && his("want me to set a reminder", true) == null)
    ok("a yes mid-sentence doesn't stop her", his("chance of rain yeah") == null)
    ok("while she's thinking", Overheard.his("and also call my brother", "", false) != null && Overheard.his("hmm", "", false) == null)
    ok("hush needs no answer", listOf("hush", "Star, stop.", "Hush now!", "shut up").all { Overheard.isHush(it) } && !Overheard.isHush("stop the alarm"))
}

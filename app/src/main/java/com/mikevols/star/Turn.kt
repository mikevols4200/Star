package com.mikevols.star

/**
 * Decides when Bone has finished talking. The phone's speech recognizer gives up at the first short pause, so its
 * "final" result only means "that's one piece". The pieces are joined here until he has really gone quiet.
 * No Android in this file, so test/run.sh can check it.
 */
class Turn {
    private var held = ""
    private var partial = ""
    private var lastVoice = 0L
    /** When to treat him as finished; 0 = nothing said yet. */
    var dueAt = 0L; private set

    fun text() = "$held $partial".trim()
    /** Nothing finished before this piece, so it may start with her name. */
    fun fresh() = held.isEmpty()
    fun isEmpty() = text().isEmpty()
    fun clear() { held = ""; partial = ""; dueAt = 0L }
    fun take(): String { val t = text(); clear(); return t }

    /** The recognizer noticed a voice starting. Words follow a moment later, so don't answer over them. */
    fun began(now: Long) { if (held.isNotEmpty()) dueAt = maxOf(dueAt, now + 1500) }

    /** Words so far, still talking. */
    fun partial(t: String, now: Long) {
        if (t == partial) return
        partial = t; lastVoice = now
        dueAt = now + 3500      // only a safety net: the recognizer normally hands over the piece before this
    }

    /** One piece is finished. */
    fun piece(t: String, now: Long) {
        if (partial.isEmpty()) lastVoice = now      // no live words came first, so count from here
        held = "$held $t".trim(); partial = ""
        settle(now)
    }

    /** The recognizer quit. Keep whatever it had heard so far. */
    fun failed(now: Long) {
        if (partial.isNotEmpty()) { held = text(); partial = "" }
        if (held.isNotEmpty()) settle(now)
    }

    private fun settle(now: Long) {
        val wait = when {
            unfinished.containsMatchIn(held) -> 5000L
            quick.matches(held) -> 500L
            else -> 1200L         // if he does go on, he just talks over her and she adds it on
        }
        dueAt = maxOf(now + 200, minOf(lastVoice.takeIf { it > 0 } ?: now, now) + wait)
    }

    companion object {
        private val unfinished = Regex("""\b(and|or|but|because|so|if|the|a|an|my|your|to|for|with|of|um|uh|can you|could you|will you|i want|i need|tell me|what about)[,.…]?$""", RegexOption.IGNORE_CASE)
        private val quick = Regex("""(yes|yeah|yep|no|nope|okay|ok|sure|send it|do it|thanks|thank you|hush|stop|quiet|be quiet|shut up)[.!]?""", RegexOption.IGNORE_CASE)
    }
}

/**
 * Lets Bone talk over Star. The microphone hears her voice too, so anything that matches what she is saying is
 * ignored, and what's left is him.
 */
object Overheard {
    private val stops = setOf("hush", "stop", "quiet", "wait", "star")
    private val stopPairs = setOf("shut up", "hold on", "hang on", "hold up", "never mind", "be quiet", "hey star")
    private val answers = setOf("yes", "yeah", "yep", "no", "nope", "okay", "ok", "sure")
    private val spokenNumbers = ("zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen " +
        "eighteen nineteen twenty thirty forty fifty sixty seventy eighty ninety hundred thousand million dollar dollars cent cents percent degree degrees " +
        "am pm oclock point").split(" ").toSet()
    private val hushes = Regex("""((hey )?star )?(hush|stop|stop talking|stop it|quiet|be quiet|shut up|shut the (hell|fuck) up|hold on|hang on|hold up|wait|wait a (minute|second)|never mind|enough|that's enough)( star| now| please| up)?""", RegexOption.IGNORE_CASE)

    private fun clean(w: String) = w.lowercase().replace("’", "'").filter { it.isLetterOrDigit() }

    /** He only wants her to be quiet; there's nothing to answer. */
    fun isHush(t: String) = hushes.matches(t.replace(Regex("[,.!?…]"), "").trim())

    /** His words in [heard], or null if it's only her own voice. [done] = she has stopped, so a short "yes" counts. */
    fun his(heard: String, hers: String, done: Boolean): String? {
        val words = heard.trim().split(Regex("\\s+")).filter { clean(it).isNotEmpty() }
        if (words.isEmpty()) return null
        val her = hers.split(Regex("[\\s\\-–—/]+")).map { clean(it) }.filter { it.isNotEmpty() }.toSet()
        val c = words.map { clean(it) }
        val new = c.map { w -> her.none { alike(w, it) } && (hers.isBlank() || !(w.any { ch -> ch.isDigit() } || w in spokenNumbers)) }
        for (i in words.indices) {
            val stop = new[i] && c[i] in stops ||
                i + 1 < words.size && "${c[i]} ${c[i + 1]}" in stopPairs && (new[i] || new[i + 1])
            // three words out of four that she isn't saying: that's him
            val run = new[i] && (i until minOf(i + 4, words.size)).count { new[it] } >= 3
            if (stop || run) return words.drop(i).joinToString(" ")
        }
        if (done && new.last() && c.last() in answers) return words.last()
        return null
    }

    private val calledName = Regex("""(^|\b(hey|hi|okay|ok|yo)\s+)star\b""", RegexOption.IGNORE_CASE)

    /**
     * She's thinking and making no sound, so any voice could be the radio or somebody in the room. Only his if it has
     * her name, or it's just "hold on" or the like, or he's still going: right after he asked, and as loud as he was.
     */
    fun whileQuiet(heard: String, asLoudAsHim: Boolean, sinceAsked: Long): String? {
        val t = heard.trim()
        calledName.find(t)?.let { return t.substring(it.range.first).trim() }
        if (isHush(t)) return t
        if (asLoudAsHim && sinceAsked < 4000 && t.contains(' ')) return t
        return null
    }

    /** Same word, allowing for the recognizer mishearing her slightly. */
    private fun alike(a: String, b: String): Boolean {
        if (a == b) return true
        if (a.length < 4 || b.length < 4) return false
        if (a.take(4) == b.take(4)) return true
        if (kotlin.math.abs(a.length - b.length) > 1) return false
        var i = 0; while (i < minOf(a.length, b.length) && a[i] == b[i]) i++
        val x = a.substring(i); val y = b.substring(i)
        return x.drop(1) == y.drop(1) || x.drop(1) == y || x == y.drop(1)
    }
}

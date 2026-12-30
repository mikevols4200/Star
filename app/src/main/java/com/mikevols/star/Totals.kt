package com.mikevols.star

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Adds up the money in a list, one line at a time. Plain arithmetic, so the brain never does the adding.
 * No Android here, so test/run.sh can check it.
 */
object Totals {
    /** How a paid (crossed off) line is kept in the list. */
    const val PAID = "✓ "
    fun isPaid(line: String) = line.trimStart().startsWith("✓")
    fun bare(line: String) = line.trim().removePrefix("✓").trim()

    /** [cents] is what's still owed: paid lines are left out and add up in [paidCents]. [counted] = unpaid lines that went in. [skipped] = line numbers (from 0) with a number she couldn't be sure of. */
    class Sum(val cents: Long, val counted: Int, val skipped: List<Int>, val totalLines: List<Int>, val paidCents: Long = 0, val paidCount: Int = 0) {
        val paidInFull get() = paidCount > 0 && counted == 0 && skipped.isEmpty()
    }

    private val totalLine = Regex("""^\W*((running|grand|new|current|sub)[ -]?)?total\b.*""", RegexOption.IGNORE_CASE)
    private const val NUM = """(\d{1,3}(?:,\d{3})+(?:\.\d+)?|\d+(?:\.\d+)?|\.\d+)"""
    private const val HOURS = """(?:hours?|hrs?|h)\b"""
    private const val MONTHS = """(?:jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\.?"""
    private fun rx(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    private val hoursAtRate = rx("""$NUM\s*$HOURS\s*(?:at|@|x|times|\*|for)\s*\$?\s*$NUM\s*(?:dollars|bucks)?\s*(?:an|per|/|a)\s*(?:hour|hr|h)\b|$NUM\s*$HOURS\s*(?:at|@|x|times|\*)\s*\$?\s*$NUM""")
    private val rateTimesHours = rx("""\$?\s*$NUM\s*(?:dollars|bucks)?\s*(?:an|per|/|a|x|times|\*)\s*(?:(?:hour|hr|h)\b\s*(?:for|x|times|\*|,)?\s*)?$NUM\s*$HOURS""")
    private val equals = rx("""=\s*-?\s*\$?\s*$NUM""")
    // "Lunch: -$20", the way the sheet writes it: the sign in front of the money decides, not words like "took off early"
    private val column = rx("""^([^$]*):\s*(-?)\s*\$\s*$NUM$""")
    private val sayMinus = rx("""\b(?:minus|deduct(?:ed|ion)?|subtract(?:ed)?)\b""")
    private val dollars = rx("""\$\s*$NUM|$NUM\s*(?:dollars|bucks)\b""")
    private val minus = rx("""^\s*-\s*\$?\d|-\$|\bminus\b|\bdeduct(?:ed|ion)?\b|\bsubtract(?:ed)?\b|\btake (?:out|off)\b|\btook (?:out|off)\b""")
    // Numbers that aren't money: dates, times, "8 hours", "week 2", "28th"
    private val notMoney = listOf(
        rx("""\b\d{4}-\d{1,2}-\d{1,2}\b"""), rx("""\b\d{1,2}[/-]\d{1,2}(?:[/-]\d{2,4})?\b"""),
        rx("""\b$MONTHS\s+\d{1,2}(?:st|nd|rd|th)?\b(?:,?\s+20\d\d\b)?"""), rx("""\b\d{1,2}(?:st|nd|rd|th)?\s+(?:of\s+)?$MONTHS(?!\w)(?:,?\s+20\d\d\b)?"""), rx("""\b\d{1,2}(?:st|nd|rd|th)\b"""),
        rx("""\b\d{1,2}:\d{2}\s*(?:am|pm|a\.m\.|p\.m\.)?"""), rx("""\b\d{1,2}\s*(?:am|pm)\b"""),
        rx("""\b$NUM\s*(?:$HOURS|days?\b|weeks?\b|min(?:ute)?s?\b)"""), rx("""\b(?:week|day|job|check|house|unit|lot|number|no\.?|#)\s*#?\s*\d+\b"""), rx("""#\s*\d+"""))

    private fun num(s: String) = BigDecimal(s.replace(",", ""))
    private fun cents(b: BigDecimal) = b.multiply(BigDecimal(100)).setScale(0, RoundingMode.HALF_UP).toLong()
    private fun MatchResult.nums() = groupValues.drop(1).filter { it.isNotEmpty() }.map(::num)

    fun isTotalLine(line: String) = totalLine.matches(line.trim())

    /** The money on one line, or null if there's none or it isn't clear. */
    fun amount(line: String): Long? {
        val s = line.trim()
        column.find(s)?.let { m -> val c = cents(num(m.groupValues[3])); return if (m.groupValues[2] == "-" || sayMinus.containsMatchIn(m.groupValues[1])) -c else c }
        val sign = if (minus.containsMatchIn(s)) -1 else 1
        equals.findAll(s).lastOrNull()?.let { return sign * cents(it.nums()[0]) }
        (hoursAtRate.find(s) ?: rateTimesHours.find(s))?.nums()?.let { if (it.size == 2) return sign * cents(it[0].multiply(it[1])) }
        val d = dollars.findAll(s).toList()
        if (d.isNotEmpty()) return sign * d.sumOf { cents(it.nums()[0]) }
        var rest = s; notMoney.forEach { rest = it.replace(rest, " ") }
        val left = rx(NUM).findAll(rest).toList()
        return if (left.size == 1) sign * cents(num(left[0].value)) else null
    }

    // ----- the two columns of a money sheet. The list itself stays plain lines, so talking and typing work on the same thing. -----
    private val endsInMoney = Regex("^(.*?)(?:\\s*[:=–]\\s*|\\s+-\\s+|\\s+|^)(-?)\\$?\\s*(\\d[\\d,]*(?:\\.\\d+)?|\\.\\d+)$")

    /** "Monday: $125" -> "Monday" and "125". A line that doesn't split cleanly stays whole, with nothing in the amount. */
    fun split(line: String): Pair<String, String> {
        val s = bare(line); val m = endsInMoney.find(s) ?: return s to ""
        val item = m.groupValues[1].trim().trimEnd(':', '=', '–', ',').trim(); val amt = (if (m.groupValues[2] == "-" || (amount(s) ?: 0) < 0) "-" else "") + m.groupValues[3]
        // only if putting it back together comes to the same money
        return if (amount(s) != null && amount(join(item, amt)) == amount(s)) item to amt else s to ""
    }

    /** The other way round. "=" is used when the first part has money of its own, like "8 hours at $15 = $120". */
    fun join(item: String, amt: String): String {
        val i = item.trim().replace("\n", " "); val a = amt.trim().replace("$", "").replace(" ", "")
        if (a.isEmpty()) return i
        val money = if (a.startsWith("-")) "-$" + a.drop(1) else "$$a"
        return if (i.isEmpty()) money else if (amount(i) != null || '$' in i) "$i = $money" else "$i: $money"
    }

    fun of(text: String): Sum {
        var sum = 0L; var n = 0; var paid = 0L; var paidN = 0; val skipped = mutableListOf<Int>(); val totals = mutableListOf<Int>()
        text.lines().filter { it.isNotBlank() }.forEachIndexed { i, l ->
            if (isTotalLine(l)) { totals += i; return@forEachIndexed }
            if (isPaid(l)) { paid += amount(bare(l)) ?: 0; paidN++; return@forEachIndexed }
            val a = amount(l)
            if (a != null) { sum += a; n++ } else if (l.any { it.isDigit() }) {
                var rest = l; notMoney.forEach { rest = it.replace(rest, " ") }
                if (rest.any { it.isDigit() }) skipped += i
            }
        }
        return Sum(sum, n, skipped, totals, paid, paidN)
    }

    /**
     * Which line he means: "all", "last", "#2" (line 2), its words, or its amount ("the 125"). [paid] = only look at lines
     * that are (or aren't) paid. Several that differ come back together, so she can ask; exact twins give just the first.
     */
    fun find(lines: List<String>, which: String, paid: Boolean? = null): List<Int> {
        val ok = lines.indices.filter { (paid == null || isPaid(lines[it]) == paid) && !(paid != null && isTotalLine(bare(lines[it]))) }
        val w = bare(which).lowercase()
        if (w in setOf("all", "everything", "every one", "all of them")) return ok
        if (w in setOf("last", "last one", "the last one")) return listOfNotNull(ok.lastOrNull())
        Regex("""^(?:#|line\s+#?)\s*(\d+)$""").find(w)?.let { m -> return listOf(m.groupValues[1].toInt() - 1).filter { it in ok } }
        fun flat(s: String) = bare(s).lowercase().replace(Regex("""[$,.:]+(?=\s|$)|[$,]"""), "").removePrefix("the ").trim()
        val f = flat(which); if (f.isEmpty()) return emptyList()
        var hits = ok.filter { flat(lines[it]) == f }
        if (hits.isEmpty()) hits = ok.filter { Regex("(^|\\W)" + Regex.escape(f) + "($|\\W)").containsMatchIn(flat(lines[it])) }
        if (hits.isEmpty()) amount(which)?.let { a -> hits = ok.filter { amount(bare(lines[it])) == a } }
        return if (hits.map { flat(lines[it]) }.distinct().size == 1) hits.take(1) else hits
    }

    /** The list as a spreadsheet file: item, amount, paid, then what's owed. */
    fun csv(text: String): String {
        fun q(s: String) = "\"" + s.replace("\"", "\"\"").let { if (it.firstOrNull() in setOf('=', '+', '@')) "'$it" else it } + "\""
        fun m(c: Long) = BigDecimal(c).movePointLeft(2).setScale(2).toPlainString()
        val lines = text.lines().filter { it.isNotBlank() && !isTotalLine(it) }; val s = of(lines.joinToString("\n"))
        return (listOf("Item,Amount,Paid") + lines.map { l -> q(split(l).first) + "," + (amount(bare(l))?.let(::m) ?: "") + "," + (if (isPaid(l)) "Yes" else "No") } +
            listOf("Paid so far,${m(s.paidCents)},", "Still owed,${m(s.cents)}," + (if (s.paidInFull) "Paid in full" else ""))).joinToString("\r\n") + "\r\n"
    }

    fun money(cents: Long): String {
        val a = kotlin.math.abs(cents)
        return (if (cents < 0) "-" else "") + "$" + String.format(java.util.Locale.US, "%,d", a / 100) + (if (a % 100 == 0L) "" else String.format(java.util.Locale.US, ".%02d", a % 100))
    }

    /** Folders about money add up by themselves; any other one does when he asks. */
    fun byName(title: String) = Regex("""\b(pay|paid|payroll|paychecks?|payments?|wages|earnings|expenses|bills|money|receipts)\b""", RegexOption.IGNORE_CASE).containsMatchIn(title)
}

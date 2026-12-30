package com.mikevols.star

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Adds up the money in a list, one line at a time. Plain arithmetic, so the brain never does the adding.
 * No Android here, so test/run.sh can check it.
 */
object Totals {
    /** [cents] is the sum. [counted] = lines that went in. [skipped] = line numbers (from 0) with a number she couldn't be sure of. */
    class Sum(val cents: Long, val counted: Int, val skipped: List<Int>, val totalLines: List<Int>)

    private val totalLine = Regex("""^\W*((running|grand|new|current|sub)[ -]?)?total\b.*""", RegexOption.IGNORE_CASE)
    private const val NUM = """(\d{1,3}(?:,\d{3})+(?:\.\d+)?|\d+(?:\.\d+)?|\.\d+)"""
    private const val HOURS = """(?:hours?|hrs?|h)\b"""
    private const val MONTHS = """(?:jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\.?"""
    private fun rx(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    private val hoursAtRate = rx("""$NUM\s*$HOURS\s*(?:at|@|x|times|\*|for)\s*\$?\s*$NUM\s*(?:dollars|bucks)?\s*(?:an|per|/|a)\s*(?:hour|hr|h)\b|$NUM\s*$HOURS\s*(?:at|@|x|times|\*)\s*\$?\s*$NUM""")
    private val rateTimesHours = rx("""\$?\s*$NUM\s*(?:dollars|bucks)?\s*(?:an|per|/|a|x|times|\*)\s*(?:(?:hour|hr|h)\b\s*(?:for|x|times|\*|,)?\s*)?$NUM\s*$HOURS""")
    private val equals = rx("""=\s*\$?\s*$NUM""")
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
        val sign = if (minus.containsMatchIn(s)) -1 else 1
        equals.findAll(s).lastOrNull()?.let { return sign * cents(it.nums()[0]) }
        (hoursAtRate.find(s) ?: rateTimesHours.find(s))?.nums()?.let { if (it.size == 2) return sign * cents(it[0].multiply(it[1])) }
        val d = dollars.findAll(s).toList()
        if (d.isNotEmpty()) return sign * d.sumOf { cents(it.nums()[0]) }
        var rest = s; notMoney.forEach { rest = it.replace(rest, " ") }
        val left = rx(NUM).findAll(rest).toList()
        return if (left.size == 1) sign * cents(num(left[0].value)) else null
    }

    fun of(text: String): Sum {
        var sum = 0L; var n = 0; val skipped = mutableListOf<Int>(); val totals = mutableListOf<Int>()
        text.lines().filter { it.isNotBlank() }.forEachIndexed { i, l ->
            if (isTotalLine(l)) { totals += i; return@forEachIndexed }
            val a = amount(l)
            if (a != null) { sum += a; n++ } else if (l.any { it.isDigit() }) {
                var rest = l; notMoney.forEach { rest = it.replace(rest, " ") }
                if (rest.any { it.isDigit() }) skipped += i
            }
        }
        return Sum(sum, n, skipped, totals)
    }

    fun money(cents: Long): String {
        val a = kotlin.math.abs(cents)
        return (if (cents < 0) "-" else "") + "$" + String.format(java.util.Locale.US, "%,d", a / 100) + (if (a % 100 == 0L) "" else String.format(java.util.Locale.US, ".%02d", a % 100))
    }

    /** Folders about money add up by themselves; any other one does when he asks. */
    fun byName(title: String) = Regex("""\b(pay|paid|payroll|paychecks?|payments?|wages|earnings|expenses|bills|money|receipts)\b""", RegexOption.IGNORE_CASE).containsMatchIn(title)
}

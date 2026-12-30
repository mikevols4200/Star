// Checks the adding-up of pay lists, written every way Bone might say them.
package com.mikevols.star

private fun check(line: String, want: Long?) { val got = Totals.amount(line); println((if (got == want) "ok    " else "FAIL  ") + "$line -> $got"); if (got != want) kotlin.system.exitProcess(1) }
private fun ok(name: String, good: Boolean) { println((if (good) "ok    " else "FAIL  ") + name); if (!good) kotlin.system.exitProcess(1) }

fun main() {
    check("Wed Dec 30: \$150", 15000); check("\$150", 15000); check("150", 15000); check("Monday 120", 12000); check("12/28 - \$150", 15000)
    check("12/28/26 150", 15000); check("12-28 \$1,250.50", 125050); check("Dec 28th 200", 20000); check("28 December 2026: 90", 9000); check("December 28, 2026 \$90", 9000)
    check("150 dollars for Monday", 15000); check("paid him 80 bucks", 8000); check("Week 2: 400", 40000); check("2026-12-28 75.25", 7525)
    check("8 hours at \$15", 12000); check("8 hours at 15", 12000); check("7.5 hrs @ \$18 an hour", 13500); check("\$15 an hour for 8 hours", 12000); check("\$20/hr x 6 hrs", 12000)
    check("8 hours at \$15 = \$120", 12000); check("8 hours \$120", 12000); check("8 hours, 120", 12000); check("Mon \$100, Tue \$110", 21000)
    check("minus \$20 for lunch", -2000); check("-\$20", -2000); check("- \$150", -15000); check("took out 40", -4000)
    check("Aiden started Monday", null); check("worked 8 hours", null); check("Monday 100 Tuesday 110", null); check("started 8:30 am", null); check("\$.50", 50)

    val s = Totals.of("Mon Dec 28: \$150\nTue Dec 29: \$120.50\n\nWed Dec 30: \$150")
    ok("adds every line, not just the last", s.cents == 42050L && s.counted == 3 && Totals.money(s.cents) == "\$420.50")
    val t = Totals.of("Monday \$150\nTotal: \$150\nTuesday \$120\nRunning total \$270\nWednesday 100 or 110")
    ok("her old Total lines aren't added in, and are pointed out", t.cents == 27000L && t.totalLines == listOf(1, 3) && t.skipped == listOf(4))
    ok("Bone's own screen: 125 and 100 make 225", Totals.of("125\n100").cents == 22500L && Totals.of("125\n100\nTotal 225").cents == 22500L && Totals.byName("Aiden pay"))
    val p = Totals.of("✓ 125\n100")
    ok("a paid line comes off the total", p.cents == 10000L && p.paidCents == 12500L && !p.paidInFull)
    ok("all paid is paid in full", Totals.of("✓ 125\n✓ 100").let { it.paidInFull && it.paidCents == 22500L })
    ok("until he adds more", Totals.of("✓ 125\n✓ 100\n80").let { !it.paidInFull && it.cents == 8000L })
    ok("an empty list isn't paid in full", !Totals.of("").paidInFull)
    val l = listOf("125", "100", "✓ Mon \$100", "Tue: \$1000", "80", "80")
    ok("finds the 125", Totals.find(l, "the 125", false) == listOf(0) && Totals.find(l, "\$125") == listOf(0))
    ok("100 isn't 1000, and paid ones are passed over", Totals.find(l, "100", false) == listOf(1))
    ok("by day, by number, last, all", Totals.find(l, "Tue") == listOf(3) && Totals.find(l, "#2") == listOf(1) && Totals.find(l, "last", false) == listOf(5) && Totals.find(l, "all", false).size == 5)
    ok("two just alike: takes one", Totals.find(l, "80", false) == listOf(4))
    ok("two that differ: asks", Totals.find(listOf("Mon Dec 28: \$150", "Tue Dec 29: \$150"), "150").size == 2)
    ok("a year or cents don't confuse it", Totals.find(listOf("100.50", "100"), "100") == listOf(1) || Totals.find(listOf("100.50", "100"), "100").size == 1)
    ok("nothing there", Totals.find(l, "999").isEmpty())
    val c = Totals.csv("✓ Mon \$125\nTue \"half\" \$100")
    ok("spreadsheet", c == "Item,Amount,Paid\r\n\"Mon\",125.00,Yes\r\n\"Tue \"\"half\"\"\",100.00,No\r\nPaid so far,125.00,\r\nStill owed,100.00,\r\n")
    fun cols(line: String, item: String, amt: String) = ok("columns: $line", Totals.split(line) == item to amt && Totals.amount(Totals.join(item, amt)) == Totals.amount(line))
    cols("125", "", "125"); cols("\$1,250.50", "", "1,250.50"); cols("Mon Dec 28: \$225", "Mon Dec 28", "225"); cols("Monday 120", "Monday", "120"); cols("12/28 - \$150", "12/28", "150")
    cols("Lunch: -\$20", "Lunch", "-20"); cols("8 hours at \$15 = \$120", "8 hours at \$15", "120"); cols("Week 2: 400", "Week 2", "400"); cols("8 hours \$120", "8 hours", "120")
    fun whole(line: String) = ok("stays whole: $line", Totals.split(line) == line to "")
    whole("8 hours at \$15"); whole("Started Dec 28"); whole("\$150 for Monday"); whole("Mon \$100, Tue \$110"); whole("minus \$20 for lunch"); whole("Aiden started Monday")
    ok("a paid line splits too", Totals.split("✓ Mon: \$125") == "Mon" to "125")
    ok("typing over a worked-out amount wins", Totals.amount(Totals.join("8 hours at \$15", "130")) == 13000L)
    ok("dollar sign typed or not", Totals.join("Mon", "\$80") == "Mon: \$80" && Totals.join("Mon", "80") == "Mon: \$80" && Totals.join("", "80") == "\$80" && Totals.join("Mon", "") == "Mon")
    ok("a plain word like totally is fine", !Totals.isTotalLine("totally done \$50"))
    ok("big and small money", Totals.money(1234500) == "\$12,345" && Totals.money(-2005) == "-\$20.05" && Totals.money(0) == "\$0")
    ok("cents don't drift", Totals.of(List(1000) { "\$0.10" }.joinToString("\n")).cents == 10000L)
    ok("Aiden's Pay adds up by itself, a job doesn't", Totals.byName("Aiden's Pay") && Totals.byName("aidens pay") && !Totals.byName("Smith kitchen") && !Totals.byName("Repay Payton job"))
}

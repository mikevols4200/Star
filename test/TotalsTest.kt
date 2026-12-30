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
    ok("a plain word like totally is fine", !Totals.isTotalLine("totally done \$50"))
    ok("big and small money", Totals.money(1234500) == "\$12,345" && Totals.money(-2005) == "-\$20.05" && Totals.money(0) == "\$0")
    ok("cents don't drift", Totals.of(List(1000) { "\$0.10" }.joinToString("\n")).cents == 10000L)
    ok("Aiden's Pay adds up by itself, a job doesn't", Totals.byName("Aiden's Pay") && Totals.byName("aidens pay") && !Totals.byName("Smith kitchen") && !Totals.byName("Repay Payton job"))
}

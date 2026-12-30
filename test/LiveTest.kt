// Checks what Star says to Google's live voice, what she makes of the answers, and that she doesn't hear herself.
package com.mikevols.star

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.sin

fun good(name: String, ok: Boolean) { println((if (ok) "ok    " else "FAIL  ") + name); if (!ok) kotlin.system.exitProcess(1) }
fun tone(amp: Int) = ShortArray(320) { (amp * sin(2 * PI * 300 * it / 16000)).toInt().toShort() }
fun news(s: String) = LiveWire.News(JSONObject(s))

fun main() {
    val fns = JSONArray().put(JSONObject().put("name", "send_text").put("description", "x"))
    val s = JSONObject(LiveWire.setup("gemini-4-live", "Sulafat", "You are Star", fns, null)).getJSONObject("setup")
    good("asks for the live voice by name", s.getString("model") == "models/gemini-4-live" && "\"voiceName\":\"Sulafat\"" in s.toString())
    val f = s.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
    good("never asks for Google's paid search", "googleSearch" !in s.toString() && "google_search" !in s.toString())
    good("free lookups plus her own jobs, each waited for", f.length() == 6 && (0 until 6).all { f.getJSONObject(it).getString("behavior") == "BLOCKING" })
    good("a new talk has no handle", !s.getJSONObject("sessionResumption").has("handle"))
    good("a carried-on talk has it", "\"handle\":\"h1\"" in LiveWire.setup("m", "v", "p", fns, "h1"))
    good("sound goes out as 16k", JSONObject(LiveWire.audio("AAA")).getJSONObject("realtimeInput").getJSONObject("audio").getString("mimeType") == "audio/pcm;rate=16000")

    good("line is up", news("""{"setupComplete":{}}""").ready)
    val a = news("""{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AAAA"}}]},"outputTranscription":{"text":"Hey"}}}""")
    good("her sound and words", a.sound == listOf("AAAA" to 24000) && a.herWords == "Hey" && !a.turnOver && !a.interrupted)
    good("he cut in", news("""{"serverContent":{"interrupted":true}}""").interrupted)
    good("her turn is over", news("""{"serverContent":{"turnComplete":true}}""").turnOver)
    val c = news("""{"toolCall":{"functionCalls":[{"id":"1","name":"send_text","args":{"to":"Joe"}},{"id":"2","name":"list_notes"}]}}""").calls
    good("jobs to do", c.size == 2 && c[0].args.getString("to") == "Joe" && c[1].args.length() == 0)
    good("job answers carry the id", JSONObject(LiveWire.done("1", "send_text", "Sent.")).getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0).let { it.getString("id") == "1" && it.getJSONObject("response").getString("result") == "Sent." })
    good("handle kept only when it's usable", news("""{"sessionResumptionUpdate":{"newHandle":"x","resumable":true}}""").handle == "x" && news("""{"sessionResumptionUpdate":{"resumable":false}}""").handle == null)
    good("ten-minute warning", news("""{"goAway":{"timeLeft":"50s"}}""").goingAway)
    good("free limit is said plainly", "free allowance" in LiveWire.why(1011, "RESOURCE_EXHAUSTED: quota") && "key" in LiveWire.why(1007, "API key not valid"))

    // Free weather, news and facts
    val urls = mutableListOf<String>()
    val web = FreeWeb({ "Crestview, Florida" }) { u -> urls += u; when {
        "geocoding" in u -> """{"results":[{"name":"Crestview","admin1":"Kentucky","latitude":39.0,"longitude":-84.4},{"name":"Crestview","admin1":"Florida","latitude":30.76,"longitude":-86.57}]}"""
        "forecast" in u -> """{"current":{"temperature_2m":61.4,"apparent_temperature":59.0,"weather_code":2,"wind_speed_10m":7.1},"daily":{"time":["2026-12-30"],"weather_code":[61],"temperature_2m_max":[66.0],"temperature_2m_min":[48.0],"precipitation_probability_max":[70]}}"""
        "news" in u -> "<rss><item><title>Saints win 24-17 &amp; clinch</title><link>x</link><pubDate>Wed, 30 Dec 2026</pubDate></item></rss>"
        "wikipedia" in u -> """{"query":{"pages":{"5":{"index":2,"title":"B","extract":"second"},"9":{"index":1,"title":"A","extract":"first"}}}}"""
        else -> throw Exception("offline") } }
    good("weather for his own town, right state", web.run("weather", JSONObject()).let { "Crestview, Florida" in it && "61 degrees" in it && "rain chance 70%" in it } && "latitude=30.76" in urls.last())
    good("a two-letter state works", "Florida" in web.run("weather", JSONObject().put("place", "Crestview, FL")))
    good("news", "Saints win 24-17 & clinch" in web.run("news", JSONObject().put("topic", "Saints score")))
    good("facts, best match first", web.run("look_up", JSONObject().put("subject", "a")).startsWith("A: first"))
    good("no internet is said, not guessed", "don't guess" in FreeWeb({ "X" }) { throw Exception("offline") }.run("news", JSONObject()))

    // Her own voice comes back at -30 dB; his is about -12.
    val g = LiveGate(); val room = tone(20); val echo = tone(1400); val him = tone(11000)
    repeat(50) { g.frame(room, null) }
    good("the room goes through while she's quiet", g.frame(room, null).single() === room)
    var leaked = 0; repeat(300) { if (g.frame(echo, -15.0).any { fr -> fr.any { it.toInt() != 0 } }) leaked++ }
    good("she never hears herself", leaked == 0)
    val sent = ArrayList<ShortArray>(); var after = 0
    while (sent.count { it === him } == 0 && after < 100) { sent += g.frame(him, -15.0).filter { it === him }; after++ }
    good("he's let through within a third of a second (${after * 20} ms)", after <= 16)
    good("with his first word still there", sent.size == after)
    repeat(150) { g.frame(echo, -15.0) }
    good("a false alarm shuts it again", g.frame(echo, -15.0).all { fr -> fr.all { it.toInt() == 0 } })
    kotlin.system.exitProcess(0)
}

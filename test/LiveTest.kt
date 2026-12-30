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
    val f = s.getJSONArray("tools").getJSONObject(1).getJSONArray("functionDeclarations")
    good("search plus her own jobs, each waited for", s.getJSONArray("tools").getJSONObject(0).has("googleSearch") && f.length() == 3 && (0 until 3).all { f.getJSONObject(it).getString("behavior") == "BLOCKING" })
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
    good("free limit is said plainly", "free limit" in LiveWire.why(1011, "RESOURCE_EXHAUSTED: quota") && "key" in LiveWire.why(1007, "API key not valid"))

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

// Runs the real LiveVoice.kt through whole conversations with a pretend Google, speaker and microphone.
package com.mikevols.star

import android.media.World
import okhttp3.Google
import okhttp3.Line
import org.json.JSONArray
import org.json.JSONObject

class Store { val geminiKey = "k"; val liveVoice = "Sulafat" }
class Tools { @Volatile var turn = 0; val ran = java.util.concurrent.CopyOnWriteArrayList<String>(); fun run(n: String, a: JSONObject): String { ran += n; return "Alarm set." } }

fun good(name: String, ok: Boolean) { println((if (ok) "ok    " else "FAIL  ") + name); if (!ok) kotlin.system.exitProcess(1) }
fun until(ms: Long, f: () -> Boolean): Boolean { val e = System.nanoTime() + ms * 1_000_000; while (System.nanoTime() < e) { if (f()) return true; Thread.sleep(10) }; return f() }
fun voice(ms: Int): String { val b = java.nio.ByteBuffer.allocate(24 * ms * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN); repeat(24 * ms) { b.putShort(if (it % 60 < 30) 5000 else -5000) }; return java.util.Base64.getEncoder().encodeToString(b.array()) }
fun Line.talk(ms: Int, words: String, over: Boolean = true) { tell("""{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"${voice(ms)}"}}]},"outputTranscription":{"text":"$words"}}}"""); if (over) tell("""{"serverContent":{"turnComplete":true}}""") }
fun Line.normal(on: (String) -> Unit = {}) { onSend = { if ("\"setup\"" in it) { tell("""{"setupComplete":{}}"""); tell("""{"sessionResumptionUpdate":{"newHandle":"h${Google.lines.size}","resumable":true}}""") } else on(it) } }
fun loudSound(l: Line) = l.sent.count { "\"audio\"" in it && java.util.Base64.getDecoder().decode(JSONObject(it).getJSONObject("realtimeInput").getJSONObject("audio").getString("data")).any { b -> b.toInt() !in -4..4 } }

fun main() {
    val tools = Tools(); val modes = java.util.concurrent.CopyOnWriteArrayList<String>(); var said = ""; var ended = 0; var failed = ""
    val v = LiveVoice(Store(), tools, { "You are Star" }, { JSONArray() }, FreeWeb({ "" }) { "" }, object : LiveVoice.Ui {
        override fun mode(m: String) { modes += m }; override fun words(text: String, his: Boolean) { said = text }; override fun pulse() {}
        override fun ended() { ended++ }; override fun failed(why: String) { failed = why } })

    Google.answer = { l -> l.normal { if ("Hey Star" in it) l.talk(400, "Hey Bone.") } }
    v.warm(); Thread.sleep(200)
    v.start("Hey Star.")
    good("hello on the line that's already open", until(1000) { said == "Hey Bone." } && Google.lines.size == 1 && v.speaking())
    good("then it's his turn, microphone on", until(2500) { !v.speaking() } && until(1000) { modes.last() == "listening" } && World.recording == 1)
    World.mic = 6000; good("his voice goes to Google", until(1000) { loudSound(Google.lines[0]) > 3 }); World.mic = 0

    Google.lines[0].tell("""{"toolCall":{"functionCalls":[{"id":"7","name":"set_alarm","args":{"hour":6}}]}}""")
    good("jobs get done and reported", until(1000) { tools.ran.toList() == listOf("set_alarm") && Google.lines[0].sent.any { "\"id\":\"7\"" in it && "Alarm set." in it } })

    Google.lines[0].talk(3000, "A long story.", over = false)
    until(1000) { v.speaking() }; Thread.sleep(900)
    val before = loudSound(Google.lines[0]); World.mic = 14000
    good("he can talk over her", until(1200) { loudSound(Google.lines[0]) > before }); World.mic = 0
    Google.lines[0].tell("""{"serverContent":{"interrupted":true}}"""); good("and she stops right away", until(300) { !v.speaking() })
    Google.lines[0].tell("""{"serverContent":{"turnComplete":true}}""")

    Google.lines[0].tell("""{"goAway":{"timeLeft":"50s"}}""")
    good("ten-minute limit: moves to a new line, same talk", until(2000) { Google.lines.size == 2 && Google.lines[1].sent.firstOrNull()?.contains("\"handle\":\"h1\"") == true } && v.active && tools.turn == 2)
    Thread.sleep(200); Google.lines[1].drop(1006, ""); good("a dropped line comes back by itself", until(3000) { Google.lines.size == 3 } && v.active && failed == "")
    Thread.sleep(300); Google.lines[2].talk(300, "Still here."); good("and she carries on", until(1500) { "Still here." in said })
    until(2000) { !v.speaking() }
    Google.lines[2].tell("""{"toolCall":{"functionCalls":[{"id":"8","name":"stop_listening"}]}}"""); Thread.sleep(100); Google.lines[2].talk(300, "Later, Bone.")
    good("goodbye ends it, microphone off", until(4000) { ended == 1 } && !v.active && until(1000) { World.recording == 0 })

    v.start("Hey Star."); Google.lines[2].talk(200, "Yeah?"); val t0 = System.nanoTime()
    good("quiet for 15 seconds ends it", until(20_000) { ended == 2 } && (System.nanoTime() - t0) / 1_000_000 in 13_000..18_500)

    v.close(forget = true); val n = Google.lines.size
    Google.answer = { l -> l.onSend = { l.drop(1011, "RESOURCE_EXHAUSTED: quota exceeded") } }
    v.start("what's the weather"); good("free limit used up: tries the other voice once, then says so", until(3000) { "free allowance" in failed } && Google.lines.size == n + 2 && "gemini-3.8-live" in Google.lines.last().sent[0] && !v.active && "RESOURCE_EXHAUSTED" in v.lastError)
    Thread.sleep(1500); good("and doesn't keep dialing", Google.lines.size == n + 2)
    // Google as Bone's free key found it: anything with its own search in it gets refused.
    v.close(true); failed = ""; Google.answer = { l -> l.onSend = { if ("googleSearch" in it) l.drop(1011, "You exceeded your current quota, please check your plan and billing details") else if ("\"setup\"" in it) l.tell("""{"setupComplete":{}}""") else if ("hey" in it) l.talk(200, "Free and clear.") } }
    v.start("hey"); good("a free key gets through", until(3000) { said.endsWith("Free and clear.") } && failed == "")
    failed = ""; v.close(true); Google.answer = { l -> l.onSend = { if ("gemini-4-live" in it) l.drop(1008, "model not found") else if ("\"setup\"" in it) l.tell("""{"setupComplete":{}}""") else if ("weather" in it) l.talk(300, "Sunny.") } }
    v.start("what's the weather"); good("new voice not available: uses the older one, question kept", until(4000) { said.endsWith("Sunny.") } && failed == "")
    v.close(true); failed = ""; Google.answer = { l -> l.normal() }
    v.start("hello?"); good("no answer isn't left hanging", until(18_000) { "isn't answering" in failed } && !v.active)
    kotlin.system.exitProcess(0)
}

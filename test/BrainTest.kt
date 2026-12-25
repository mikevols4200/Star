// Runs the real Brain.kt against a pretend Claude server, to prove the failures Bone hit can't come back.
package com.mikevols.star

import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress

class Store { var apiKey = "k"; var geminiKey = ""; var geminiModel: String? = null; var city = "Niceville"; var region = "Florida"; var memory = listOf("Likes it short.") }
class Tools { var turn = 0; val definitions = JSONArray(); var runs = 0; var onRun = {}
    fun run(name: String, input: JSONObject): String { runs++; onRun(); return "Text sent to Joe." } }

val script = ArrayDeque<Pair<Int, String>>()
val asked = mutableListOf<JSONObject>()

fun ev(o: String) = "data: $o\n\n"
fun reply(stop: String, vararg blocks: String): Pair<Int, String> {
    val sb = StringBuilder()
    blocks.forEachIndexed { i, b ->
        val o = JSONObject(b)
        val text = if (o.optString("type") == "text") o.getString("text") else null
        if (text != null) o.put("text", "")
        sb.append(ev("""{"type":"content_block_start","index":$i,"content_block":$o}"""))
        if (text != null) sb.append(ev(JSONObject().put("type", "content_block_delta").put("index", i).put("delta", JSONObject().put("type", "text_delta").put("text", text)).toString()))
        sb.append(ev("""{"type":"content_block_stop","index":$i}"""))
    }
    return 200 to sb.append(ev("""{"type":"message_delta","delta":{"stop_reason":"$stop"}}""")).toString()
}
fun text(t: String) = """{"type":"text","text":"$t"}"""
const val THINK = """{"type":"thinking","thinking":"","signature":"s"}"""
const val SEARCH = """{"type":"server_tool_use","id":"s1","name":"web_search","input":{}}"""
const val PAGES = """{"type":"web_search_tool_result","tool_use_id":"s1","content":[]}"""
const val TOOL = """{"type":"tool_use","id":"t1","name":"send_text","input":{}}"""

fun check(name: String, ok: Boolean) { println((if (ok) "ok    " else "FAIL  ") + name); if (!ok) kotlin.system.exitProcess(1) }
fun fails(b: Brain, q: String): String? = try { b.ask(q); null } catch (e: Exception) { e.message }

fun main() {
    val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 8099), 0)
    srv.createContext("/") { x ->
        asked += JSONObject(x.requestBody.bufferedReader().readText())
        val (code, body) = script.removeFirst()
        val by = body.toByteArray(); x.sendResponseHeaders(code, by.size.toLong()); x.responseBody.use { it.write(by) }
    }
    srv.start()
    val tools = Tools(); val b = Brain(Store(), tools)

    script += reply("max_tokens", THINK); script += reply("end_turn", THINK, text("Sunny."))
    check("blank answer is retried, never 'Done.'", b.ask("weather") == "Sunny.")
    check("low effort and room to answer", asked[0].getJSONObject("output_config").getString("effort") == "low" && asked[0].getInt("max_tokens") >= 4000)

    repeat(3) { script += reply("max_tokens", THINK) }
    check("three blanks gives an honest message", fails(b, "weather")!!.contains("blank"))

    script += reply("end_turn", SEARCH, PAGES, text("Up 158 points."))
    val heard = mutableListOf<String>()
    check("search answer is spoken as it streams", b.ask("market", null) { heard += it } == "Up 158 points." && b.streamedAll && heard == listOf("Up 158 points."))

    script += 529 to """{"error":{"message":"busy"}}"""; script += reply("end_turn", text("Hi."))
    check("overloaded is retried", b.ask("hi") == "Hi.")
    val last = asked.last().getJSONArray("messages").toString()
    check("old web pages, thinking and failed turns are not re-sent", "web_search_tool_result" !in last && "thinking" !in last && "max_tokens" !in last)
    check("chat is remembered", "Up 158 points." in last)

    script += reply("tool_use", TOOL); repeat(2) { script += 500 to "{}" }
    check("drop after a tool reports a problem", fails(b, "text Joe") != null && tools.runs == 1)
    script += reply("end_turn", text("Already sent."))
    check("next question still works", b.ask("did it send") == "Already sent.")
    val m = asked.last().getJSONArray("messages").toString()
    check("no half-finished tool call left behind; she knows it was sent", "tool_use" !in m && "Text sent to Joe" in m)

    script += reply("tool_use", TOOL); script += reply("end_turn", text("Sent it."))
    check("normal tool use", b.ask("text Joe again") == "Sent it." && tools.runs == 2)
    script += reply("end_turn", text("Yep."))
    check("chat continues after a tool", b.ask("ok") == "Yep." && "tool_result" in asked.last().toString())

    script += reply("tool_use", TOOL, TOOL.replace("t1", "t2")); tools.onRun = { b.cutOff = true }
    check("cutting in stops what she hasn't done yet", b.ask("text everybody") == "" && tools.runs == 3)
    tools.onRun = {}; script += reply("end_turn", text("Okay."))
    val z = b.ask("wait")
    check("chat still works after he cuts in", z == "Okay." && "Not done" in asked.last().toString())
    println("All good."); srv.stop(0); kotlin.system.exitProcess(0)
}

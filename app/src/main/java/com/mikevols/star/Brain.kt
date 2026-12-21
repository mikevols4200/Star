package com.mikevols.star

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Talks to the AI brain (free Gemini, or Claude if a Claude key is set) and runs the tools it asks for. */
class Brain(private val store: Store, private val tools: Tools) {

    private val history = JSONArray()

    private fun systemPrompt(): String {
        val now = SimpleDateFormat("EEEE, MMMM d, yyyy, h:mm a", Locale.US).format(Date())
        val accounts = store.accounts.joinToString { "${it.label} (${it.email})${if (it.isDefault) " [default]" else ""}" }.ifBlank { "none yet" }
        return """
            You are Star, a warm, witty voice assistant who lives on Mike's phone. Mike goes by "Capitan".
            Everything you say is read out loud, so talk like a person in a real conversation:
            short answers (usually one to three sentences), no lists, no markdown, no emojis, no links.
            Call him Capitan now and then, not every time.

            You can check and read his email (connected accounts: $accounts), send email,
            read and send text messages, make phone calls, look up contacts, set alarms and timers,
            run his calendar (see what's coming up, add and remove events, set reminders), and keep notes.
            When he asks what's coming up, check the calendar. When he mentions a future appointment
            or job date, offer to put it on the calendar. He works jobs, so keep
            one note per job (like "Smith kitchen") with its materials list, one item per line.
            When he asks to see a note or job, use show_note so it opens on his screen.

            Before you send any email or text, or delete a note, tell him who it's going to and
            what it says in a sentence, and ask "Want me to send it?" Only send after he says yes.
            When summarising emails or texts, give who it's from and the gist, not every word.
            If something fails, tell him plainly what went wrong and what he can do.
            Privacy: emails and texts from banks, credit cards and payment apps, and security codes,
            are kept private on the phone. You'll only see that one arrived and who it's from.
            Just tell him he has one and that he should look at it himself.
            Here is what you know about him. Use it naturally, don't recite it:
            ${memoryText()}
            When he tells you something lasting about himself, his people, his work or his
            preferences, save it with the remember tool without making a fuss about it.

            It is now $now.
        """.trimIndent()
    }

    private fun memoryText() = store.memory.joinToString("\n") { "- " + it }

    /** Returns the words Star should say. Runs on a background thread. */
    fun ask(said: String): String =
        if (store.geminiKey.isNotBlank()) askGemini(said) else askClaude(said)

    fun hasBrain() = store.geminiKey.isNotBlank() || store.apiKey.isNotBlank()

    // ================= Claude =================
    private fun askClaude(said: String): String {
        history.put(JSONObject().put("role", "user").put("content", said))
        repeat(8) {
            val resp = callClaude() ?: run { history.remove(history.length() - 1); throw Exception("no answer") }
            val content = resp.getJSONArray("content")
            history.put(JSONObject().put("role", "assistant").put("content", content))
            if (resp.optString("stop_reason") != "tool_use") {
                trimClaude()
                val sb = StringBuilder()
                for (i in 0 until content.length()) content.getJSONObject(i).let { if (it.optString("type") == "text") sb.append(it.getString("text")) }
                return sb.toString().trim().ifBlank { "Done." }
            }
            val results = JSONArray()
            for (i in 0 until content.length()) {
                val block = content.getJSONObject(i)
                if (block.optString("type") != "tool_use") continue
                val out = tools.run(block.getString("name"), block.optJSONObject("input") ?: JSONObject())
                results.put(JSONObject().put("type", "tool_result").put("tool_use_id", block.getString("id")).put("content", out))
            }
            history.put(JSONObject().put("role", "user").put("content", results))
        }
        trimClaude()
        return "That took more steps than I can manage at once. Try asking a bit more simply."
    }

    private fun trimClaude() {
        while (history.length() > 24) history.remove(0)
        while (history.length() > 0) {
            val first = history.getJSONObject(0)
            if (first.optString("role") == "user" && first.opt("content") is String) break
            history.remove(0)
        }
    }

    private fun callClaude(): JSONObject? {
        val body = JSONObject()
            .put("model", "claude-haiku-5-5")
            .put("max_tokens", 700)
            .put("system", systemPrompt())
            .put("tools", tools.definitions)
            .put("messages", history)
        val c = URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.connectTimeout = 15000; c.readTimeout = 60000; c.doOutput = true
        c.setRequestProperty("content-type", "application/json")
        c.setRequestProperty("x-api-key", store.apiKey)
        c.setRequestProperty("anthropic-version", "2023-06-01")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        if (c.responseCode !in 200..299) return null
        return JSONObject(c.inputStream.bufferedReader().readText())
    }

    // ================= Gemini (free key from aistudio.google.com) =================
    private val gHistory = JSONArray()
    private val geminiModels = listOf("gemini-3.8-flash", "gemini-flash-latest", "gemini-3.6-flash", "gemini-3.5-flash-lite")
    var lastError = ""

    private fun geminiTools(): JSONArray {
        val decls = JSONArray()
        for (i in 0 until tools.definitions.length()) {
            val t = tools.definitions.getJSONObject(i)
            val d = JSONObject().put("name", t.getString("name")).put("description", t.getString("description"))
            val schema = t.getJSONObject("input_schema")
            val props = schema.getJSONObject("properties")
            if (props.length() > 0) {
                val p = JSONObject()
                props.keys().forEach { k ->
                    val src = props.getJSONObject(k)
                    p.put(k, JSONObject().put("type", src.getString("type").uppercase()).put("description", src.optString("description")))
                }
                val param = JSONObject().put("type", "OBJECT").put("properties", p)
                val req = schema.optJSONArray("required")
                if (req != null && req.length() > 0) param.put("required", req)
                d.put("parameters", param)
            }
            decls.put(d)
        }
        return JSONArray().put(JSONObject().put("functionDeclarations", decls))
    }

    private fun askGemini(said: String): String {
        gHistory.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", said))))
        repeat(8) {
            val resp = callGemini() ?: run { gHistory.remove(gHistory.length() - 1); throw Exception(lastError.ifBlank { "no answer" }) }
            val cand = resp.optJSONArray("candidates")?.optJSONObject(0)
            val content = cand?.optJSONObject("content") ?: JSONObject().put("role", "model").put("parts", JSONArray().put(JSONObject().put("text", "Sorry, I lost my train of thought.")))
            if (!content.has("role")) content.put("role", "model")
            val parts = content.optJSONArray("parts") ?: JSONArray()
            gHistory.put(content)
            val calls = (0 until parts.length()).map { parts.getJSONObject(it) }.filter { it.has("functionCall") }
            if (calls.isEmpty()) {
                trimGemini()
                val sb = StringBuilder()
                for (i in 0 until parts.length()) parts.getJSONObject(i).let { if (it.has("text") && !it.optBoolean("thought")) sb.append(it.getString("text")) }
                return sb.toString().trim().ifBlank { "Done." }
            }
            val replies = JSONArray()
            for (p in calls) {
                val fc = p.getJSONObject("functionCall")
                val out = tools.run(fc.getString("name"), fc.optJSONObject("args") ?: JSONObject())
                val fr = JSONObject().put("name", fc.getString("name")).put("response", JSONObject().put("result", out))
                if (fc.has("id")) fr.put("id", fc.getString("id"))
                replies.put(JSONObject().put("functionResponse", fr))
            }
            gHistory.put(JSONObject().put("role", "user").put("parts", replies))
        }
        trimGemini()
        return "That took more steps than I can manage at once. Try asking a bit more simply."
    }

    private fun trimGemini() {
        while (gHistory.length() > 24) gHistory.remove(0)
        while (gHistory.length() > 0) {
            val first = gHistory.getJSONObject(0)
            val p0 = first.optJSONArray("parts")?.optJSONObject(0)
            if (first.optString("role") == "user" && p0 != null && p0.has("text")) break
            gHistory.remove(0)
        }
    }

    private fun callGemini(): JSONObject? {
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt()))))
            .put("contents", gHistory)
            .put("tools", geminiTools())
            .put("generationConfig", JSONObject().put("maxOutputTokens", 1024))
        val order = (listOfNotNull(store.geminiModel) + geminiModels).distinct()
        for (model in order) {
            val c = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent").openConnection() as HttpURLConnection
            c.requestMethod = "POST"; c.connectTimeout = 15000; c.readTimeout = 60000; c.doOutput = true
            c.setRequestProperty("content-type", "application/json")
            c.setRequestProperty("x-goog-api-key", store.geminiKey)
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            if (code in 200..299) {
                store.geminiModel = model
                return JSONObject(c.inputStream.bufferedReader().readText())
            }
            val err = try { c.errorStream?.bufferedReader()?.readText().orEmpty() } catch (e: Exception) { "" }
            lastError = when (code) {
                400 -> if ("API_KEY" in err || "API key" in err) "The Gemini key isn't right. Check it in settings." else "Gemini didn't understand the request."
                401, 403 -> "The Gemini key isn't right. Check it in settings."
                429 -> "I've hit Google's free limit for now. Try again in a minute."
                else -> "Gemini had a problem (code $code)."
            }
            if (code != 404) return null      // only a missing model is worth trying the next one
        }
        return null
    }

    fun clear() { while (history.length() > 0) history.remove(0); while (gHistory.length() > 0) gHistory.remove(0) }
}

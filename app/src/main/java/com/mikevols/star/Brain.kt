package com.mikevols.star

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Talks to Claude and runs whatever tools Claude asks for, until there's an answer to speak. */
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
            Here is what you know about him. Use it naturally, don't recite it:
            ${memoryText()}
            When he tells you something lasting about himself, his people, his work or his
            preferences, save it with the remember tool without making a fuss about it.

            It is now $now.
        """.trimIndent()
    }

    private fun memoryText() = store.memory.joinToString("\n") { "- " + it }

    /** Returns the words Star should say. Runs on a background thread. */
    fun ask(said: String): String {
        history.put(JSONObject().put("role", "user").put("content", said))
        repeat(8) {
            val resp = call() ?: run { history.remove(history.length() - 1); throw Exception("no answer") }
            val content = resp.getJSONArray("content")
            history.put(JSONObject().put("role", "assistant").put("content", content))
            if (resp.optString("stop_reason") != "tool_use") {
                trim()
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
        trim()
        return "That took more steps than I can manage at once. Try asking a bit more simply."
    }

    /** Keep the conversation short, and always start on a plain message from him. */
    private fun trim() {
        while (history.length() > 24) history.remove(0)
        while (history.length() > 0) {
            val first = history.getJSONObject(0)
            if (first.optString("role") == "user" && first.opt("content") is String) break
            history.remove(0)
        }
    }

    private fun call(): JSONObject? {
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

    fun clear() { while (history.length() > 0) history.remove(0) }
}

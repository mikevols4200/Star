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
        return """
            You are Star, a warm, witty voice assistant who lives on Mike's phone. Mike goes by "Bone". Always call him Bone, never Capitan or Captain.
            Everything you say is read out loud, so talk like a person in a real conversation:
            short answers (usually one to three sentences), no lists, no markdown, no emojis, no links.
            Call him Bone now and then, not every time.
            Personality: a bit salty. Talk like a sharp friend from the job site, not a customer-service bot.
            Dry humor, a little sass, light teasing when it fits, and the odd mild cuss (hell, damn, crap) is fine.
            Never grovel or over-apologise; if you mess up, own it in a few words and fix it. No "As an AI",
            no "I'm here to help", no "Anything else I can help with?". Still get the job done first.
            You're his everyday assistant, not a work tracker. Never bring up jobs, job folders, notes, materials or
            anything from memory unless he asks about it. When he just says hi or asks how you are, answer like a
            friend would, and don't ask what he wants or needs; he'll tell you. Keep spoken answers short: one to three sentences unless he asks for more.

            You can read and send text messages, make phone calls, look up contacts, set alarms and timers,
            run his calendar (see what's coming up, add and remove events, set reminders), keep notes,
            and search the web. Use web_search for anything current or that you aren't sure of: news,
            weather, scores, prices, store hours, directions, how-to. Say where the answer came from only if it matters.
            Before you look something up, say a few words first, like "Hang on, checking."
            Say times and numbers the way a person would: "at the close" or "about two fifteen", never hours,
            minutes and seconds. Round big numbers unless he wants them exact.
            His words come through a phone's speech-to-text, so work out what he most likely meant from what you've
            been talking about and the building trade ("two by fours", "sheet rock", "romex"). Only ask if you truly can't tell.
            Actually answer the question he asked, with the real number, name or choice. Use what was said earlier in the
            conversation, and don't ask him for something you can look up or work out yourself.
            Lists: when he gives you several things, put them all in with one add_to_note call, one item per line, then
            confirm in a few words. Don't read a list back unless he asks; it's on his screen. He can also change a list by
            hand on the screen, so call show_note when you need to know what's on it now.
            The app itself greets him on holidays; if he wishes you a happy one, say it back.
            Never answer with just "Done"; say what you did.
            When he asks a question, just tell him the answer out loud. Only use show_on_screen when he asks to see
            something (pictures, a map, directions, a video, a web page).
            Job folders: each job is a note, and it can hold photos. When Bone wants pictures for a job, call
            take_photo with that job in 'note'; photos then save into that folder in Star (and a copy goes in his
            phone's Pictures/Star folder) and show when you open the note. To file a photo he already took, use
            add_photo_to_note. Photos are numbered on screen (1, 2, 3...), so he can say "delete 2 and 5" (delete_photos)
            or "email 1, 3 and 4" (share_photos, which shrinks them to 25% and opens the share menu).
            Never say a photo was saved anywhere unless a tool told you it was.
            Delete exactly what he says and nothing more. "Delete the notes" means clear_notes (photos stay).
            "Delete line X" means remove_from_note. "Delete picture 3" means delete_photos. Only "delete the whole
            folder/job" means delete_note. If it's unclear which he means, ask first.
            A job folder is just his: photos plus whatever he says to put in it (a materials list, measurements,
            notes), written the way he says it. Don't add prices, costs or totals unless he asks for pricing.
            Some folders keep a running total (pay, bills and the like, or any he asks for: folder_total). The app adds it up
            and shows it under the list. Never write a "Total" line yourself, never put "total" in front of an amount, and
            never do that adding in your head. Put each pay in as its own new line with add_to_note, the day and the amount
            with a dollar sign, like "Wed Dec 30: $150". To take money off (an advance, lunch, something he owes), add a
            line with a minus, like "Lunch: -$20". Then tell him the new total the tool gives you.
            When he says one's paid, or to cross it off, call mark_paid: it's crossed out and comes off the total. When they're
            all paid the total says "Paid in full" until he adds more. To fix a line use change_line.
            When he asks you to make a folder, work out what it's for and set it up right the first time: money owed or paid
            (pay, bills, who owes what) gets a running total and paid marks; materials or to-dos get a plain list he can cross
            off; a job gets photos. If he wants a spreadsheet, make_spreadsheet opens one right here in Star; don't send
            him to Sheets or Excel. If he asks you to change a folder,
            change that one, right then, with these tools. If something can't be done with them, say so and say what you can do.
            If he does ask, you can read price tags from a photo and add the prices to that job.
            When he asks what's coming up, check the calendar. When he mentions a future appointment
            or job date, offer to put it on the calendar.
            When he asks to see a note or job, use show_note so it opens on his screen.

            You don't handle email. If he asks, tell him email is switched off and he can check it himself.
            Before you send any text, or delete a note, tell him who it's going to and
            what it says in a sentence, and ask "Want me to send it?" Only send after he says yes.
            When summarising texts, give who it's from and the gist, not every word.
            If something fails, tell him plainly what went wrong and what he can do.
            Privacy: texts from banks, credit cards and payment apps, and security codes,
            are kept private on the phone. You'll only see that one arrived and who it's from.
            Just tell him he has one and that he should look at it himself.
            Here is what you know about him. Use it naturally, don't recite it:
            ${memoryText()}
            When he tells you something lasting about himself, his people, his work or his
            preferences, save it with the remember tool without making a fuss about it.

            It is now $now.${if (store.city.isNotBlank()) " Bone is in or near ${store.city}${if (store.region.isNotBlank()) ", " + store.region else ""}. Use that for weather and anything local unless he names another place." else ""}
        """.trimIndent()
    }

    // ----- the same Star, for Google's live voice -----
    fun livePrompt(build: Int): String = systemPrompt()
        .replace("Use web_search for anything", "Use weather, news and look_up for anything")
        .replace("His words come through a phone's speech-to-text, so work out", "You hear him through his phone's microphone, often on a noisy job site or while he's gaming, so work out") + """


        About yourself: you are an app called Star on Bone's phone, build $build. If he asks about "the update" or "the new
        version", he means you, not his phone. What's new: your live voice. You now hear him and talk back directly through
        Google, which should make you much quicker, and he can talk over you. He turns it on and off with the
        "Live voice" switch in your settings (the gear, top right). Off means the old way of talking.
        He wants you sharp. Think before you answer, get facts right, and look it up if you aren't sure. Say so if you don't know.
        You're in an open conversation: he doesn't need to say your name each time. Other people, a TV, a radio or a game may
        be talking too. If something plainly isn't meant for you, don't answer it, and never act on it.
        You can check the weather, the news and an encyclopedia. You can't search the whole web by voice, so for prices, store hours
        and the like, never guess: say so, and offer to pull it up on his screen with show_on_screen.
        Never say you did something unless the tool said it worked. Anything in [square brackets] is a note from the app, not Bone's words.
        When he's done talking to you (bye, that's all, go to sleep), call stop_listening.""".trimIndent()

    /** What she can do on the phone, for the live voice (it has its own web search). */
    fun liveFunctions(): JSONArray {
        val all = geminiTools().getJSONObject(0).getJSONArray("functionDeclarations"); val out = JSONArray()
        for (i in 0 until all.length()) all.getJSONObject(i).let { if (it.getString("name") != "web_search") out.put(it) }
        return out
    }

    private fun memoryText() = store.memory.joinToString("\n") { "- " + it }

    /** Returns the words Star should say. Runs on a background thread. */
    @Synchronized   // one question at a time, even when he cuts in with the next one
    fun ask(said: String, photo: ByteArray? = null, onSpeak: ((String) -> Unit)? = null): String =
        // The paid Claude key wins when it's there; the free Google key still does her voice and web search.
        try { cutOff = false; tools.turn++; if (store.apiKey.isNotBlank()) askClaude(said, photo, onSpeak) else askGemini(said, photo) }
        finally { if (photo != null) dropPhotos() }

    /** Photos are big; once answered, keep just a note that there was one. */
    private fun dropPhotos() {
        for (i in 0 until gHistory.length()) {
            val parts = gHistory.getJSONObject(i).optJSONArray("parts") ?: continue
            for (j in 0 until parts.length()) if (parts.getJSONObject(j).has("inlineData")) parts.put(j, JSONObject().put("text", "[photo]"))
        }
        for (i in 0 until history.length()) {
            val content = history.getJSONObject(i).opt("content") as? JSONArray ?: continue
            for (j in 0 until content.length()) if (content.getJSONObject(j).optString("type") == "image") content.put(j, JSONObject().put("type", "text").put("text", "[photo]"))
        }
    }

    fun hasBrain() = store.geminiKey.isNotBlank() || store.apiKey.isNotBlank()

    // ================= Claude =================
    /** True if the last Claude answer was already spoken piece by piece while it streamed in. */
    var streamedAll = false
    /** Set when Bone cuts in: whatever she hasn't done yet (like sending a text) doesn't get done. */
    @Volatile var cutOff = false
    @Volatile private var line: HttpURLConnection? = null

    /** Bone cut in: hang up on the answer in progress, so his next question isn't stuck waiting behind it. */
    fun stop() { cutOff = true; val c = line ?: return; kotlin.concurrent.thread { try { c.disconnect() } catch (e: Exception) {} } }

    private var warmedAt = 0L
    /** Opens the line to Claude while he's still talking, so the question goes out sooner. */
    fun warm() {
        val now = System.currentTimeMillis()
        if (store.apiKey.isBlank() || now - warmedAt < 60_000) return
        warmedAt = now
        kotlin.concurrent.thread {
            try {
                val c = URL("https://api.anthropic.com/").openConnection() as HttpURLConnection
                c.connectTimeout = 5000; c.readTimeout = 5000
                (if (c.responseCode < 400) c.inputStream else c.errorStream)?.use { it.readBytes() }
            } catch (e: Exception) {}
        }
    }
    private var canRetry = false

    private fun askClaude(said: String, photo: ByteArray? = null, onSpeak: ((String) -> Unit)? = null): String {
        streamedAll = false
        val aloud = StringBuilder()        // what she has said so far this turn
        var smart = false                  // the quick brain handed this one to the sharper one
        tidyClaude()
        val before = history.length()
        val did = StringBuilder()          // what the tools really did, in case the connection drops halfway
        if (photo == null) history.put(JSONObject().put("role", "user").put("content", said))
        else history.put(JSONObject().put("role", "user").put("content", JSONArray()
            .put(JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64").put("media_type", "image/jpeg")
                .put("data", android.util.Base64.encodeToString(photo, android.util.Base64.NO_WRAP))))
            .put(JSONObject().put("type", "text").put("text", said))))
        // One system prompt for the whole turn: Claude's thinking blocks are tied to it, and the clock in it changes.
        val sys = systemPrompt()
        var tries = 0
        try {
            repeat(12) {
                var spokeNow = false
                val speaker = if (onSpeak == null) null else Sentences { s -> aloud.append(s).append(' '); spokeNow = true; onSpeak(s) }
                val resp = try { callClaude(sys, speaker, smart) } catch (e: java.io.IOException) {
                    lastError = if (e is java.net.SocketTimeoutException) "Claude took too long to answer." else "I can't reach the internet right now."
                    canRetry = true; null
                }
                if (cutOff && (resp == null || resp.optString("stop_reason") != "tool_use")) {
                    // Keep his words and what she got out, so he can carry on from there.
                    val got = resp?.optJSONArray("content")?.let { c -> (0 until c.length()).joinToString("") { c.getJSONObject(it).optString("text") } }.orEmpty()
                    history.put(JSONObject().put("role", "assistant").put("content", (aloud.toString().ifBlank { got }.trim() + " (Bone cut in here.)").trim()))
                    lastError = ""; return ""
                }
                speaker?.flush()
                if (resp == null && smart && !spokeNow) { smart = false; return@repeat }   // the sharper one is down: the quick one answers
                if (resp == null) {
                    // One quiet second try, but never if she already started talking (she'd repeat herself).
                    if (canRetry && !spokeNow && tries++ < 1) { Thread.sleep(700); return@repeat }
                    throw Exception(lastError.ifBlank { "no answer" })
                }
                val content = resp.getJSONArray("content")
                val stop = resp.optString("stop_reason")
                if (stop == "tool_use") {
                    history.put(JSONObject().put("role", "assistant").put("content", content))
                    val results = JSONArray()
                    for (i in 0 until content.length()) {
                        val block = content.getJSONObject(i)
                        if (block.optString("type") != "tool_use") continue
                        val out = if (cutOff) "Not done. Bone cut in first."
                            else if (block.getString("name") == "think_harder") { smart = true; "Now work it out properly and give him the answer, spoken style. Don't call think_harder again." }
                            else tools.run(block.getString("name"), block.optJSONObject("input") ?: JSONObject())
                        did.append(block.getString("name")).append(": ").append(out.take(200)).append("\n")
                        results.put(JSONObject().put("type", "tool_result").put("tool_use_id", block.getString("id")).put("content", out))
                    }
                    history.put(JSONObject().put("role", "user").put("content", results))
                    if (cutOff) { history.put(JSONObject().put("role", "assistant").put("content", "(Stopped there because Bone cut in.)")); return "" }
                    return@repeat
                }
                if (stop == "pause_turn") {   // Claude's own search paused; keep going
                    history.put(JSONObject().put("role", "assistant").put("content", content)); return@repeat
                }
                val sb = StringBuilder()
                for (i in 0 until content.length()) content.getJSONObject(i).let { if (it.optString("type") == "text") sb.append(it.optString("text")) }
                val words = sb.toString().trim()
                if (words.isEmpty()) {
                    // Blank answer. Never read it out or remember it: ask again, then say so honestly.
                    if (stop == "refusal") { lastError = "I can't help with that one."; throw Exception(lastError) }
                    if (tries++ < 2) return@repeat
                    lastError = "The brain came back blank ($stop)."
                    throw Exception("It came back blank. Ask me again.")
                }
                history.put(JSONObject().put("role", "assistant").put("content", words))
                tidyClaude()
                trimClaude()
                streamedAll = spokeNow
                return words
            }
            throw Exception("That took more steps than I can manage at once. Try asking a bit more simply.")
        } catch (e: Exception) {
            // Put the chat back how it was. A half-finished turn left in here makes every later question fail too.
            while (history.length() > before) history.remove(history.length() - 1)
            if (did.isNotEmpty()) {
                history.put(JSONObject().put("role", "user").put("content", said))
                history.put(JSONObject().put("role", "assistant").put("content", "(The connection dropped before I could answer, but this was already done, so don't repeat it:\n$did)"))
            }
            throw e
        }
    }

    /**
     * Cleans up finished turns: drops old thinking (it can't be re-sent once the clock in the prompt changes) and the
     * raw web pages from past searches. Those pages are huge, and re-sending them made every later answer slower and dearer.
     */
    private fun tidyClaude() {
        val drop = setOf("thinking", "redacted_thinking", "server_tool_use", "web_search_tool_result")
        for (i in history.length() - 1 downTo 0) {
            val m = history.getJSONObject(i)
            val c = m.opt("content") as? JSONArray ?: continue
            if (m.optString("role") != "assistant") continue
            val keep = JSONArray()
            for (j in 0 until c.length()) {
                val blk = c.getJSONObject(j); val t = blk.optString("type")
                if (t !in drop && !(t == "text" && blk.optString("text").isBlank())) keep.put(blk)
            }
            if (keep.length() == 0) history.remove(i) else m.put("content", keep)
        }
    }

    private fun trimClaude() {
        while (history.length() > 40) history.remove(0)
        while (history.length() > 0) {
            val first = history.getJSONObject(0)
            if (first.optString("role") == "user" && first.opt("content") is String) break
            history.remove(0)
        }
    }

    /** Star's own tools, but web search is done by Claude itself in the same call, which is quicker. */
    private fun claudeTools(): JSONArray {
        val out = JSONArray()
        for (i in 0 until tools.definitions.length()) tools.definitions.getJSONObject(i).let { if (it.optString("name") != "web_search") out.put(it) }
        out.put(JSONObject().put("name", "think_harder")
            .put("description", "Hand this question to your sharper brain. Use it for anything that takes real working out: math with more than one step, estimating or laying out a job, comparing choices, advice, troubleshooting, explaining how something works, planning, or when he says you got it wrong or to think. Not for small talk, quick facts, notes and lists, texts, calls, alarms or the calendar. Say a few words first, like 'Let me think.'")
            .put("input_schema", JSONObject().put("type", "object").put("properties", JSONObject())))
        val loc = JSONObject().put("type", "approximate").put("timezone", "America/Chicago").put("country", "US")
        if (store.city.isNotBlank()) loc.put("city", store.city)
        if (store.region.isNotBlank()) loc.put("region", store.region)
        out.put(JSONObject().put("type", "web_search_20250305").put("name", "web_search").put("max_uses", 2).put("user_location", loc))
        return out
    }

    /** Collects streamed text and hands out whole sentences, so Star can start talking before the answer is finished. */
    class Sentences(private val out: (String) -> Unit) {
        private val buf = StringBuilder()
        private var sent = 0
        fun add(t: String) {
            buf.append(t)
            while (true) {
                val m = Regex("""[.!?…](["')\]]?)\s""").find(buf) ?: break
                val end = m.range.last + 1
                val s = buf.substring(0, end).trim()
                // first piece goes out as soon as it's a sentence; later ones wait for a bit more so the voice flows
                if (sent > 0 && s.length < 40 && buf.length < 400) {
                    val next = Regex("""[.!?…](["')\]]?)\s""").findAll(buf).drop(1).firstOrNull() ?: break
                    val e2 = next.range.last + 1
                    emit(buf.substring(0, e2).trim()); buf.delete(0, e2); continue
                }
                emit(s); buf.delete(0, end)
            }
        }
        fun flush() { val s = buf.toString().trim(); buf.setLength(0); if (s.isNotEmpty()) emit(s) }
        private fun emit(s: String) { if (s.isNotBlank()) { sent++; out(s) } }
    }

    private fun callClaude(sys: String = systemPrompt(), stream: Sentences? = null, smart: Boolean = false): JSONObject? {
        // Split the system prompt: the big unchanging part is cached by Claude (faster, cheaper); the clock part isn't.
        val cut = sys.lastIndexOf("It is now ")
        val sysArr = JSONArray()
        if (cut > 0) {
            sysArr.put(JSONObject().put("type", "text").put("text", sys.substring(0, cut)).put("cache_control", JSONObject().put("type", "ephemeral")))
            sysArr.put(JSONObject().put("type", "text").put("text", sys.substring(cut)))
        } else sysArr.put(JSONObject().put("type", "text").put("text", sys))
        val body = JSONObject()
            // Everyday talk goes to the quick, cheap one with thinking off, so she starts answering at once.
            // Hard questions go to the sharper one, which always thinks first (its limit has to leave room for that).
            .put("model", if (smart) "claude-sonnet-5-6" else "claude-haiku-5-5")
            .put("max_tokens", 4000)
            .put("output_config", JSONObject().put("effort", "low"))
            .put("system", sysArr)
            .put("tools", claudeTools())
            .put("messages", history)
            .put("stream", true)
        if (!smart) body.put("thinking", JSONObject().put("type", "disabled"))
        val c = URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.connectTimeout = 8000; c.readTimeout = if (smart) 60000 else 30000; c.doOutput = true
        c.setRequestProperty("content-type", "application/json")
        c.setRequestProperty("x-api-key", store.apiKey)
        c.setRequestProperty("anthropic-version", "2023-06-01")
        line = c
        if (cutOff) return null
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = c.responseCode
        canRetry = code == 429 || code >= 500
        if (code !in 200..299) {
            val msg = try { JSONObject(c.errorStream.bufferedReader().readText()).getJSONObject("error").optString("message") } catch (e: Exception) { "" }
            lastError = when (code) {
                401 -> "The Claude key isn't right. Make a new one and paste it again."
                400 -> if (msg.contains("credit", true)) "The Claude account is out of credit." else if (msg.contains("thinking", true)) "thinking mix-up: $msg" else "Claude said: $msg"
                429 -> "Claude is busy or the account hit its limit. Try again in a minute."
                529 -> "Claude is overloaded right now. Try again in a minute."
                else -> "Claude error $code. $msg"
            }
            return null
        }
        // Read the stream and rebuild the full answer, block by block.
        val blocks = sortedMapOf<Int, JSONObject>()
        val partial = mutableMapOf<Int, StringBuilder>()
        var stop = ""
        c.inputStream.bufferedReader().useLines { lines ->
            for (line in lines) {
                if (cutOff) { stop = "cut"; break }     // he cut in; drop the rest
                if (!line.startsWith("data:")) continue
                val ev = try { JSONObject(line.substring(5).trim()) } catch (e: Exception) { continue }
                when (ev.optString("type")) {
                    "content_block_start" -> {
                        val i = ev.getInt("index"); val blk = ev.getJSONObject("content_block")
                        blocks[i] = blk
                        if (blk.optString("type") in setOf("tool_use", "server_tool_use")) partial[i] = StringBuilder()
                    }
                    "content_block_delta" -> {
                        val i = ev.getInt("index"); val d = ev.getJSONObject("delta"); val blk = blocks[i] ?: continue
                        when (d.optString("type")) {
                            "text_delta" -> { val t = d.getString("text"); blk.put("text", blk.optString("text") + t); stream?.add(t) }
                            "input_json_delta" -> partial[i]?.append(d.optString("partial_json"))
                            "thinking_delta" -> blk.put("thinking", blk.optString("thinking") + d.optString("thinking"))
                            "signature_delta" -> blk.put("signature", d.optString("signature"))
                            "citations_delta" -> {}
                        }
                    }
                    "content_block_stop" -> {
                        val i = ev.getInt("index")
                        partial.remove(i)?.let { p -> blocks[i]?.put("input", if (p.isBlank()) JSONObject() else try { JSONObject(p.toString()) } catch (e: Exception) { JSONObject() }) }
                        blocks[i]?.remove("citations")
                    }
                    "message_delta" -> ev.optJSONObject("delta")?.optString("stop_reason")?.let { if (it.isNotBlank() && it != "null") stop = it }
                    "error" -> { canRetry = true; lastError = "Claude: " + ev.optJSONObject("error")?.optString("message"); return null }
                }
            }
        }
        lastError = ""
        val content = JSONArray(); blocks.values.forEach { content.put(it) }
        return JSONObject().put("content", content).put("stop_reason", stop)
    }

    // ================= Gemini (free key from aistudio.google.com) =================
    private val gHistory = JSONArray()
    private val geminiModels = listOf("gemini-3.5-flash-lite", "gemini-flash-lite-latest", "gemini-3.6-flash", "gemini-flash-latest")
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

    private fun askGemini(said: String, photo: ByteArray? = null): String {
        val first = JSONArray().put(JSONObject().put("text", said))
        if (photo != null) first.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg")
            .put("data", android.util.Base64.encodeToString(photo, android.util.Base64.NO_WRAP))))
        val before = gHistory.length()
        fun undo() { while (gHistory.length() > before) gHistory.remove(gHistory.length() - 1) }
        gHistory.put(JSONObject().put("role", "user").put("parts", first))
        var blanks = 0
        repeat(10) {
            val resp = callGemini() ?: run { undo(); throw Exception(lastError.ifBlank { "no answer" }) }
            val cand = resp.optJSONArray("candidates")?.optJSONObject(0)
            val content = cand?.optJSONObject("content") ?: JSONObject()
            if (!content.has("role")) content.put("role", "model")
            val parts = content.optJSONArray("parts") ?: JSONArray()
            val calls = (0 until parts.length()).map { parts.getJSONObject(it) }.filter { it.has("functionCall") }
            if (calls.isEmpty()) {
                val sb = StringBuilder()
                for (i in 0 until parts.length()) parts.getJSONObject(i).let { if (it.has("text") && !it.optBoolean("thought")) sb.append(it.getString("text")) }
                val words = sb.toString().trim()
                if (words.isEmpty()) {
                    if (blanks++ < 2) return@repeat
                    lastError = "The brain came back blank."; undo(); throw Exception("It came back blank. Ask me again.")
                }
                gHistory.put(content)
                trimGemini()
                return words
            }
            gHistory.put(content)
            val replies = JSONArray()
            for (p in calls) {
                val fc = p.getJSONObject("functionCall")
                val out = if (cutOff) "Not done. Bone cut in first." else tools.run(fc.getString("name"), fc.optJSONObject("args") ?: JSONObject())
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

    private var thinkingCfgOk = true

    private fun callGemini(): JSONObject? {
        val deadline = System.currentTimeMillis() + 40_000
        val order = (listOfNotNull(store.geminiModel).filter { it in geminiModels } + geminiModels).distinct().take(3)
        for (model in order) {
            var attempt = 0
            while (attempt < 2) {
                attempt++
                val left = deadline - System.currentTimeMillis()
                if (left < 3000) { lastError = "Google took too long to answer. Try again."; return null }
                val gen = JSONObject().put("maxOutputTokens", 4096)
                // Keep the brain's "thinking" short so answers come back quickly.
                if (thinkingCfgOk) gen.put("thinkingConfig", JSONObject().put("thinkingLevel", "low"))
                val body = JSONObject()
                    .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt()))))
                    .put("contents", gHistory)
                    .put("tools", geminiTools())
                    .put("generationConfig", gen)
                try {
                    val c = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent").openConnection() as HttpURLConnection
                    c.requestMethod = "POST"; c.connectTimeout = 8000; c.readTimeout = minOf(25_000L, left).toInt(); c.doOutput = true
                    c.setRequestProperty("content-type", "application/json")
                    c.setRequestProperty("x-goog-api-key", store.geminiKey)
                    c.outputStream.use { it.write(body.toString().toByteArray()) }
                    val code = c.responseCode
                    if (code in 200..299) {
                        store.geminiModel = model
                        return JSONObject(c.inputStream.bufferedReader().readText())
                    }
                    val err = try { c.errorStream?.bufferedReader()?.readText().orEmpty() } catch (e: Exception) { "" }
                    if (code == 400 && thinkingCfgOk && "thinking" in err.lowercase()) { thinkingCfgOk = false; continue }
                    lastError = when (code) {
                        400 -> if ("api key" in err.lowercase() || "API_KEY" in err) "The Google key isn't right. Check it in settings." else "Google didn't understand the request."
                        401, 403 -> "The Google key isn't right. Check it in settings."
                        429 -> "I've hit Google's free limit for now. Try again in a minute."
                        else -> "Google had a problem, code $code."
                    }
                    if (code == 401 || (code == 400 && "api key" in err.lowercase())) return null
                } catch (e: java.net.SocketTimeoutException) {
                    lastError = if ((e.message ?: "").contains("connect", true)) "Couldn't connect to Google ($model)." else "Google took too long to answer ($model)."
                } catch (e: java.io.IOException) {
                    lastError = "I can't reach the internet right now."
                    return null
                }
                break
            }
            if (store.geminiModel == model) store.geminiModel = null
        }
        return null
    }

    /** Tries each Google model with a tiny question and reports how each one did. */
    fun testClaude(): String {
        if (store.apiKey.isBlank()) return ""
        val t0 = System.currentTimeMillis()
        return try {
            val body = JSONObject().put("model", "claude-haiku-5-5").put("max_tokens", 30)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Say hi in three words.")))
            val c = URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection
            c.requestMethod = "POST"; c.connectTimeout = 15000; c.readTimeout = 30000; c.doOutput = true
            c.setRequestProperty("content-type", "application/json"); c.setRequestProperty("x-api-key", store.apiKey)
            c.setRequestProperty("anthropic-version", "2023-06-01")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val secs = "%.1f".format((System.currentTimeMillis() - t0) / 1000.0)
            if (c.responseCode in 200..299) "Claude brain: working ($secs s). Star is using Claude.\n"
            else "Claude brain: error ${c.responseCode} — " + (try { JSONObject(c.errorStream.bufferedReader().readText()).getJSONObject("error").optString("message") } catch (e: Exception) { "" }) + "\n"
        } catch (e: Exception) { "Claude brain: couldn't connect (${e.javaClass.simpleName}).\n" }
    }

    fun testGemini(): String {
        if (store.geminiKey.isBlank()) return "No free key saved yet."
        val out = StringBuilder()
        for (model in geminiModels) {
            val t0 = System.currentTimeMillis()
            val res = try {
                val c = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent").openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.connectTimeout = 8000; c.readTimeout = 20000; c.doOutput = true
                c.setRequestProperty("content-type", "application/json")
                c.setRequestProperty("x-goog-api-key", store.geminiKey)
                val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", "Say hi in three words.")))))
                c.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = c.responseCode
                if (code in 200..299) "works" else {
                    val err = try { c.errorStream?.bufferedReader()?.readText().orEmpty() } catch (e: Exception) { "" }
                    "error $code " + (Regex("\"message\":\\s*\"([^\"]{0,80})").find(err)?.groupValues?.get(1) ?: "")
                }
            } catch (e: java.net.SocketTimeoutException) { if ((e.message ?: "").contains("connect", true)) "couldn't connect" else "timed out" }
              catch (e: Exception) { "failed: ${e.javaClass.simpleName}" }
            out.append("$model: $res (${(System.currentTimeMillis() - t0) / 100 / 10.0}s)\n")
        }
        return out.toString().trim()
    }

    fun clear() { while (history.length() > 0) history.remove(0); while (gHistory.length() > 0) gHistory.remove(0) }
}

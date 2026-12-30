package com.mikevols.star

import org.json.JSONArray
import org.json.JSONObject

/** What is said over the line to Google's live voice. No Android here, so test/run.sh can check it. */
object LiveWire {
    const val URL = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key="
    val MODELS = listOf("gemini-4-live", "gemini-3.8-live")

    private fun own(name: String, what: String) = JSONObject().put("name", name).put("description", what)

    /** The first message: who she is, her voice, what she can do. [handle] picks up an earlier conversation. */
    fun setup(model: String, voice: String, prompt: String, functions: JSONArray, handle: String?): String {
        val f = FreeWeb.definitions()       // never Google's own search: a free key gets the whole call refused for it
        for (i in 0 until functions.length()) f.put(functions.getJSONObject(i))
        f.put(own("current_time", "The exact time and date right now. Call it whenever the time or date matters, such as before setting reminders or alarms."))
        f.put(own("stop_listening", "Ends the conversation until he says Hey Star again. Call it when he says goodbye, that's all, go to sleep, or stop listening."))
        // Wait for each job's result, so she never says something is done before it is.
        for (i in 0 until f.length()) f.getJSONObject(i).put("behavior", "BLOCKING")
        return JSONObject().put("setup", JSONObject()
            .put("model", "models/$model")
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject().put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice)))))
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt))))
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", f)))
            .put("realtimeInputConfig", JSONObject().put("automaticActivityDetection", JSONObject()
                .put("startOfSpeechSensitivity", "START_SENSITIVITY_LOW").put("silenceDurationMs", 700).put("prefixPaddingMs", 100)))
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())
            .put("sessionResumption", JSONObject().apply { if (!handle.isNullOrBlank()) put("handle", handle) })
            // Old talk is dropped as it goes, so a long chat stays quick and under Google's free limit.
            .put("contextWindowCompression", JSONObject().put("triggerTokens", 24000).put("slidingWindow", JSONObject().put("targetTokens", 12000)))
        ).toString()
    }

    fun text(t: String) = JSONObject().put("realtimeInput", JSONObject().put("text", t)).toString()
    fun audio(b64: String) = JSONObject().put("realtimeInput", JSONObject().put("audio", JSONObject().put("data", b64).put("mimeType", "audio/pcm;rate=16000"))).toString()
    fun picture(b64: String) = JSONObject().put("realtimeInput", JSONObject().put("video", JSONObject().put("data", b64).put("mimeType", "image/jpeg"))).toString()
    fun micOff() = JSONObject().put("realtimeInput", JSONObject().put("audioStreamEnd", true)).toString()
    fun done(id: String, name: String, result: String) = JSONObject().put("toolResponse", JSONObject().put("functionResponses", JSONArray().put(
        JSONObject().put("id", id).put("name", name).put("response", JSONObject().put("result", result))))).toString()

    class Call(val id: String, val name: String, val args: JSONObject)
    /** One message from Google, taken apart. */
    class News(o: JSONObject) {
        val ready = o.has("setupComplete")
        private val sc: JSONObject? = o.optJSONObject("serverContent")
        val interrupted = sc?.optBoolean("interrupted") == true
        val turnOver = sc?.optBoolean("turnComplete") == true
        val hisWords = sc?.optJSONObject("inputTranscription")?.optString("text").orEmpty()
        val herWords = sc?.optJSONObject("outputTranscription")?.optString("text").orEmpty()
        val sound = mutableListOf<Pair<String, Int>>()        // base64 sound, and its rate
        val calls = mutableListOf<Call>()
        val cancelled = mutableSetOf<String>()
        val goingAway = o.has("goAway")
        val handle: String? = o.optJSONObject("sessionResumptionUpdate")?.takeIf { it.optBoolean("resumable") }?.optString("newHandle")?.takeIf { it.isNotBlank() }
        init {
            sc?.optJSONObject("modelTurn")?.optJSONArray("parts")?.let { p ->
                for (i in 0 until p.length()) p.optJSONObject(i)?.optJSONObject("inlineData")?.let { d ->
                    if (d.optString("mimeType").startsWith("audio") && d.optString("data").isNotEmpty())
                        sound += d.getString("data") to (Regex("rate=(\\d+)").find(d.optString("mimeType"))?.groupValues?.get(1)?.toIntOrNull() ?: 24000)
                }
            }
            o.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { a ->
                for (i in 0 until a.length()) a.getJSONObject(i).let { calls += Call(it.optString("id"), it.optString("name"), it.optJSONObject("args") ?: JSONObject()) }
            }
            o.optJSONObject("toolCallCancellation")?.optJSONArray("ids")?.let { a -> for (i in 0 until a.length()) cancelled += a.getString(i) }
        }
    }

    /** Why the line dropped, in words Bone can use. */
    fun why(code: Int, reason: String): String {
        val r = reason.lowercase()
        return when {
            "quota" in r || "exhausted" in r || "rate limit" in r || code == 429 -> "Google turned down the live voice. It says the free allowance is used up."
            "api key" in r || "api_key" in r || code == 401 || code == 403 -> "Google won't take the key. Check the Google key in settings."
            "billing" in r -> "Google wants billing turned on for this."
            reason.isNotBlank() -> "Google's live voice said: ${reason.take(140)}"
            else -> "I can't get through to Google's live voice ($code)."
        }
    }
}

/**
 * Keeps her from hearing herself. While she's making sound, Google gets silence, until somebody louder than her talks;
 * then it gets that voice from its first word. One frame = 20 ms.
 */
class LiveGate(private val ear: BargeIn = BargeIn()) {
    private val held = ArrayDeque<ShortArray>()
    private var open = 0            // frames since it opened; 0 = shut
    private var wasHer = false

    /** [her] = how loud she is right now, null when she's quiet. Returns what to send. */
    fun frame(mic: ShortArray, her: Double?): List<ShortArray> {
        val trip = ear.frame(BargeIn.db(mic, 0, mic.size), her)
        if (her == null) { if (wasHer) { ear.newClip(); held.clear() }; wasHer = false; open = 0; return listOf(mic) }
        if (!wasHer) { wasHer = true; ear.newClip(); held.clear() }
        if (open > 0) {
            if (++open <= 100) return listOf(mic)
            open = 0; ear.falseAlarm()      // two seconds and Google heard nobody: a bang or a truck
        }
        held.addLast(mic); if (held.size > 30) held.removeFirst()
        if (!trip) return listOf(ShortArray(mic.size))
        open = 1
        return held.toList().also { held.clear() }
    }
    fun realVoice() = ear.realVoice()
}

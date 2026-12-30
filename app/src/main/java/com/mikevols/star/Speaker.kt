package com.mikevols.star

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Natural-sounding voice from Google's AI voices, using the same free key as the brain.
 * Returns a WAV file to play, or null (with lastError set) so Star can fall back to the phone's voice.
 */
class Speaker(private val ctx: Context, private val store: Store) {

    var lastError = ""

    companion object {
        // Studio (fal) voices, women first since that's what Bone wants.
        val STUDIO = listOf(
            "Ashley" to "warm, easy-going", "Sarah" to "friendly, natural", "Olivia" to "bright, clear", "Julia" to "calm, smooth",
            "Deborah" to "mature, relaxed", "Wendy" to "cheerful", "Elizabeth" to "polished", "Luna" to "soft, laid-back",
            "Jessica" to "casual", "Lauren" to "confident", "Kayla" to "upbeat", "Chloe" to "young, lively",
            "Celeste" to "gentle", "Pippa" to "British", "Serena" to "smooth, low", "Victoria" to "classy",
            "Craig" to "man, friendly", "Callum" to "man, Scottish-ish", "Dennis" to "man, relaxed")
        /** name to a short description; men first since that's what Bone wants. */
        val VOICES = listOf(
            "Algenib" to "man, gravelly", "Charon" to "man, calm and clear", "Orus" to "man, firm",
            "Fenrir" to "man, lively", "Puck" to "man, upbeat", "Iapetus" to "man, clear",
            "Umbriel" to "man, easy-going", "Alnilam" to "man, steady", "Achird" to "man, friendly",
            "Sadaltager" to "man, knowledgeable", "Enceladus" to "man, breathy", "Rasalgethi" to "man, informative",
            "Gacrux" to "woman, mature", "Sulafat" to "woman, warm", "Kore" to "woman, firm",
            "Aoede" to "woman, breezy", "Leda" to "woman, youthful", "Achernar" to "woman, soft"
        )
        private val TTS_MODELS = listOf("gemini-3.8-flash-tts", "gemini-3.8-flash-lite-tts", "gemini-3.1-flash-tts-preview", "gemini-2.5-flash-preview-tts")
    }

    private var workingModel: String? = null
    private var useInteractions = true
    /** After Google's voice fails, use the phone's voice for a few minutes instead of making Bone wait on every answer. */
    private var restUntil = 0L
    fun tryAgainNow() { restUntil = 0L; falRestUntil = 0L }

    // ----- one clip, quickly -----
    @Volatile private var falRestUntil = 0L
    @Volatile var falError = ""; private set

    /**
     * One piece of speech. The studio voice gets a short head start; if it's slow or failing, Google's voice is asked
     * as well and the first one back is used. A studio voice that let him down rests, so the next answer doesn't wait too.
     * Null means both are out: use the phone's own voice.
     */
    fun clip(text: String, studio: Boolean, voice: String?, name: String, first: Boolean): File? {
        val cap = (if (first) 6500L else 10_000L) + text.length * (if (first) 10L else 25L)
        val google = if (store.geminiKey.isBlank()) null else ({ synth(text, if (studio) store.naturalVoice else voice ?: store.naturalVoice, name + "g") })
        if (!studio) return Race.run(cap, cap, { google?.invoke() }, null) ?: run { if (lastError.isBlank()) lastError = "Google's voice was too slow"; null }
        if (System.currentTimeMillis() < falRestUntil) return if (google == null) null else Race.run(cap, cap, google, null)
        val t0 = System.currentTimeMillis(); var falOk = false
        val f = Race.run(cap, if (first) 2500L else 5000L, { falTry(text, voice ?: store.studioVoice, name)?.also { falOk = true } }, google)
        if (!falOk) {
            val money = Regex("isn't right|credit|top-up|locked", RegexOption.IGNORE_CASE).containsMatchIn(falError)
            if (falError.isBlank()) falError = "fal voice was too slow (${(System.currentTimeMillis() - t0) / 1000} s)"
            falRestUntil = System.currentTimeMillis() + if (money) 10 * 60_000L else 60_000L
        }
        if (f == null || !falOk) lastError = falError
        return f
    }

    private fun falTry(text: String, voice: String, name: String): File? {
        falError = ""
        return synthFal(text, voice, name).also { if (it == null) falError = lastError }
    }

    private var warmedAt = 0L
    /** Opens the line to the studio voice while he's still talking, so her first words come sooner. */
    fun warm() {
        val now = System.currentTimeMillis()
        if (store.falKey.isBlank() || store.voiceMode != "studio" || now - warmedAt < 60_000) return
        warmedAt = now
        kotlin.concurrent.thread {
            try {
                val c = URL("https://fal.run/").openConnection() as HttpURLConnection
                c.connectTimeout = 5000; c.readTimeout = 5000
                (if (c.responseCode < 400) c.inputStream else c.errorStream)?.use { it.readBytes() }
            } catch (e: Exception) {}
        }
    }

    /** Studio voice through fal.ai (Inworld TTS-1.5 Max): the most human-sounding one, about a penny per 1,000 letters. */
    fun synthFal(text: String, voice: String = store.studioVoice, name: String = "say"): File? {
        if (store.falKey.isBlank()) { lastError = "No fal key saved."; return null }
        return try {
            val c = java.net.URL("https://fal.run/fal-ai/inworld-tts").openConnection() as java.net.HttpURLConnection
            c.requestMethod = "POST"; c.connectTimeout = 6000; c.readTimeout = 10000 + text.length * 10; c.doOutput = true
            c.setRequestProperty("Authorization", "Key " + store.falKey)
            c.setRequestProperty("Content-Type", "application/json")
            val body = org.json.JSONObject().put("text", text.take(1900)).put("voice", voice).put("sample_rate_hertz", 24000)
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            if (code !in 200..299) {
                val msg = try { c.errorStream.bufferedReader().readText().take(160) } catch (e: Exception) { "" }
                lastError = when (code) { 401, 403 -> "fal key isn't right (or fal account needs a top-up): $msg"; 402 -> "fal account is out of credit."; else -> "fal voice error $code $msg" }
                return null
            }
            val url = org.json.JSONObject(c.inputStream.bufferedReader().readText()).getJSONObject("audio").getString("url")
            val f = File(ctx.cacheDir, "$name.wav")
            java.net.URL(url).openConnection().apply { connectTimeout = 6000; readTimeout = 10000 }.getInputStream().use { inp -> f.outputStream().use { inp.copyTo(it) } }
            lastError = ""; f
        } catch (e: Exception) { lastError = "fal voice: ${e.javaClass.simpleName}"; null }
    }

    /** fal credit left in dollars, or null if fal won't say (some keys can't see billing). */
    fun falBalance(): Double? {
        if (store.falKey.isBlank()) return null
        return try {
            val c = java.net.URL("https://api.fal.ai/v1/account/billing?expand=credits").openConnection() as java.net.HttpURLConnection
            c.connectTimeout = 10000; c.readTimeout = 15000
            c.setRequestProperty("Authorization", "Key " + store.falKey); c.setRequestProperty("Accept", "application/json")
            if (c.responseCode !in 200..299) return null
            org.json.JSONObject(c.inputStream.bufferedReader().readText()).optJSONObject("credits")?.optDouble("current_balance")?.takeIf { !it.isNaN() }
        } catch (e: Exception) { null }
    }

    fun synth(text: String, voice: String = store.naturalVoice, name: String = "say"): File? {
        if (store.geminiKey.isBlank()) { lastError = "No Google key saved."; return null }
        val now = System.currentTimeMillis()
        if (now < restUntil) { if (lastError.isBlank()) lastError = "Google's voice is resting after a problem"; return null }
        giveUpAt = now + 8000 + text.length * 25L
        val models = (listOfNotNull(workingModel) + TTS_MODELS).distinct()
        for (model in models) {
            val audio = (if (useInteractions) tryInteractions(model, text, voice) else null) ?: tryGenerate(model, text, voice)
            if (audio != null) { workingModel = model; return toWavFile(audio, name) }
            if (lastError.startsWith("limit") || lastError.startsWith("key") || giveUpAt - System.currentTimeMillis() < 1500) break
        }
        restUntil = System.currentTimeMillis() + 5 * 60_000L
        return null
    }

    /** The newer way Google's docs describe. */
    private fun tryInteractions(model: String, text: String, voice: String): ByteArray? {
        val body = JSONObject()
            .put("model", model)
            .put("input", JSONArray().put(JSONObject().put("type", "user_input").put("content", JSONArray().put(
                JSONObject().put("type", "text").put("text", text)
                    .put("annotations", JSONArray().put(JSONObject().put("type", "speech_metadata").put("style", "warm, relaxed and conversational")))))))
            .put("response_format", JSONObject().put("type", "audio"))
            .put("generation_config", JSONObject().put("speech_config", JSONArray().put(JSONObject().put("voice", voice))))
        return post("https://generativelanguage.googleapis.com/v1beta/interactions", body, interactions = true)
    }

    /** The older way, as a backup. */
    private fun tryGenerate(model: String, text: String, voice: String): ByteArray? {
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", text)))))
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject().put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice)))))
        return post("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent", body, interactions = false)
    }

    private var giveUpAt = 0L

    private fun post(url: String, body: JSONObject, interactions: Boolean): ByteArray? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.connectTimeout = 5000; c.readTimeout = (giveUpAt - System.currentTimeMillis()).coerceAtLeast(1000).toInt(); c.doOutput = true
        c.setRequestProperty("content-type", "application/json")
        c.setRequestProperty("x-goog-api-key", store.geminiKey)
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = c.responseCode
        if (code in 200..299) {
            val type = c.contentType.orEmpty()
            if (type.startsWith("audio/")) c.inputStream.readBytes()
            else findAudio(JSONObject(c.inputStream.bufferedReader().readText())) ?: run { lastError = "no audio came back"; null }
        } else {
            val err = try { c.errorStream?.bufferedReader()?.readText().orEmpty() } catch (e: Exception) { "" }
            lastError = when (code) {
                429 -> "limit: Google's free voice allowance is used up for now"
                401, 403 -> if ("api key" in err.lowercase()) "key: the Google key isn't right" else "this voice isn't on the free plan ($code)"
                404 -> "voice model not found"
                else -> "voice error $code"
            }
            if (interactions && (code == 400 || code == 404)) useInteractions = false
            null
        }
    } catch (e: Exception) {
        lastError = "voice request failed (${e.javaClass.simpleName})"; null
    }

    /** Digs the audio out of whatever shape the reply has: the longest base64 "data" field. */
    private fun findAudio(o: Any?): ByteArray? {
        var best: String? = null
        fun walk(x: Any?) {
            when (x) {
                is JSONObject -> x.keys().forEach { k ->
                    val v = x.opt(k)
                    if (v is String && (k == "data" || k == "audio" || k == "content") && v.length > 500 && (best == null || v.length > best!!.length)) best = v
                    else walk(v)
                }
                is JSONArray -> for (i in 0 until x.length()) walk(x.opt(i))
            }
        }
        walk(o)
        return best?.let { try { Base64.decode(it, Base64.DEFAULT) } catch (e: Exception) { null } }
    }

    /** Raw 24 kHz 16-bit mono PCM gets a WAV header so the phone can play it. */
    private fun toWavFile(bytes: ByteArray, name: String): File {
        val wav = if (bytes.size > 12 && String(bytes, 0, 4) == "RIFF") bytes else {
            val rate = 24000; val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray()); h.putInt(36 + bytes.size); h.put("WAVE".toByteArray())
            h.put("fmt ".toByteArray()); h.putInt(16); h.putShort(1); h.putShort(1); h.putInt(rate); h.putInt(rate * 2); h.putShort(2); h.putShort(16)
            h.put("data".toByteArray()); h.putInt(bytes.size)
            h.array() + bytes
        }
        val f = File(ctx.cacheDir, "$name.wav"); f.writeBytes(wav); return f
    }
}

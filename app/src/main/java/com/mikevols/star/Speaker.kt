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

    fun synth(text: String, voice: String = store.naturalVoice): File? {
        if (store.geminiKey.isBlank()) { lastError = "No Google key saved."; return null }
        val models = (listOfNotNull(workingModel) + TTS_MODELS).distinct()
        for (model in models) {
            val audio = (if (useInteractions) tryInteractions(model, text, voice) else null) ?: tryGenerate(model, text, voice)
            if (audio != null) { workingModel = model; return toWavFile(audio) }
            if (lastError.startsWith("limit") || lastError.startsWith("key")) return null
        }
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
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "Say this in a warm, relaxed, natural way: $text")))))
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject().put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice)))))
        return post("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent", body, interactions = false)
    }

    private fun post(url: String, body: JSONObject, interactions: Boolean): ByteArray? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.connectTimeout = 8000; c.readTimeout = 25000; c.doOutput = true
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
    private fun toWavFile(bytes: ByteArray): File {
        val wav = if (bytes.size > 12 && String(bytes, 0, 4) == "RIFF") bytes else {
            val rate = 24000; val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray()); h.putInt(36 + bytes.size); h.put("WAVE".toByteArray())
            h.put("fmt ".toByteArray()); h.putInt(16); h.putShort(1); h.putShort(1); h.putInt(rate); h.putInt(rate * 2); h.putShort(2); h.putShort(16)
            h.put("data".toByteArray()); h.putInt(bytes.size)
            h.array() + bytes
        }
        val f = File(ctx.cacheDir, "say.wav"); f.writeBytes(wav); return f
    }
}

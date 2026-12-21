package com.mikevols.star

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.text.InputType
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private lateinit var web: WebView
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val main = Handler(Looper.getMainLooper())
    private val history = JSONArray()
    private var listening = false
    private var speaking = false

    private val prefs by lazy { getSharedPreferences("star", Context.MODE_PRIVATE) }

    private val systemPrompt = """
        You are Star, a warm, witty voice assistant who lives on Mike's phone. Mike goes by "Capitan".
        Everything you say is read out loud, so talk like a person in a real conversation:
        short answers (usually one to three sentences), no lists, no markdown, no emojis, no links.
        Call him Capitan now and then, not every time.
        You can't set alarms, send texts or control the phone yet. If he asks for one of those,
        tell him plainly that it's coming in a later update, and offer what you can do now.
    """.trimIndent()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = 0xFF050507.toInt()
        window.navigationBarColor = 0xFF050507.toInt()

        web = WebView(this)
        web.setBackgroundColor(0xFF050507.toInt())
        web.settings.javaScriptEnabled = true
        web.settings.allowFileAccess = true
        web.addJavascriptInterface(Bridge(), "Android")
        web.loadUrl("file:///android_asset/star.html")
        setContentView(web)

        tts = TextToSpeech(this) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) setupVoice()
        }

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
        if (apiKey().isBlank()) main.postDelayed({ openSettings() }, 800)
    }

    override fun onDestroy() {
        recognizer?.destroy()
        tts?.shutdown()
        super.onDestroy()
    }

    // ---------- talking to the page ----------
    private fun js(code: String) = main.post { web.evaluateJavascript(code, null) }
    private fun setMode(m: String) = js("window.setMode && setMode('$m')")
    private fun caption(text: String, you: Boolean = false) =
        js("window.setCaption && setCaption(${JSONObject.quote(text)}, $you)")

    inner class Bridge {
        @JavascriptInterface fun onMic() = main.post { micPressed() }
        @JavascriptInterface fun openSettings() = main.post { this@MainActivity.openSettings() }
    }

    // ---------- mic button ----------
    private fun micPressed() {
        when {
            speaking -> { tts?.stop(); speaking = false; setMode("idle") }
            listening -> { recognizer?.stopListening() }
            else -> startListening()
        }
    }

    private fun startListening() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1); return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            caption("Speech recognition isn't available on this phone. Make sure the Google app is installed."); return
        }
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply { setRecognitionListener(listener) }
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
        }
        listening = true
        setMode("listening")
        caption("Listening…", true)
        recognizer?.startListening(intent)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
        override fun onPartialResults(partialResults: Bundle?) {
            partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { caption(it, true) }
        }
        override fun onError(error: Int) {
            listening = false
            setMode("idle")
            caption(if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                "I didn't catch that. Tap and try again." else "Mic trouble (code $error). Tap to try again.")
        }
        override fun onResults(results: Bundle?) {
            listening = false
            val said = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            if (said.isBlank()) { setMode("idle"); caption("I didn't catch that. Tap and try again."); return }
            caption(said, true)
            askClaude(said)
        }
    }

    // ---------- the brain ----------
    private fun askClaude(said: String) {
        val key = apiKey()
        if (key.isBlank()) { setMode("idle"); caption("I need my Claude key first. Long-press the button to add it."); return }
        setMode("thinking")
        history.put(JSONObject().put("role", "user").put("content", said))
        while (history.length() > 20) history.remove(0)
        thread {
            val reply = try { callApi(key) } catch (e: Exception) { null }
            main.post {
                if (reply == null) {
                    history.remove(history.length() - 1)
                    setMode("idle")
                    caption("I couldn't reach my brain just now. Check the internet and the Claude key, then try again.")
                } else {
                    history.put(JSONObject().put("role", "assistant").put("content", reply))
                    speak(reply)
                }
            }
        }
    }

    private fun callApi(key: String): String? {
        val body = JSONObject()
            .put("model", "claude-haiku-5-5")
            .put("max_tokens", 400)
            .put("system", systemPrompt)
            .put("messages", history)
        val c = URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 15000; c.readTimeout = 45000
        c.doOutput = true
        c.setRequestProperty("content-type", "application/json")
        c.setRequestProperty("x-api-key", key)
        c.setRequestProperty("anthropic-version", "2023-06-01")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        if (c.responseCode !in 200..299) return null
        val json = JSONObject(c.inputStream.bufferedReader().readText())
        val content = json.getJSONArray("content")
        val sb = StringBuilder()
        for (i in 0 until content.length()) {
            val part = content.getJSONObject(i)
            if (part.optString("type") == "text") sb.append(part.getString("text"))
        }
        return sb.toString().trim().ifBlank { null }
    }

    // ---------- the voice ----------
    private fun setupVoice() {
        val t = tts ?: return
        t.setSpeechRate(prefs.getFloat("rate", 1.0f))
        t.setPitch(prefs.getFloat("pitch", 1.0f))
        val saved = prefs.getString("voice", null)
        val voice = t.voices?.firstOrNull { it.name == saved }
        if (voice != null) t.voice = voice else t.language = Locale.getDefault()
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) { speaking = true; setMode("talking") }
            override fun onDone(id: String?) { speaking = false; setMode("idle") }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) { speaking = false; setMode("idle") }
            override fun onRangeStart(id: String?, start: Int, end: Int, frame: Int) { js("window.wordPulse && wordPulse()") }
        })
    }

    private fun speak(text: String) {
        caption(text)
        if (!ttsReady) { setMode("idle"); return }
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "star-${System.currentTimeMillis()}")
    }

    // ---------- settings ----------
    private fun apiKey() = prefs.getString("key", "").orEmpty()

    private fun openSettings() {
        val pad = (20 * resources.displayMetrics.density).toInt()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        box.addView(TextView(this).apply { text = "Claude key (from console.anthropic.com)" })
        val keyField = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = "sk-ant-…"
            setText(apiKey())
        }
        box.addView(keyField)
        AlertDialog.Builder(this)
            .setTitle("Star settings")
            .setView(box)
            .setPositiveButton("Save") { _, _ -> prefs.edit().putString("key", keyField.text.toString().trim()).apply() }
            .setNeutralButton("Choose voice") { _, _ ->
                prefs.edit().putString("key", keyField.text.toString().trim()).apply()
                chooseVoice()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun chooseVoice() {
        val t = tts ?: return
        val voices: List<Voice> = t.voices.orEmpty()
            .filter { it.locale.language == "en" && !it.isNetworkConnectionRequired }
            .sortedWith(compareBy({ it.locale.country != "IE" }, { it.locale.country != "GB" }, { it.name }))
        if (voices.isEmpty()) { caption("No voices found. Install voices under Settings, Text-to-speech."); return }
        val names = voices.map { v -> "${v.locale.displayCountry} — ${v.name}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Tap a voice to hear it")
            .setItems(names) { _, i ->
                val v = voices[i]
                t.voice = v
                prefs.edit().putString("voice", v.name).apply()
                speak("Top o' the evening, Capitan. How do I sound?")
            }
            .setNegativeButton("Done", null)
            .show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
            caption("Star needs the microphone to hear you. Allow it in Settings, Apps, Star, Permissions.")
        }
    }
}

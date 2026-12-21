package com.mikevols.star

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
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
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private lateinit var web: WebView
    private lateinit var store: Store
    private lateinit var brain: Brain
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val main = Handler(Looper.getMainLooper())
    private var listening = false
    private var speaking = false
    private var busy = false

    private val build by lazy {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, 0).versionCode
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = 0xFF050507.toInt()
        window.navigationBarColor = 0xFF050507.toInt()

        store = Store(this)
        val tools = Tools(this, store) { title, text ->
            js("window.showNote && showNote(${JSONObject.quote(title)}, ${JSONObject.quote(text)})")
        }
        brain = Brain(store, tools)

        web = WebView(this)
        web.setBackgroundColor(0xFF050507.toInt())
        web.settings.javaScriptEnabled = true
        web.settings.allowFileAccess = true
        web.settings.domStorageEnabled = true
        @Suppress("DEPRECATION")
        web.settings.allowFileAccessFromFileURLs = true
        web.settings.mediaPlaybackRequiresUserGesture = false
        web.addJavascriptInterface(Bridge(), "Android")
        web.loadUrl("file:///android_asset/star.html")
        setContentView(web)

        tts = TextToSpeech(this) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) setupVoice()
        }

        val wanted = arrayOf(
            Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS,
            Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS,
            Manifest.permission.CALL_PHONE, Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR
        ).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isNotEmpty()) requestPermissions(wanted.toTypedArray(), 1)

        if (!brain.hasBrain()) main.postDelayed({ js("window.openSettings && openSettings()") }, 900)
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

        @JavascriptInterface fun getSettings(): String {
            val accounts = JSONArray()
            store.accounts.forEach { accounts.put(JSONObject().put("label", it.label).put("email", it.email).put("isDefault", it.isDefault)) }
            return JSONObject()
                .put("hasKey", store.apiKey.isNotBlank())
                .put("hasGemini", store.geminiKey.isNotBlank())
                .put("accounts", accounts)
                .put("memory", JSONArray(store.memory))
                .put("build", build)
                .toString()
        }

        @JavascriptInterface fun saveKey(key: String) { store.apiKey = key }
        @JavascriptInterface fun saveGeminiKey(key: String) { store.geminiKey = key; store.geminiModel = null }

        /** Returns "" if it worked, otherwise a message to show. */
        @JavascriptInterface fun addAccount(json: String): String {
            val o = JSONObject(json)
            val provider = o.optString("provider")
            val email = o.optString("email").trim()
            val pass = o.optString("password").replace(" ", "")
            if ("@" !in email || pass.isBlank()) return "Fill in the email address and app password."
            val p = MailAccount.preset(provider)
            val imap = p?.first ?: (o.optString("imapHost") to 993)
            val smtp = p?.second ?: (o.optString("smtpHost") to 465)
            if (imap.first.isBlank() || smtp.first.isBlank()) return "Pick a provider, or fill in the server names."
            val label = o.optString("label").trim().ifBlank { email.substringBefore("@") }
            val others = store.accounts.filter { it.email != email }
            val makeDefault = o.optBoolean("isDefault") || others.isEmpty()
            store.accounts = others.map { if (makeDefault) it.copy(isDefault = false) else it } +
                MailAccount(label, email, pass, imap.first, imap.second, smtp.first, smtp.second, p?.third ?: true, makeDefault)
            return ""
        }

        @JavascriptInterface fun removeAccount(email: String) {
            val rest = store.accounts.filter { it.email != email }
            store.accounts = if (rest.none { it.isDefault } && rest.isNotEmpty()) listOf(rest.first().copy(isDefault = true)) + rest.drop(1) else rest
        }

        @JavascriptInterface fun setDefault(email: String) {
            store.accounts = store.accounts.map { it.copy(isDefault = it.email == email) }
        }

        @JavascriptInterface fun forget(index: Int) {
            store.memory = store.memory.filterIndexed { i, _ -> i != index }
        }

        @JavascriptInterface fun chooseVoice() = main.post { this@MainActivity.chooseVoice() }

        @JavascriptInterface fun newChat() { brain.clear() }

        @JavascriptInterface fun checkUpdates() {
            thread {
                val msg = try { Updater.check(this@MainActivity, build) { p -> js("window.settingsStatus && settingsStatus(${JSONObject.quote(p)})") } }
                          catch (e: Exception) { "Update failed: ${e.message}" }
                js("window.settingsStatus && settingsStatus(${JSONObject.quote(msg)})")
            }
        }
    }

    // ---------- mic button ----------
    private fun micPressed() {
        when {
            speaking -> { tts?.stop(); speaking = false; setMode("idle") }
            listening -> recognizer?.stopListening()
            busy -> {}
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
            ask(said)
        }
    }

    // ---------- the brain ----------
    private fun ask(said: String) {
        if (!brain.hasBrain()) { setMode("idle"); caption("I need my free Gemini key first. Long-press the button to open settings."); return }
        busy = true
        setMode("thinking")
        thread {
            var problem = ""
            val reply = try { brain.ask(said) } catch (e: Exception) { problem = e.message.orEmpty(); null }
            main.post {
                busy = false
                if (reply == null) {
                    setMode("idle")
                    val why = if (problem.isNotBlank() && problem != "no answer") problem else "Check the internet and the key in settings, then try again."
                    speak("I couldn't reach my brain just now. $why")
                } else speak(reply)
            }
        }
    }

    // ---------- the voice ----------
    private fun setupVoice() {
        val t = tts ?: return
        val voice = t.voices?.firstOrNull { it.name == store.voice }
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

    private fun chooseVoice() {
        // Start a fresh voice engine, so a change made in the phone's Text-to-speech settings shows up.
        tts?.shutdown(); ttsReady = false
        tts = TextToSpeech(this) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (!ttsReady) { caption("The phone's voice engine didn't start. Check Settings, General management, Text-to-speech."); return@TextToSpeech }
            setupVoice()
            main.post { showVoices() }
        }
    }

    private fun showVoices() {
        val t = tts ?: return
        val all = t.voices.orEmpty().toList()
        val english = all.filter { it.locale.language == "en" }
        val voices: List<Voice> = (english.ifEmpty { all })
            .sortedWith(compareBy({ it.locale.country != "IE" }, { it.locale.country != "GB" }, { it.isNetworkConnectionRequired }, { it.name }))
        if (voices.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("No voices yet")
                .setMessage("Your phone's voice engine hasn't given Star any voices. Open the phone's Text-to-speech settings, pick Speech Services by Google, and install voice data if it asks.")
                .setPositiveButton("Open settings") { _, _ ->
                    try { startActivity(Intent("com.android.settings.TTS_SETTINGS")) } catch (e: Exception) { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) }
                }
                .setNegativeButton("Close", null).show()
            return
        }
        val names = voices.map { v -> "${v.locale.displayCountry} — ${v.name}${if (v.isNetworkConnectionRequired) " (online)" else ""}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Tap a voice to hear it")
            .setItems(names) { _, i ->
                val v = voices[i]
                t.voice = v
                store.voice = v.name
                speak("Top o' the evening, Bone. How do I sound?")
            }
            .setNegativeButton("Done", null)
            .show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val mic = permissions.indexOf(Manifest.permission.RECORD_AUDIO)
        if (mic >= 0 && grantResults.getOrNull(mic) != PackageManager.PERMISSION_GRANTED) {
            caption("Star needs the microphone to hear you. Allow it in Settings, Apps, Star, Permissions.")
        }
    }
}

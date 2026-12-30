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
    private var settingsOpen = false

    private val build by lazy {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, 0).versionCode
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0xFF050507.toInt()
        window.navigationBarColor = 0xFF050507.toInt()

        store = Store(this)
        tools = Tools(this, store,
            onShowNote = { title, text ->
                val pics = org.json.JSONArray(store.photosFor(title).map { android.net.Uri.fromFile(it).toString() })
                js("window.showNote && showNote(${JSONObject.quote(title)}, ${JSONObject.quote(text)}, $pics)") },
            onTakePhoto = { purpose, note -> if (note.isNotBlank()) { photoNote = note; photoNoteUntil = System.currentTimeMillis() + 30 * 60_000L }
                main.postDelayed({ openCamera(purpose) }, 2500) })
        brain = Brain(store, tools)
        live = LiveVoice(store, tools, { brain.livePrompt(build) }, { brain.liveFunctions() }, FreeWeb({ listOf(store.city, store.region).filter { it.isNotBlank() }.joinToString(", ") }), liveUi)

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
            Manifest.permission.CALL_PHONE, Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isNotEmpty()) requestPermissions(wanted.toTypedArray(), 1)

        if (!brain.hasBrain()) main.postDelayed({ js("window.openSettings && openSettings()") }, 900)
        updateCity()
    }

    /** Rough town from the phone (no GPS needed), so weather and "near me" answers are local. */
    private fun updateCity() {
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        thread {
            try {
                val lm = getSystemService(android.location.LocationManager::class.java)
                val loc = listOf(android.location.LocationManager.NETWORK_PROVIDER, android.location.LocationManager.PASSIVE_PROVIDER, android.location.LocationManager.GPS_PROVIDER)
                    .mapNotNull { p -> try { lm.getLastKnownLocation(p) } catch (e: SecurityException) { null } }.maxByOrNull { it.time }
                if (loc == null) {
                    main.post { try { lm.requestSingleUpdate(android.location.LocationManager.NETWORK_PROVIDER, object : android.location.LocationListener {
                        override fun onLocationChanged(l: android.location.Location) { thread { saveCity(l) } } }, mainLooper) } catch (e: Exception) {} }
                } else saveCity(loc)
            } catch (e: Exception) {}
        }
    }

    @Suppress("DEPRECATION")
    private fun saveCity(l: android.location.Location) {
        try {
            val a = android.location.Geocoder(this, java.util.Locale.US).getFromLocation(l.latitude, l.longitude, 1)?.firstOrNull() ?: return
            val town = a.locality ?: a.subAdminArea ?: return
            store.city = town; store.region = a.adminArea ?: ""
        } catch (e: Exception) {}
    }

    override fun onDestroy() {
        muteBeeps(false)
        live.shutdown()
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
        @JavascriptInterface fun takePhoto() = main.post { openCamera("") }
        @JavascriptInterface fun movePhoto(title: String, from: Int, to: Int) = main.post {
            val key = store.findNoteKey(title) ?: title
            if (store.movePhoto(key, from, to)) tools.showNoteNow(key)
        }
        @JavascriptInterface fun sharePhotos(title: String, which: String) = main.post { tools.sharePhotos(title, which) }
        @JavascriptInterface fun deletePhoto(title: String, url: String) = main.post {
            val key = store.findNoteKey(title) ?: title
            store.removePhoto(key, android.net.Uri.parse(url).lastPathSegment ?: "")
            tools.showNoteNow(key)
        }
        @JavascriptInterface fun noteTotal(title: String, text: String): String = tools.totalFor(title, text)
        @JavascriptInterface fun noteCells(line: String): String = tools.cells(line)
        @JavascriptInterface fun noteJoin(item: String, amt: String): String = Totals.join(item, amt)
        @JavascriptInterface fun flipTotal(title: String) = tools.flipTotal(title)
        @JavascriptInterface fun saveNoteText(title: String, text: String) = tools.handEdit(title, text)
        @JavascriptInterface fun settingsShown(open: Boolean) = main.post {
            settingsOpen = open; clearTurn()
            if (open) live.end() else if (live.active) { live.startMic(); return@post }
            if (open) { try { recognizer?.cancel() } catch (e: Exception) {}; ears.stop(); listening = false; muteBeeps(false) } else listenSoon(300)
        }

        @JavascriptInterface fun getSettings(): String {
            val accounts = JSONArray()
            store.accounts.forEach { accounts.put(JSONObject().put("label", it.label).put("email", it.email).put("isDefault", it.isDefault)) }
            return JSONObject()
                .put("hasKey", store.apiKey.isNotBlank())
                .put("hasGemini", store.geminiKey.isNotBlank())
                .put("hasFal", store.falKey.isNotBlank())
                .put("studioVoice", store.studioVoice.removeSuffix(" (en)"))
                .put("accounts", accounts)
                .put("memory", JSONArray(store.memory))
                .put("build", build)
                .put("live", store.live)
                .put("liveVoice", store.liveVoice)
                .put("timing", if (liveOn()) live.timing else timing)
                .put("lastError", if (liveOn()) live.lastError else listOf(brain.lastError, voiceProblem.let { if (it.isBlank()) "" else "voice: $it" }).filter { it.isNotBlank() }.joinToString(" · "))
                .toString()
        }

        @JavascriptInterface fun saveKey(key: String) { store.apiKey = key }
        @JavascriptInterface fun saveFalKey(key: String) { store.falKey = key; if (key.isNotBlank()) store.voiceMode = "studio" }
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

        @JavascriptInterface fun newChat() { brain.clear(); main.post { live.close(forget = true); if (liveOn()) live.warm() } }

        /** The "Live voice" switch. Returns what to tell him. */
        @JavascriptInterface fun setLive(on: Boolean): String {
            if (on && store.geminiKey.isBlank()) return "Live voice needs your Google key. Save it further down first."
            store.live = on
            main.post { brain.stop(); hushVoice(); quieted = false; busy = false; askId++; awake = false; clearTurn(); live.close(forget = true); if (on) live.warm() }
            return if (on) "Live voice is ON. Google does it all, free. Tap Done, then say Hey Star." else "Live voice is OFF. Star is back to the old way: Claude and your fal or Google voice."
        }

        @JavascriptInterface fun testBrain() {
            if (liveOn()) { testLive(); return }
            thread {
                js("window.settingsStatus && settingsStatus('Testing… this can take up to a minute.')")
                val fal = speaker.falBalance()?.let { "fal voice credit: ${"$"}${"%.2f".format(it)}\n" } ?: if (store.falKey.isNotBlank()) "fal voice credit: fal won't show the balance to this key.\n" else ""
                val r = brain.testClaude() + fal + brain.testGemini()
                js("window.settingsStatus && settingsStatus(${JSONObject.quote(r)})")
            }
        }

        @JavascriptInterface fun checkUpdates() {
            thread {
                val msg = try { Updater.check(this@MainActivity, build) { p -> js("window.settingsStatus && settingsStatus(${JSONObject.quote(p)})") } }
                          catch (e: Exception) { "Update failed: ${e.message}" }
                js("window.settingsStatus && settingsStatus(${JSONObject.quote(msg)})")
            }
        }
    }

    // ---------- hands-free listening: "Hey Star" ----------
    // While Star is open she listens all the time. In "waiting" she only reacts to her name.
    // Once woken, or right after she answers, she takes what's said next without the name.
    // ----- live voice: Google hears him and talks back over one open line -----
    private lateinit var live: LiveVoice
    private fun liveOn() = store.live && store.geminiKey.isNotBlank()
    private val liveUi = object : LiveVoice.Ui {
        override fun mode(m: String) { setMode(m) }
        override fun words(text: String, his: Boolean) { caption(text, his) }
        override fun pulse() { js("window.wordPulse && wordPulse()") }
        override fun ended() { main.post { awake = false; if (!speaking) setMode("idle"); caption("Say \"Hey Star\" when you need me."); listenSoon(150) } }
        override fun failed(why: String) { main.post { awake = false; speak(why, plain = true) } }     // the phone's own voice: free, and works offline
    }

    private fun goLive(said: String, photo: ByteArray? = null) {
        try { recognizer?.cancel() } catch (e: Exception) {}
        listening = false; ears.stop(); awake = false; clearTurn()
        live.start(said, photo, mic = resumed && !settingsOpen && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }

    private fun testLive() {
        js("window.settingsStatus && settingsStatus('Testing the live voice…')")
        main.post { live.close(forget = true); goLive("[Test from the settings screen. Say: Live voice is working, Bone.]") }
    }

    private var awake = false          // next thing heard is for her, no "Hey Star" needed
    private var resumed = false
    private var lastHeard = 0L
    private val wake = Regex("""(^|\b(hey|hi|hello|okay|ok|yo|a|hay)\s+)(star|starr|stars|starz|starts|stah|sta|stor|store|stark)\b[,.!?]?\s*""", RegexOption.IGNORE_CASE)
    /** Her name at the very start only. Stripping it anywhere used to eat real words ("find a store near me"). */
    private val nameFirst = Regex("""^((hey|hi|hello|okay|ok|yo|hay)\s+(star|starr|stars|starz|starts|stah|sta|stor|store|stark)|star)\b[,.!?]?\s*""", RegexOption.IGNORE_CASE)
    private val audio by lazy { getSystemService(android.media.AudioManager::class.java) }
    private var muted = false

    /** The phone beeps every time listening restarts. Hush those beeps while Star listens in the background. */
    private fun muteBeeps(on: Boolean) {
        if (on == muted) return
        muted = on
        val dir = if (on) android.media.AudioManager.ADJUST_MUTE else android.media.AudioManager.ADJUST_UNMUTE
        for (s in intArrayOf(android.media.AudioManager.STREAM_SYSTEM, android.media.AudioManager.STREAM_NOTIFICATION)) {
            try { audio.adjustStreamVolume(s, dir, 0) } catch (e: Exception) {}
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        main.postDelayed({ listenSoon(0) }, 600)
        if (liveOn()) main.postDelayed({ if (live.active) { if (!settingsOpen) live.startMic() } else live.warm() }, 300)
    }

    override fun onPause() {
        resumed = false
        try { player?.stop(); player?.release() } catch (e: Exception) {}
        player = null; speaking = false; ears.stop(); clipStart = 0L; quieted = false; playing = null; clearTurn()
        main.removeCallbacksAndMessages(null)
        live.stopMic()
        // Setting an alarm or opening a map covers Star for a moment: let her finish saying so.
        if (live.active && live.lastTool in setOf("set_alarm", "set_timer", "show_on_screen", "share_photos", "make_spreadsheet") && now() - live.lastToolAt < 8000)
            main.postDelayed({ if (!resumed) live.close() }, 12_000)
        else live.close()
        try { recognizer?.cancel() } catch (e: Exception) {}
        listening = false
        muteBeeps(false)
        super.onPause()
    }

    /** Tapping the face wakes her up, in case it's too loud to say her name. */
    private fun micPressed() {
        if (liveOn() && !speaking) { if (live.active) live.tap() else goLive("Hey Star."); return }
        when {
            speaking -> { interrupt(); clearTurn(); restart() }     // hush, and listen to him
            busy -> {}
            !turn.isEmpty() -> finishTurn()                         // "I'm done talking", handy when it's noisy
            else -> { awake = true; restart() }
        }
    }

    private fun restart() {
        try { recognizer?.cancel() } catch (e: Exception) {}
        listening = false
        listenSoon(100)
    }

    private fun listenSoon(delay: Long) {
        main.postDelayed({ listenNow() }, delay)
    }

    private fun listenNow() {
        if (!resumed || listening || settingsOpen || live.active) return   // she listens while she talks too, so he can cut in
        if (ears.on) return                                 // the Ears have the microphone while she's making a sound
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            caption("Star needs the microphone to hear you. Allow it in Settings, Apps, Star, Permissions."); return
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
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)   // Google's online recognizer hears better
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, if (awake) 1000L else 800L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, if (awake) 900L else 700L)
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) putWords(intent)
        muteBeeps(true)
        listening = true
        overHer = speaking || busy
        his = false; loudest = Float.NaN
        lastPartial = ""
        if (overHer) {}                 // leave the screen showing what she's doing
        else if (awake) { setMode("listening"); caption(turn.text().ifBlank { "I'm listening…" }, true) }
        else setMode("idle")
        try { recognizer?.startListening(intent) } catch (e: Exception) { listening = false; listenSoon(1000) }
    }

    /** Words to expect, so the phone hears them right: her name, his lists, the trade. */
    @androidx.annotation.RequiresApi(33)
    private fun putWords(i: Intent) {
        val words = listOf("Star", "Hey Star", "Bone", store.city) + store.notes().keys().asSequence().toList().takeLast(30) +
            listOf("two by four", "two by six", "plywood", "sheetrock", "drywall", "joint compound", "romex", "PVC", "PEX", "caulk", "screws", "studs", "joists", "OSB")
        i.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(words))
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() { if (awake) { brain.warm(); speaker.warm() }; beganAt = now(); if (!speaking && !busy) { turn.began(now()); watchTurn() } }
        override fun onRmsChanged(rmsdB: Float) { if (loudest.isNaN() || rmsdB > loudest) loudest = rmsdB }
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
        override fun onPartialResults(partialResults: Bundle?) {
            val all = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            val heard = all.firstOrNull { wake.containsMatchIn(it) } ?: all.firstOrNull().orEmpty()
            if (heard.isBlank()) return
            if (overHer) {
                lastPartial = heard
                val mine = overheard(heard) ?: return
                gotWords()
                turn.partial(mine, now()); watchTurn()
                caption(turn.text(), true)
            }
            else if (awake) { turn.partial(heard, now()); watchTurn(); caption(turn.text(), true) }
            else if (wake.containsMatchIn(heard)) { setMode("listening"); caption(heard, true) }
        }
        override fun onError(error: Int) {
            listening = false
            val quiet = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
            turn.failed(now()); watchTurn()     // keep what he'd said so far
            if (quiet && awake && turn.isEmpty() && !speaking && !busy && System.currentTimeMillis() - lastHeard > 9000) {
                // Nothing said for a while after waking: go back to waiting for her name.
                awake = false
                caption("Say \"Hey Star\" when you need me.")
            }
            if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT) {
                try { recognizer?.destroy() } catch (e: Exception) {}
                recognizer = null
                listenSoon(800)
            } else if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                caption("Star needs the microphone. Allow it in Settings, Apps, Star, Permissions.")
            } else listenSoon(if (quiet) 150 else 1200)
        }
        override fun onResults(results: Bundle?) {
            listening = false
            // Better ears: look at all of the phone's guesses, and if any of them has her name, use that one.
            val guesses = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().map { it.trim() }.filter { it.isNotBlank() }
            val heard = (if (!awake) guesses.firstOrNull { wake.containsMatchIn(it) } else null) ?: guesses.firstOrNull().orEmpty()
            if (heard.isBlank()) { turn.failed(now()); watchTurn(); listenSoon(150); return }
            if (overHer) {
                val mine = overheard(heard)
                if (mine == null) { turn.failed(now()); watchTurn(); listenSoon(100); return }     // just her own voice, or the radio
                gotWords()
                lastHeard = System.currentTimeMillis()
                hear(nameFirst.replace(mine, "").trim().ifBlank { mine }); return
            }
            if (!awake) {
                val m = wake.find(heard)
                if (m == null) { listenSoon(150); return }      // not for her
                val rest = heard.substring(m.range.last + 1).trim()
                lastHeard = System.currentTimeMillis()
                if (liveOn()) { caption(heard, true); goLive(if (rest.length < 2) "Hey Star." else rest); return }
                if (rest.length < 2) {                          // just "Hey Star"
                    awake = true
                    listenSoon(30)                              // keep taking down words; say hello only if he stops there
                    greetTries = 0; main.removeCallbacks(greet); main.postDelayed(greet, 1300)
                    return
                }
                awake = true; hear(rest); return
            }
            lastHeard = System.currentTimeMillis()
            guesses.getOrNull(1)?.let { if (it.split(' ').size > 2) otherGuess = it }
            val said = if (turn.fresh()) nameFirst.replace(heard, "").trim().ifBlank { heard } else heard
            hear(said)
        }
    }

    // ----- taking turns like a person -----
    private val turn = Turn()
    private var overHer = false         // this stretch of listening started while she was thinking or talking
    private var lastPartial = ""
    private var herWords = ""           // what she's saying, so she can tell his voice from her own
    private var addedOn = false         // she hadn't started answering: he just wasn't finished
    private var cutIn = false           // he cut her off; the brain gets told
    private var askId = 0               // answers from an older question are dropped
    private val turnOver = Runnable { finishTurn() }
    private fun now() = android.os.SystemClock.elapsedRealtime()
    private var his = false             // this stretch over her has already turned out to be him
    private var loudest = Float.NaN     // loudest moment of this stretch, as the recognizer measures it
    private var turnLoud = Float.NaN    // loudest moment of what he's saying now
    private var hisLoud = Float.NaN     // how loud he usually is
    private var otherGuess = ""         // the recognizer's second choice, in case the first one is wrong
    private var timing = ""             // how long the last answer took, shown in settings
    private var askedAt = 0L

    // ----- hearing him over her own voice -----
    private var earsWork = true
    private var quieted = false         // she heard a voice and shut up; waiting to find out what he says
    private var quietNo = 0
    private val leftover = StringBuilder()  // what the brain sends meanwhile, in case it was only a noise
    @Volatile private var clipLoud: DoubleArray? = null
    @Volatile private var clipStart = 0L    // 0 = she isn't making a sound right now
    private val ears by lazy { Ears(::herLevel, { main.post { heardVoice() } }, { main.post { earsWork = false; if (speaking) listenSoon(50) } }) }

    private fun louder(a: Float, b: Float) = if (a.isNaN()) b else if (b.isNaN()) a else maxOf(a, b)

    /** What's his in something heard while she was busy, or null if it was her own voice, a radio or somebody else. */
    private fun overheard(heard: String): String? {
        if (his) return Overheard.whileQuiet(heard, true, 0) ?: heard
        val asLoud = if (loudest.isNaN() || hisLoud.isNaN()) null else loudest >= hisLoud - 2.5f
        val words = when {
            quieted -> Overheard.whileQuiet(heard, false, 0) ?: heard.takeIf { asLoud != false }
            !playingNow && (busy || speaking) -> Overheard.whileQuiet(heard, asLoud == true, now() - askedAt)
            else -> return Overheard.his(heard, herWords, !speaking && !busy)
        }
        if (words != null) his = true
        return words
    }

    /** How loud she is about now, allowing for the sound reaching the microphone a little late. */
    private fun herLevel(): Double? {
        val start = clipStart; if (start == 0L) return null
        val loud = clipLoud ?: return -20.0         // unknown (the phone's own voice): call it steady
        val at = ((now() - start) / 20).toInt()
        var m = -100.0; for (i in maxOf(0, at - 20)..minOf(loud.size - 1, at + 5)) m = maxOf(m, loud[i])
        return m
    }

    private fun startEars() {
        if (ears.on) return
        if (!earsWork) { if (!listening) listenSoon(100); return }
        if (!resumed || settingsOpen || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        try { recognizer?.cancel() } catch (e: Exception) {}
        listening = false
        ears.start()
    }

    /** Somebody's talking over her. Go quiet at once; what he says next decides the rest. */
    private fun heardVoice() {
        if (!speaking) return
        val rest = unsaid.joinToString(" ")         // from the sentence she was on, in case it was only a noise
        quieted = true; leftover.setLength(0); awake = true
        if (rest.isNotBlank()) leftover.append(rest).append(' ')
        lastHeard = System.currentTimeMillis()
        hushVoice()
        setMode("listening"); caption("Go ahead, Bone…", true)
        listenSoon(30)
        val q = ++quietNo
        main.postDelayed({ if (quieted && q == quietNo && turn.isEmpty()) { ears.ear.falseAlarm(); onlyNoise(q) } }, 3000)
    }

    /** Nobody said anything, so it was a noise. Once the brain is finished, say whatever she still had coming. */
    private fun onlyNoise(q: Int) {
        if (!quieted || q != quietNo || !turn.isEmpty()) return
        if (busy) { main.postDelayed({ onlyNoise(q) }, 500); return }
        quieted = false
        val rest = leftover.toString().trim(); leftover.setLength(0)
        if (rest.isNotEmpty()) speak(rest) else cutIn = true       // he may not have heard it all
    }

    /** Real words from him while she was talking or thinking. */
    private fun gotWords() {
        if (quieted) { ears.ear.realVoice(); interrupt(); overHer = false }
        else if (speaking || busy) interrupt()
    }

    private fun hushVoice() {
        ears.stop(); clipStart = 0L
        streamEnd()
        speakToken++
        playQueue.clear(); synthDone = true; playingNow = false; playing = null; unsaid.clear()
        speaking = false
        try { player?.release() } catch (e: Exception) {}
        player = null
        tts?.stop()
    }

    private fun clearTurn() { turn.clear(); cutIn = false; turnLoud = Float.NaN; main.removeCallbacks(turnOver) }

    private fun watchTurn() {
        main.removeCallbacks(turnOver)
        if (!turn.isEmpty()) main.postDelayed(turnOver, maxOf(0L, turn.dueAt - now()))
    }

    /** One piece of what he's saying. Keep listening; she answers only once he has gone quiet. */
    private fun hear(said: String) {
        turnLoud = louder(turnLoud, loudest)
        turn.piece(said, now()); watchTurn()
        caption(turn.text(), true)
        listenSoon(30)
    }

    private fun finishTurn() {
        main.removeCallbacks(turnOver)
        if (turn.isEmpty()) return
        val all = turn.take()
        val level = louder(turnLoud, loudest); turnLoud = Float.NaN
        if (!level.isNaN()) hisLoud = if (hisLoud.isNaN()) level else (hisLoud + level) / 2
        try { recognizer?.cancel() } catch (e: Exception) {}
        listening = false
        lastHeard = System.currentTimeMillis()
        if (cutIn && Overheard.isHush(all)) { awake = true; listenSoon(100); return }   // she hushes and waits; still remembers cutIn
        ask(all)
    }

    /** He's talking over her: stop talking (or thinking) at once and let him have the floor. */
    private fun interrupt() {
        askId++
        addedOn = busy && !speaking && !quieted
        brain.stop()
        cutIn = true; awake = true
        quieted = false; leftover.setLength(0)
        hushVoice()
        busy = false
        lastHeard = System.currentTimeMillis()
        setMode("listening")
    }

    /** Short hello when he just says her name; holiday greeting once on the day. */
    private fun hello(): String {
        val today = java.text.SimpleDateFormat("MMdd", Locale.US).format(java.util.Date())
        val holiday = mapOf("1225" to "Merry Christmas, Bone!", "1224" to "Merry Christmas Eve, Bone!", "0101" to "Happy New Year, Bone!",
            "0317" to "Happy Saint Patrick's Day, Bone!", "0704" to "Happy Fourth, Bone!", "1031" to "Happy Halloween, Bone!")[today]
        val prefs = getSharedPreferences("star_plain", MODE_PRIVATE)
        if (holiday != null && prefs.getString("holidaySaid", "") != today) {
            prefs.edit().putString("holidaySaid", today).apply(); return holiday
        }
        return hellos.random()
    }

    // ----- the short hello after a bare "Hey Star" -----
    private var beganAt = 0L
    private var greetTries = 0
    private val greet = Runnable { sayHello() }

    /** Only once he has really stopped after her name. Said from clips made ahead of time, so it takes no waiting. */
    private fun sayHello() {
        if (!awake || !resumed || settingsOpen || speaking || busy || !turn.isEmpty()) return
        if (now() - beganAt < 1200 && greetTries++ < 2) { main.postDelayed(greet, 800); return }    // he may be starting
        val studio = store.voiceMode == "studio" && store.falKey.isNotBlank()
        val natural = studio || (store.voiceMode == "natural" && store.geminiKey.isNotBlank())
        val words = hello()
        if (!natural || words !in hellos) { speak(words); return }
        val made = hellos.filter { helloFile(it, studio).exists() }
        val missing = hellos - made.toSet()
        if (missing.isNotEmpty()) makeHello(missing.random(), studio)       // one more for next time
        if (made.isEmpty()) {       // none yet: a soft beep says "go ahead" without holding him up
            try {
                val t = android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 60)
                t.startTone(android.media.ToneGenerator.TONE_PROP_ACK, 150); main.postDelayed({ t.release() }, 400)
            } catch (e: Exception) {}
            caption("Go ahead, Bone…", true); return
        }
        val pick = made.random(); speak(pick, ready = helloFile(pick, studio))
    }

    private val hellos = listOf("Hey Bone.", "Yeah, Bone?", "What's up, Bone?", "Right here, Bone.", "Go ahead, Bone.")
    private fun helloFile(words: String, studio: Boolean): java.io.File {
        val voice = if (studio) "studio_" + store.studioVoice else "google_" + store.naturalVoice
        return java.io.File(java.io.File(filesDir, "hello").apply { mkdirs() }, (voice + "_" + hellos.indexOf(words)).replace(Regex("[^A-Za-z0-9_]"), "") + ".wav")
    }
    private fun makeHello(words: String, studio: Boolean) {
        val to = helloFile(words, studio)
        val voice = if (studio) store.studioVoice else store.naturalVoice
        thread {
            try {
                val f = (if (studio) speaker.synthFal(words, voice, "hello") else speaker.synth(words, voice, "hello")) ?: return@thread
                val tmp = java.io.File(to.path + ".part"); f.copyTo(tmp, true); tmp.renameTo(to)
            } catch (e: Exception) {}
        }
    }

    // ---------- the brain ----------
    private fun ask(said: String) {
        if (!brain.hasBrain()) { speak("I need my free Google key first. Tap the gear at the top to open settings."); return }
        busy = true
        awake = true
        herWords = ""
        val id = ++askId
        quieted = false; leftover.setLength(0); askedAt = now()
        val alt = otherGuess; otherGuess = ""
        val told = (if (cutIn && addedOn) "(Bone wasn't finished. This goes with what he just said.) $said" else if (cutIn) "(Bone cut in, so he may not have heard all of your last answer, and anything you hadn't done yet was stopped. Go with what he says now.) $said" else said) +
            if (alt.isNotBlank() && !alt.equals(said, true)) " (The phone may have misheard. It could also have been: \"$alt\")" else ""
        cutIn = false; addedOn = false
        setMode("thinking")
        listenSoon(100)     // so he can add something or say "wait"
        val started = System.currentTimeMillis()
        thread {
            var problem = ""
            val reply = try { brain.ask(told) { s -> main.post { if (id == askId) streamSay(s) } } } catch (e: Exception) { problem = e.message.orEmpty(); null }
            val streamed = reply != null && brain.streamedAll
            checkFal()
            main.post {
                if (id != askId) return@post        // he moved on
                busy = false
                streamEnd()
                if (quieted) { if (!streamed) leftover.append(reply.orEmpty()); return@post }   // he may be talking; hold it
                if (streamed) return@post
                if (reply == null) {
                    if (brain.lastError.contains("credit", true)) speak("Bone, I'm out of credit. Top up the Claude account in the Console and I'll be back.")
                    else {
                        val why = if (problem.isNotBlank() && problem != "no answer") problem else "Check the internet and the key in settings, then try again."
                        speak("I couldn't reach my brain just now. $why")
                    }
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
            override fun onStart(id: String?) { main.post { speaking = true; setMode("talking") } }
            override fun onDone(id: String?) { main.post { playNext() } }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) { main.post { playNext() } }
            override fun onRangeStart(id: String?, start: Int, end: Int, frame: Int) { js("window.wordPulse && wordPulse()") }
        })
    }

    private val speaker by lazy { Speaker(this, store) }
    private var player: android.media.MediaPlayer? = null
    var voiceProblem = ""

    // Star speaks in pieces: the first sentence starts playing while the rest is still being made,
    // so she starts talking sooner.
    /** A piece ready to be said: a voice clip, or no [file] for the phone's own voice. [n] = how many of [unsaid] it covers. */
    private class Clip(val text: String, val n: Int, val file: java.io.File?)
    private val playQueue = ArrayDeque<Clip>()
    private var playing: Clip? = null
    private val unsaid = ArrayDeque<String>()   // what he hasn't heard all of yet
    private var synthDone = true
    private var playingNow = false
    private var speakToken = 0

    private fun chunks(text: String): List<String> {
        val sentences = Regex("(?<=[.!?])\\s+").split(text.trim()).filter { it.isNotBlank() }
        val out = mutableListOf<String>(); var cur = ""
        for (s in sentences) {
            // keep the first piece short so it comes back fast
            val limit = if (out.isEmpty()) 90 else 2000   // at most 2 voice requests per answer, to stretch Google's free allowance
            if (cur.isNotEmpty() && cur.length + s.length > limit) { out += cur; cur = s } else cur = if (cur.isEmpty()) s else "$cur $s"
        }
        if (cur.isNotEmpty()) out += cur
        return out.ifEmpty { listOf(text) }
    }

    private fun speak(text: String, voiceOverride: String? = null, ready: java.io.File? = null, plain: Boolean = false) {
        if (liveOn() && voiceOverride == null && !plain) { goLive("[Note from the app. Tell Bone this in a few words: $text]"); return }
        streamEnd()
        caption(text)
        clearTurn()
        herWords = text; overHer = true
        speaking = true             // the Ears take the microphone when she really starts, not while the voice loads
        val token = ++speakToken
        playQueue.clear(); playingNow = false; playing = null; unsaid.clear()
        if (ready != null) { synthDone = true; unsaid.add(text); playQueue.add(Clip(text, 1, ready)); playNext(); return }
        try { player?.release() } catch (e: Exception) {}; player = null
        tts?.stop()
        val studio = if (plain) false else if (voiceOverride != null) voiceOverride.endsWith("(en)") else (store.voiceMode == "studio" && store.falKey.isNotBlank())
        val natural = !plain && studio || !plain && ((voiceOverride != null || store.voiceMode == "natural") && store.geminiKey.isNotBlank())
        if (!natural) { synthDone = true; unsaid.add(text); playQueue.add(Clip(text, 1, null)); playNext(); return }
        synthDone = false
        val parts = chunks(text)
        unsaid.addAll(parts)
        if (voiceOverride != null) speaker.tryAgainNow()
        thread {
            var failed = false
            parts.forEachIndexed { n, part ->
                if (token != speakToken) return@thread
                val f = if (failed) null else synthPart(part, studio, n == 0, voiceOverride)
                if (f == null && !failed) { failed = true; voiceProblem = speaker.lastError } else if (f != null) voiceProblem = ""
                main.post { if (token == speakToken) { playQueue.add(Clip(part, 1, f)); if (!playingNow) playNext() } }
            }
            main.post { if (token == speakToken) { synthDone = true; if (!playingNow && playQueue.isEmpty()) finishTalking() } }
        }
    }

    // ----- speaking while the answer is still coming in -----
    private var streamQ: java.util.concurrent.LinkedBlockingQueue<String>? = null
    private val streamStop = "\u0000end"
    private val clipNo = java.util.concurrent.atomic.AtomicInteger()
    private var firstWords = 0L

    // Many names, so a clip that comes in too late can't land on top of one that's playing.
    private fun synthPart(part: String, studio: Boolean, first: Boolean, voiceOverride: String? = null): java.io.File? =
        speaker.clip(part, studio, voiceOverride, "say" + (clipNo.getAndIncrement() % 60), first)

    /** Called with each sentence as Claude writes it. The first one starts her talking right away. */
    private fun streamSay(s: String) {
        if (quieted) { leftover.append(s).append(' '); return }
        var q = streamQ
        if (q == null) {
            caption(s)
            herWords = ""; overHer = true
            speaking = true
            firstWords = now()
            val token = ++speakToken
            playQueue.clear(); playingNow = false; playing = null; unsaid.clear()
            try { player?.release() } catch (e: Exception) {}; player = null
            tts?.stop()
            val studio = store.voiceMode == "studio" && store.falKey.isNotBlank()
            val natural = studio || (store.voiceMode == "natural" && store.geminiKey.isNotBlank())
            synthDone = false
            val queue = java.util.concurrent.LinkedBlockingQueue<String>()
            q = queue; streamQ = queue
            thread {
                var failed = false; var firstPart = true
                while (true) {
                    val first = try { queue.poll(90, java.util.concurrent.TimeUnit.SECONDS) } catch (e: Exception) { null } ?: break
                    if (token != speakToken || first == streamStop) break
                    // grab anything else that's already waiting, so fewer voice requests
                    val sb = StringBuilder(first); var ended = false; var count = 1
                    while (true) { val more = queue.poll() ?: break; if (more == streamStop) { ended = true; break }; sb.append(' ').append(more); count++ }
                    val part = sb.toString()
                    val f = if (!natural || failed) null else synthPart(part, studio, firstPart)
                    firstPart = false
                    if (natural && f == null && !failed) { failed = true; voiceProblem = speaker.lastError
                        if (studio && (voiceProblem.contains("credit", true) || voiceProblem.contains("top-up", true) || voiceProblem.contains("locked", true))) falWarning = "Bone, your fal voice money ran out, so I'm on the backup voice. Top it up on fal.ai." }
                    else if (f != null) voiceProblem = ""
                    main.post { if (token == speakToken) { playQueue.add(Clip(part, count, f)); if (!playingNow) playNext() } }
                    if (ended) break
                }
                main.post { if (token == speakToken) { synthDone = true; if (!playingNow && playQueue.isEmpty()) finishTalking() } }
            }
        }
        herWords += " $s"; unsaid.add(s)
        q.put(s)
    }

    // ----- fal money check: warn Bone once when it's down to about $2 -----
    private var falWarning = ""
    private var lastFalCheck = 0L
    private fun checkFal() {
        if (store.falKey.isBlank() || store.voiceMode != "studio") return
        val now = System.currentTimeMillis()
        if (now - lastFalCheck < 10 * 60_000L) return
        lastFalCheck = now
        thread {
            val bal = speaker.falBalance() ?: return@thread
            val prefs = getSharedPreferences("star_plain", MODE_PRIVATE)
            if (bal <= 2.0) {
                val day = java.text.SimpleDateFormat("yyyyMMdd", Locale.US).format(java.util.Date())
                if (prefs.getString("falWarned", "") != day) {
                    prefs.edit().putString("falWarned", day).apply()
                    falWarning = "Heads up, Bone. Your fal voice money is down to ${"$"}${"%.2f".format(bal)}. Top it up on fal.ai when you get a chance."
                }
            }
        }
    }

    private fun streamEnd() { streamQ?.put(streamStop); streamQ = null }

    /** Plays the next piece, or finishes if everything has been said. */
    private fun playNext() {
        if (!speaking) return       // he cut her off
        playing?.let { repeat(it.n) { unsaid.removeFirstOrNull() } }; playing = null
        val next = playQueue.removeFirstOrNull()
        if (next == null) { playingNow = false; if (synthDone) finishTalking(); return }
        playingNow = true; playing = next
        startEars()
        if (firstWords > 0 && askedAt > 0) {
            timing = String.format(Locale.US, "Last answer: brain %.1f s, voice %.1f s", (firstWords - askedAt) / 1000.0, (now() - firstWords) / 1000.0); firstWords = 0
        }
        clipStart = 0L
        setMode("talking")
        if (next.file != null) playFile(next.file) else phoneSpeak(next.text)
    }

    private fun phoneSpeak(text: String) {
        if (!ttsReady) { playNext(); return }
        clipLoud = null; clipStart = now()
        val ok = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "star-${System.currentTimeMillis()}")
        if (ok != TextToSpeech.SUCCESS) playNext()   // otherwise she'd wait forever for a voice that never started
    }

    private fun playFile(f: java.io.File) {
        try { player?.release() } catch (e: Exception) {}
        val p = android.media.MediaPlayer()
        player = p
        try {
            p.setDataSource(f.absolutePath)
            p.setOnCompletionListener { playNext() }
            p.setOnErrorListener { _, _, _ -> playNext(); true }
            p.prepare()
            clipLoud = try { BargeIn.loudness(f.readBytes()) } catch (e: Exception) { null }
            p.start()
            clipStart = now()
            // Lip movement: nudge the mouth a few times a second while she talks.
            val pulse = object : Runnable { override fun run() { if (player === p && p.isPlaying) { js("window.wordPulse && wordPulse()"); main.postDelayed(this, 220L + (Math.random() * 160).toLong()) } } }
            main.post(pulse)
        } catch (e: Exception) { playNext() }
    }

    private fun finishTalking() {
        if (falWarning.isNotBlank()) { val w = falWarning; falWarning = ""; speak(w); return }
        player = null
        ears.stop(); clipStart = 0L
        playingNow = false
        speaking = false
        lastHeard = System.currentTimeMillis()
        setMode("idle")
        if (busy) { listenSoon(100); return }   // more of the answer is still coming
        // Start listening fresh without her voice in it, unless he has already begun to answer.
        if (listening && Overheard.his(lastPartial, herWords, true) != null) return
        restart()
    }

    private fun chooseLive() {
        val names = Speaker.VOICES.map { (n, d) -> "$n — $d${if (store.liveVoice == n) "  ✓" else ""}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Live voice: tap one to hear it")
            .setItems(names) { _, i ->
                store.liveVoice = Speaker.VOICES[i].first
                live.close(forget = true)
                goLive("[Bone just picked this voice for you. Say hey and ask how you sound, in one short sentence.]")
                main.postDelayed({ chooseLive() }, 400)
            }
            .setNegativeButton("Done", null).show()
    }

    private fun chooseVoice() {
        if (liveOn()) { chooseLive(); return }
        AlertDialog.Builder(this)
            .setTitle("Star's voice")
            .setItems(arrayOf("Studio voices (fal, most human)", "Google voices (free, limited per day)", "Phone voices (robotic, always work)")) { _, i ->
                when (i) { 0 -> chooseStudio(); 1 -> chooseNatural(); else -> choosePhone() }
            }
            .setNegativeButton("Close", null).show()
    }

    private fun chooseStudio() {
        if (store.falKey.isBlank()) { caption("Save your fal key in settings first."); speak("Save your fal key in settings first, Bone."); return }
        val names = Speaker.STUDIO.map { (n, d) -> "$n — $d${if (store.voiceMode == "studio" && store.studioVoice == "$n (en)") "  ✓" else ""}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Tap one to hear it, it takes a second")
            .setItems(names) { _, i ->
                val v = Speaker.STUDIO[i].first + " (en)"
                store.studioVoice = v; store.voiceMode = "studio"
                speak("Hey Bone, this is how I'd sound. What do you think?", v)
                main.postDelayed({ chooseStudio() }, 400)
            }
            .setNegativeButton("Done", null).show()
    }

    private fun chooseNatural() {
        if (store.geminiKey.isBlank()) { caption("Save the free Google key first, then pick a natural voice."); return }
        val names = Speaker.VOICES.map { (n, d) -> "$n — $d${if (store.voiceMode == "natural" && store.naturalVoice == n) "  ✓" else ""}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Tap one to hear it, it takes a second")
            .setItems(names) { _, i ->
                val v = Speaker.VOICES[i].first
                store.naturalVoice = v; store.voiceMode = "natural"
                speak("Top o' the evening, Bone. This is how I'd sound. Like it?", v)
                main.postDelayed({ chooseNatural() }, 400)
            }
            .setNegativeButton("Done", null).show()
    }

    private fun choosePhone() {
        store.voiceMode = "phone"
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

    // ---------- camera ----------
    private var photoFile: java.io.File? = null
    private lateinit var tools: Tools
    private var shotsThisRound = 0
    private var roundGalleryOk = true
    private var photoPurpose = ""
    // While Bone is shooting pictures for a job, every photo (camera button too) goes in that job's folder for 30 minutes.
    private var photoNote = ""
    private var photoNoteUntil = 0L

    /** Keeps a copy in the phone's Pictures/Star/<job> folder so it shows in Google Photos and the Files app too. */
    private var galleryProblem = ""
    private fun copyToGallery(jpeg: ByteArray, name: String, job: String): Boolean {
        val folder = "Pictures/Star" + if (job.isNotBlank()) "/" + job.replace(Regex("[^A-Za-z0-9 _-]"), "").trim() else ""
        return try {
            val r = contentResolver
            val v = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
                put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(android.provider.MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis())
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, folder)
                    put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val coll = if (android.os.Build.VERSION.SDK_INT >= 29) android.provider.MediaStore.Images.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
                       else android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val uri = r.insert(coll, v) ?: run { galleryProblem = "the phone refused the new picture"; return false }
            r.openOutputStream(uri)?.use { it.write(jpeg) } ?: run { galleryProblem = "couldn't write the picture"; return false }
            if (android.os.Build.VERSION.SDK_INT >= 29) r.update(uri, android.content.ContentValues().apply { put(android.provider.MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            galleryProblem = ""; true
        } catch (e: Exception) { galleryProblem = e.javaClass.simpleName + ": " + (e.message ?: ""); false }
    }

    private fun openCamera(purpose: String) {
        photoPurpose = purpose
        val dir = java.io.File(cacheDir, "photos").apply { mkdirs() }
        val f = java.io.File(dir, "snap.jpg"); f.delete(); photoFile = f
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", f)
        val i = Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).putExtra(android.provider.MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { busy = true; startActivityForResult(i, 77) } catch (e: Exception) { busy = false; speak("I couldn't open the camera.") }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 77) return
        busy = false
        val f = photoFile
        val jobOn = photoNote.isNotBlank() && System.currentTimeMillis() < photoNoteUntil
        if (resultCode != RESULT_OK || f == null || !f.exists() || f.length() == 0L) {
            if (jobOn && shotsThisRound > 0) {
                val key = store.findNoteKey(photoNote) ?: photoNote
                val n = shotsThisRound; shotsThisRound = 0
                tools.showNoteNow(key)
                val g = if (roundGalleryOk) " Copies are in your Gallery, in the Star folder." else " But the Gallery copy didn't work: $galleryProblem. They're still safe in Star."
                roundGalleryOk = true
                speak("Done. I put $n photo${if (n == 1) "" else "s"} in the $key folder.$g")
            } else { shotsThisRound = 0; speak("No photo, no worries.") }
            return
        }
        busy = true
        setMode("thinking")
        thread {
            // Keep the full-quality photo inside Star, plus a small thumbnail for the folder view.
            val jpeg = f.readBytes()
            val name = "star_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date()) + ".jpg"
            java.io.File(store.photoDir, name).writeBytes(jpeg)
            try { java.io.File(store.photoDir, "thumb_$name").writeBytes(shrink(f, 400)) } catch (e: Exception) {}
            store.lastPhoto = name
            val job = if (photoNote.isNotBlank() && System.currentTimeMillis() < photoNoteUntil) photoNote else ""
            val inGallery = copyToGallery(jpeg, name, job)
            if (!inGallery) voiceProblem = "Gallery copy failed: $galleryProblem"
            roundGalleryOk = roundGalleryOk && inGallery
            if (job.isNotBlank()) {
                val key = store.attachPhoto(job, name)
                photoNoteUntil = System.currentTimeMillis() + 30 * 60_000L
                shotsThisRound++
                main.post {
                    busy = false
                    // Keep shooting: the camera comes straight back. Press back on the camera when you're done.
                    android.widget.Toast.makeText(this, "Saved to $key ($shotsThisRound). Press back when done.", android.widget.Toast.LENGTH_SHORT).show()
                    openCamera(photoPurpose)
                }
                return@thread
            }
            val ask = "Here's the photo I just took" + (if (photoPurpose.isNotBlank()) " ($photoPurpose)" else "") +
                ". It's saved in Star as my last photo. Say in a few words what it is. Only read prices if I asked for pricing. " +
                "If I've been talking about a job, ask if I want it in that job's folder."
            if (liveOn()) { val small = shrink(f, 1280); main.post { busy = false; goLive(ask, small) }; return@thread }
            var problem = ""
            val id = askId
            val reply = try { brain.ask(ask, shrink(f, 1280)) } catch (e: Exception) { problem = e.message.orEmpty(); null }
            main.post { if (id != askId) return@post; busy = false; speak(reply ?: "I saved the photo, but couldn't read it. ${if (problem.isNotBlank() && problem != "no answer") problem else "Try again."}") }
        }
    }

    /** Phone photos are huge; shrink to about 1280 pixels so they send fast. */
    private fun shrink(f: java.io.File, max: Int = 1280): ByteArray {
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(f.absolutePath, o)
        var s = 1; while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= max) s *= 2
        var bmp = android.graphics.BitmapFactory.decodeFile(f.absolutePath, android.graphics.BitmapFactory.Options().apply { inSampleSize = s })
        val rot = try { when (androidx.exifinterface.media.ExifInterface(f.absolutePath).getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, 1)) { 6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f } } catch (e: Exception) { 0f }
        if (rot != 0f) bmp = android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, android.graphics.Matrix().apply { postRotate(rot) }, true)
        val out = java.io.ByteArrayOutputStream(); bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, out)
        return out.toByteArray()
    }

    private fun afterPermissions() { updateCity() }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        afterPermissions()
        val mic = permissions.indexOf(Manifest.permission.RECORD_AUDIO)
        if (mic >= 0 && grantResults.getOrNull(mic) != PackageManager.PERMISSION_GRANTED) {
            caption("Star needs the microphone to hear you. Allow it in Settings, Apps, Star, Permissions.")
        }
    }
}

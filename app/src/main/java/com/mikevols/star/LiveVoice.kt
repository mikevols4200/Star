package com.mikevols.star

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Star's live voice: one open line to Google that hears Bone and talks back itself, on the free Google key.
 * While it's on, nothing goes to Claude or fal.
 */
class LiveVoice(
    private val store: Store, private val tools: Tools,
    private val prompt: () -> String, private val functions: () -> JSONArray, private val web: FreeWeb, private val ui: Ui
) {
    interface Ui {
        fun mode(m: String); fun words(text: String, his: Boolean); fun pulse()
        fun ended()                     // back to waiting for "Hey Star"
        fun failed(why: String)
    }

    @Volatile var active = false; private set       // a conversation is going
    @Volatile var lastError = ""; private set
    @Volatile var timing = ""; private set
    @Volatile var lastTool = ""; private set
    @Volatile var lastToolAt = 0L; private set

    private val http by lazy { OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).pingInterval(20, TimeUnit.SECONDS).build() }
    private val timer = Executors.newSingleThreadScheduledExecutor()
    private val jobs = Executors.newSingleThreadExecutor()
    private fun now() = android.os.SystemClock.elapsedRealtime()

    // ================= the line =================
    private val lock = Any()
    private var ws: WebSocket? = null
    private var lineNo = 0              // messages from an older line are ignored
    private var ready = false
    private var readyAt = 0L
    private var attempt = 0
    private var quickDrops = 0
    private var idleRedials = 0
    private var handle: String? = null  // lets a new line carry on the same conversation
    private var handleAt = 0L
    private val waiting = ArrayDeque<String>()      // things to say once the line is up
    private val soundWaiting = ArrayDeque<String>()
    @Volatile private var lastStir = 0L             // last time anybody said anything
    @Volatile private var askedAt = 0L              // waiting on an answer since; 0 = not waiting
    private val running = java.util.concurrent.atomic.AtomicInteger()     // jobs being done
    @Volatile private var endAfter = false

    init { timer.scheduleWithFixedDelay({ try { watch() } catch (e: Exception) {} }, 500, 500, TimeUnit.MILLISECONDS) }

    /** Opens the line ahead of time, so "Hey Star" doesn't have to wait for it. */
    fun warm() { synchronized(lock) { idleRedials = 0; if (ws == null) { attempt = 0; quickDrops = 0; dial() }; Unit } }

    private fun dial() {
        val no = ++lineNo
        ready = false
        // Same conversation first; then a fresh one; then Google's older live voice.
        val keep = attempt == 0 && handle != null && now() - handleAt < 100 * 60_000L
        if (!keep) handle = null
        val model = LiveWire.MODELS[if (attempt >= 2) 1 else 0]
        val hello = LiveWire.setup(model, store.liveVoice, prompt(), functions(), handle)
        ws = http.newWebSocket(Request.Builder().url(LiveWire.URL + store.geminiKey).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(hello) }
            override fun onMessage(webSocket: WebSocket, text: String) = got(no, text)
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = got(no, bytes.utf8())
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); dropped(no, code, reason) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = dropped(no, code, reason)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
                dropped(no, response?.code ?: 0, if (response == null && t is java.io.IOException) "no connection" else response?.message.orEmpty())
        })
        timer.schedule({ synchronized(lock) { if (no == lineNo && !ready) { ws?.cancel(); dropped(no, 0, "it took too long to connect") }; Unit } }, 9, TimeUnit.SECONDS)
    }

    private fun dropped(no: Int, code: Int, reason: String) {
        var tell: String? = null
        synchronized(lock) {
            if (no != lineNo) return
            lineNo++; ws = null
            val wasReady = ready; ready = false
            if (wasReady && now() - readyAt > 4000) { quickDrops = 0; attempt = 0 } else if (wasReady) { quickDrops++; attempt = 1 } else attempt++
            val why = LiveWire.why(code, reason)
            // Each voice has its own allowance, so if one says it's used up, try the other once.
            val spent = why.startsWith("Google turned down")
            if (spent && !wasReady && attempt < 2) attempt = 2
            else if (spent) attempt = 9
            val hopeless = why.startsWith("Google won't") || why.startsWith("Google wants")
            if (!wasReady || quickDrops > 0) lastError = why + (if (spent) " Google's words: ${reason.take(200)} ($code)" else "")
            if (!hopeless && attempt < (if (reason == "no connection") 2 else 3) && quickDrops < 3 && (active || idleRedials++ < 6)) {
                val next = lineNo
                timer.schedule({ synchronized(lock) { if (lineNo == next && ws == null) dial(); Unit } }, 250, TimeUnit.MILLISECONDS)
            } else if (active) tell = why
            Unit
        }
        tell?.let { fail(it) }
    }

    private fun hangUp() { lineNo++; ready = false; val w = ws; ws = null; w?.close(1000, null) }

    private fun say(m: String) { synchronized(lock) { if (ready) ws?.send(m) else waiting.addLast(m); Unit } }

    // ================= a conversation =================
    /** He said her name (and maybe a request), took a picture, or the app has something to tell him. */
    fun start(said: String, photo: ByteArray? = null, mic: Boolean = true) {
        synchronized(lock) {
            if (!active) { active = true; endAfter = false; waiting.clear(); soundWaiting.clear(); hisLine = ""; herLine = "" }
            lastStir = now(); askedAt = now(); spokeAt = 0L
            if (photo != null) say(LiveWire.picture(Base64.encodeToString(photo, Base64.NO_WRAP)))
            say(LiveWire.text(said))
            if (ws == null) { attempt = 0; quickDrops = 0; dial() }
        }
        ui.mode("thinking")
        openSpeaker()
        if (mic) startMic()
    }

    /** He tapped her face: hush her, or if she's quiet, end the conversation. */
    fun tap() { if (speaking()) { muted = generating; hush(); lastStir = now(); ui.mode("listening") } else end() }

    fun end() {
        synchronized(lock) { if (!active) return; active = false; endAfter = false; askedAt = 0L; if (ready) ws?.send(LiveWire.micOff()); waiting.clear(); soundWaiting.clear() }
        stopMic(); closeSpeaker(); muted = false
        ui.ended()
    }

    private fun fail(why: String) {
        synchronized(lock) { if (!active) return; active = false; askedAt = 0L; waiting.clear(); soundWaiting.clear() }
        if (!lastError.startsWith(why)) lastError = why       // keep Google's own words if they're there
        stopMic(); closeSpeaker(); muted = false
        ui.failed(why)
    }

    /** Hangs up. The conversation can be picked up again for a while, unless [forget]. */
    fun close(forget: Boolean = false) {
        end()
        synchronized(lock) { hangUp(); if (forget) handle = null }
    }

    fun shutdown() { close(); timer.shutdownNow(); jobs.shutdownNow() }

    private fun watch() {
        if (!active) return
        if (speaking()) {
            lastStir = now()
            // The speaker quit moving with nothing left to feed it: call it finished, so she isn't stuck "talking".
            val at = synchronized(trackLock) { played() }
            if (at != headAt || toPlay.isNotEmpty() || generating) { headAt = at; headSince = now() } else if (now() - headSince > 1500) hush()
            return
        }
        if (running.get() > 0) { lastStir = now(); return }
        if (endAfter && !generating) { end(); return }
        val a = askedAt
        if (a > 0 && now() - a > 15_000) { fail("Google's live voice isn't answering."); synchronized(lock) { hangUp() }; return }
        if (a == 0L && now() - lastStir > 15_000) end()
    }

    // ================= what comes back =================
    @Volatile private var generating = false
    @Volatile private var muted = false
    private var hisLine = ""
    private var herLine = ""

    private fun got(no: Int, raw: String) {
        val n = try { LiveWire.News(JSONObject(raw)) } catch (e: Exception) { return }
        synchronized(lock) {
            if (no != lineNo) return
            n.handle?.let { handle = it; handleAt = now() }
            if (n.ready) {
                ready = true; readyAt = now(); lastError = ""
                while (waiting.isNotEmpty()) ws?.send(waiting.removeFirst())
                while (soundWaiting.isNotEmpty()) ws?.send(soundWaiting.removeFirst())
            }
            if (n.goingAway) timer.schedule({ redial(no) }, 100, TimeUnit.MILLISECONDS)
        }
        if (n.interrupted) { gate.realVoice(); hush(); generating = false; muted = false; herLine = ""; if (active) ui.mode("listening") }
        if (!active) { if (n.turnOver) generating = false; n.calls.forEach { say(LiveWire.done(it.id, it.name, "Not done. The conversation had ended.")) }; return }
        if (n.hisWords.isNotBlank()) { lastStir = now(); if (herLine.isNotEmpty()) { herLine = ""; hisLine = "" }; hisLine += n.hisWords; ui.words(hisLine.trim(), true) }
        for ((b64, rate) in n.sound) {
            generating = true; askedAt = 0L
            if (!muted) play(Base64.decode(b64, Base64.DEFAULT), rate)
        }
        if (n.herWords.isNotEmpty() && !muted) { hisLine = ""; herLine += n.herWords; ui.words(herLine.trim(), false) }
        n.calls.forEach { c -> askedAt = 0L; running.incrementAndGet(); jobs.execute { doJob(no, c) } }
        if (n.cancelled.isNotEmpty()) synchronized(cancelled) { cancelled += n.cancelled }
        if (n.turnOver) {
            generating = false; muted = false; hisLine = ""; lastStir = now(); askedAt = 0L
            tools.turn++            // a yes to "delete the whole folder?" only counts after she's asked
            herLine = if (herLine.isEmpty()) "" else "$herLine\n"
        }
    }

    /** Google ends every line after about ten minutes. Move to a new one between sentences. */
    private fun redial(no: Int) {
        synchronized(lock) {
            if (no != lineNo) return
            if (speaking() || generating || running.get() > 0) { timer.schedule({ redial(no) }, 400, TimeUnit.MILLISECONDS); return }
            if (!active && idleRedials++ >= 6) { hangUp(); return }
            hangUp(); attempt = 0; dial()
        }
    }

    private val cancelled = mutableSetOf<String>()
    private fun doJob(no: Int, c: LiveWire.Call) {
        try {
            val skip = synchronized(cancelled) { cancelled.remove(c.id) }
            val out = when {
                skip -> "Not done. Bone cut in first."
                c.name == "current_time" -> java.text.SimpleDateFormat("EEEE, MMMM d, yyyy, h:mm a", java.util.Locale.US).format(java.util.Date())
                c.name == "stop_listening" -> { endAfter = true; "Okay. Say bye in a word or two." }
                c.name in FreeWeb.NAMES -> web.run(c.name, c.args)
                else -> { lastTool = c.name; lastToolAt = now(); tools.run(c.name, c.args).also { lastToolAt = now() } }
            }
            synchronized(lock) {
                if (no == lineNo) { askedAt = now(); ws?.send(LiveWire.done(c.id, c.name, out)) }
                else say(LiveWire.text("[Note from the app: the line dropped, but ${c.name} already ran, so don't repeat it. Result: ${out.take(1500)}]"))
            }
        } finally { running.decrementAndGet(); lastStir = now() }
    }

    // ================= his voice =================
    private val gate = LiveGate()
    @Volatile private var micRun = 0
    @Volatile private var micOn = false
    @Volatile private var spokeAt = 0L      // when he was last heard, to time her answers

    fun stopMic() { micRun++; micOn = false }

    @SuppressLint("MissingPermission")   // the activity checks
    fun startMic() {
        if (micOn || !active) return
        micOn = true
        val me = ++micRun
        thread {
            var rec: AudioRecord? = null; var aec: AcousticEchoCanceler? = null; var ns: NoiseSuppressor? = null
            var broken = false
            try {
                Thread.sleep(120)       // let the speech recognizer hand the microphone back
                if (me != micRun) return@thread
                val size = maxOf(AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), 12800)
                val r = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
                rec = r
                if (r.state != AudioRecord.STATE_INITIALIZED) { broken = true; return@thread }
                if (AcousticEchoCanceler.isAvailable()) aec = AcousticEchoCanceler.create(r.audioSessionId)?.apply { enabled = true }
                if (NoiseSuppressor.isAvailable()) ns = NoiseSuppressor.create(r.audioSessionId)?.apply { enabled = true }
                r.startRecording()
                val out = ArrayList<ShortArray>(); var dead = 0
                while (me == micRun) {
                    val buf = ShortArray(320); var n = 0
                    while (n < buf.size) { val k = r.read(buf, n, buf.size - n); if (k <= 0) { broken = true; return@thread }; n += k }
                    dead = if (buf.all { it.toInt() == 0 }) dead + 1 else 0
                    if (dead > 150) { broken = true; return@thread }     // another app has the microphone
                    val her = herLevel()
                    if (her == null && BargeIn.db(buf, 0, buf.size) > -42) spokeAt = now()
                    out += gate.frame(buf, her)
                    if (out.size >= 2) { sendSound(out); out.clear() }
                }
            } catch (e: Exception) { broken = true }
            finally {
                try { aec?.release(); ns?.release() } catch (e: Exception) {}
                try { rec?.stop() } catch (e: Exception) {}
                try { rec?.release() } catch (e: Exception) {}
                if (me == micRun) { micOn = false; if (broken) fail("I can't get the microphone. Another app may be using it.") }
            }
        }
    }

    private fun sendSound(frames: List<ShortArray>) {
        val b = ByteBuffer.allocate(frames.sumOf { it.size } * 2).order(ByteOrder.LITTLE_ENDIAN)
        frames.forEach { f -> f.forEach { b.putShort(it) } }
        val m = LiveWire.audio(Base64.encodeToString(b.array(), Base64.NO_WRAP))
        synchronized(lock) {
            if (!active) return
            if (ready) ws?.send(m) else { soundWaiting.addLast(m); if (soundWaiting.size > 75) soundWaiting.removeFirst() }     // the last 3 seconds
            Unit
        }
    }

    // ================= her voice =================
    private val toPlay = LinkedBlockingQueue<Pair<ByteArray, Int>>()
    @Volatile private var speakerRun = 0
    private val trackLock = Any()
    private var track: AudioTrack? = null
    private var trackRate = 0
    private var written = 0L                        // samples handed to the speaker since the last hush
    private val loud = ArrayList<Double>()          // her loudness, every 20 ms, for the same stretch
    @Volatile private var flushNo = 0

    private var headAt = -1L
    private var headSince = 0L

    private fun played(): Long = track?.let { it.playbackHeadPosition.toLong() and 0xffffffffL } ?: 0L
    fun speaking(): Boolean = toPlay.isNotEmpty() || synchronized(trackLock) { track != null && played() < written }

    /** How loud she is about now, or null when she's quiet. The echo reaches the microphone a little late. */
    private fun herLevel(): Double? { synchronized(trackLock) {
        if (track == null || trackRate == 0 || written == 0L) return null
        val head = played(); if (head >= written + trackRate / 5) return null
        if (head >= written && toPlay.isEmpty() && !generating) return null
        val at = (head / (trackRate / 50)).toInt()
        var m = -100.0; for (i in maxOf(0, at - 20)..minOf(loud.size - 1, at + 5)) m = maxOf(m, loud[i])
        return m
    } }

    private fun play(pcm: ByteArray, rate: Int) {
        if (!speaking()) {
            val from = if (spokeAt > 0) spokeAt else 0L
            if (from > 0 && now() - from < 20_000) timing = String.format(java.util.Locale.US, "Live voice: answered in %.1f s", (now() - from) / 1000.0)
            ui.mode("talking")
        }
        toPlay.put(pcm to rate)
    }

    private fun openSpeaker() {
        synchronized(trackLock) { if (speakerRun % 2 == 1) return; speakerRun++ }
        val me = speakerRun
        thread {
            var talking = false; var padded = false; var pulseAt = 0L
            while (me == speakerRun) {
                val next = toPlay.peek()        // stays in line until it's in the speaker, so she counts as talking throughout
                if (next == null) {
                    Thread.sleep(15)
                    if (talking && !padded && !generating) {        // a bit of quiet pushes the last word out of the speaker's buffer
                        padded = true
                        val t = synchronized(trackLock) { track?.also { written += trackRate / 5 } }
                        try { t?.write(ByteArray(trackRate / 5 * 2), 0, trackRate / 5 * 2) } catch (e: Exception) {}
                    }
                    if (talking && !speaking() && !generating) { talking = false; if (active) ui.mode("listening") }
                } else {
                    talking = true; padded = false
                    val my = flushNo; val (pcm, rate) = next
                    val t = synchronized(trackLock) { if (my == flushNo && (track == null || trackRate != rate)) makeTrack(rate); track }
                    if (t == null) { toPlay.remove(next); continue }
                    var i = 0; val step = rate / 50 * 2
                    while (i < pcm.size && me == speakerRun && my == flushNo) {
                        val n = minOf(step, pcm.size - i) and 1.inv(); if (n <= 0) break
                        synchronized(trackLock) {
                            if (my != flushNo) return@synchronized
                            val s = ShortArray(n / 2); ByteBuffer.wrap(pcm, i, n).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(s)
                            // counted by where it falls, since pieces don't always come in whole 20 ms steps
                            val slot = (written / (rate / 50)).toInt(); val d = BargeIn.db(s, 0, s.size)
                            while (loud.size <= slot) loud += -100.0
                            loud[slot] = maxOf(loud[slot], d)
                            written += n / 2
                        }
                        if (my != flushNo) break
                        try { t.write(pcm, i, n) } catch (e: Exception) { break }
                        i += n
                    }
                    toPlay.remove(next)
                }
                if (talking && now() - pulseAt > 230) { pulseAt = now(); ui.pulse() }
            }
        }
    }

    private fun makeTrack(rate: Int) {
        try { track?.release() } catch (e: Exception) {}
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(min, rate / 5 * 2)).setTransferMode(AudioTrack.MODE_STREAM).build().also {
                // Start on little: a one-word answer is shorter than the buffer.
                if (android.os.Build.VERSION.SDK_INT >= 31) it.setStartThresholdInFrames(rate / 25)
                it.play()
            }
        trackRate = rate; written = 0; loud.clear()
    }

    /** Stop the sound right now. */
    private fun hush() {
        flushNo++; toPlay.clear()
        synchronized(trackLock) {
            // A new track each time: its counter starts from zero, and nothing old is left in it.
            try { track?.pause(); track?.flush(); track?.release() } catch (e: Exception) {}
            track = null; written = 0; loud.clear()
        }
    }

    private fun closeSpeaker() { synchronized(trackLock) { if (speakerRun % 2 == 1) speakerRun++ }; hush(); generating = false }
}

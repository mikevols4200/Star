package com.mikevols.star

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import kotlin.concurrent.thread

/**
 * The microphone while Star is talking. The phone's speech recognizer can't pick Bone out from under her voice, so
 * this only listens for "somebody louder than me is talking", with the phone's echo canceling on.
 */
class Ears(private val herLevel: () -> Double?, private val onVoice: () -> Unit, private val onBroken: () -> Unit) {
    val ear = BargeIn()
    @Volatile private var run = 0
    @Volatile var on = false; private set

    fun stop() { run++; on = false }

    @SuppressLint("MissingPermission")   // the caller checks
    fun start() {
        if (on) return
        on = true
        val me = ++run
        thread {
            var rec: AudioRecord? = null
            var aec: AcousticEchoCanceler? = null
            var ns: NoiseSuppressor? = null
            var broken = false; var heard = false
            try {
                Thread.sleep(120)       // let the speech recognizer hand the microphone back
                if (me != run) return@thread
                val size = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), 6400)
                val r = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
                rec = r
                if (r.state != AudioRecord.STATE_INITIALIZED) { broken = true; return@thread }
                if (AcousticEchoCanceler.isAvailable()) aec = AcousticEchoCanceler.create(r.audioSessionId)?.apply { enabled = true }
                if (NoiseSuppressor.isAvailable()) ns = NoiseSuppressor.create(r.audioSessionId)?.apply { enabled = true }
                r.startRecording()
                ear.newClip()
                val buf = ShortArray(RATE / 50); var dead = 0
                while (me == run) {
                    var n = 0
                    while (n < buf.size) { val k = r.read(buf, n, buf.size - n); if (k <= 0) { broken = true; return@thread }; n += k }
                    // Pure zeros for two seconds means another app has the microphone.
                    dead = if (buf.all { it.toInt() == 0 }) dead + 1 else 0
                    if (dead > 100) { broken = true; return@thread }
                    if (ear.frame(BargeIn.db(buf, 0, buf.size), herLevel())) { heard = true; return@thread }
                }
            } catch (e: Exception) { broken = true }
            finally {
                try { aec?.release(); ns?.release() } catch (e: Exception) {}
                try { rec?.stop() } catch (e: Exception) {}
                try { rec?.release() } catch (e: Exception) {}
                if (me == run) { on = false; if (heard) onVoice() else if (broken) onBroken() }
            }
        }
    }

    companion object { private const val RATE = 16000 }
}

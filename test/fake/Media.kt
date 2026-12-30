package android.media
class AudioFormat { class Builder { fun setSampleRate(i: Int) = this; fun setEncoding(i: Int) = this; fun setChannelMask(i: Int) = this; fun build() = AudioFormat() }
    companion object { const val CHANNEL_IN_MONO = 1; const val CHANNEL_OUT_MONO = 1; const val ENCODING_PCM_16BIT = 2 } }
class AudioAttributes { class Builder { fun setUsage(i: Int) = this; fun setContentType(i: Int) = this; fun build() = AudioAttributes() }
    companion object { const val USAGE_MEDIA = 1; const val CONTENT_TYPE_SPEECH = 1 } }
class MediaRecorder { class AudioSource { companion object { const val VOICE_COMMUNICATION = 7 } } }
object World { @Volatile var mic: Short = 0; @Volatile var recording = 0 }
class AudioRecord(a: Int, val rate: Int, c: Int, d: Int, e: Int) {
    val state = 1; val audioSessionId = 1
    fun startRecording() { World.recording++ }
    fun read(b: ShortArray, o: Int, n: Int): Int { Thread.sleep(n * 1000L / rate); for (i in 0 until n) b[o + i] = if (World.mic.toInt() == 0) (if (i % 2 == 0) 3 else -3) else if (i % 40 < 20) World.mic else (-World.mic).toShort(); return n }
    fun stop() { World.recording-- }
    fun release() {}
    companion object { const val STATE_INITIALIZED = 1; fun getMinBufferSize(a: Int, b: Int, c: Int) = 1280 }
}
class AudioTrack {
    private val rate = 24000; private val size = rate / 5; private var written = 0L; private var start = 0L; private var base = 0L; @Volatile private var dead = false
    // plays in real time; stops when it runs dry
    @get:Synchronized val playbackHeadPosition: Int get() { val now = System.nanoTime(); if (start == 0L) return base.toInt(); val p = base + (now - start) * rate / 1_000_000_000; if (p >= written) { base = written; start = 0L; return written.toInt() }; return p.toInt() }
    fun play() {}
    fun pause() { dead = true }
    fun flush() {}
    fun release() { dead = true }
    fun setStartThresholdInFrames(i: Int) = i
    fun write(b: ByteArray, o: Int, n: Int): Int { while (!dead && written - playbackHeadPosition > size) Thread.sleep(3); if (dead) throw IllegalStateException(); synchronized(this) { playbackHeadPosition; if (start == 0L) start = System.nanoTime(); written += n / 2 }; return n }
    class Builder { fun setAudioAttributes(a: AudioAttributes) = this; fun setAudioFormat(a: AudioFormat) = this; fun setBufferSizeInBytes(i: Int) = this; fun setTransferMode(i: Int) = this; fun build() = AudioTrack() }
    companion object { const val MODE_STREAM = 1; fun getMinBufferSize(a: Int, b: Int, c: Int) = 1000 }
}

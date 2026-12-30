package android.media.audiofx
class AcousticEchoCanceler { var enabled = false; fun release() {}; companion object { fun isAvailable() = false; fun create(i: Int): AcousticEchoCanceler? = null } }
class NoiseSuppressor { var enabled = false; fun release() {}; companion object { fun isAvailable() = false; fun create(i: Int): NoiseSuppressor? = null } }

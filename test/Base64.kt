package android.util
object Base64 { const val NO_WRAP = 2; const val DEFAULT = 0; fun encodeToString(b: ByteArray, f: Int): String = java.util.Base64.getEncoder().encodeToString(b)
    fun decode(s: String, f: Int): ByteArray = java.util.Base64.getDecoder().decode(s) }

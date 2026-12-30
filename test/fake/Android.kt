// Just enough pretend Android for LiveVoice.kt to run on a computer: a speaker that plays in real time and a scripted microphone.
package android.os
object SystemClock { fun elapsedRealtime() = System.nanoTime() / 1_000_000 }
class Build { class VERSION { companion object { const val SDK_INT = 30 } } }

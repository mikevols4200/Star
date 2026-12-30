// A pretend line to Google. Each new line is handed to Google.answer.
package okhttp3
import java.util.concurrent.TimeUnit
object Google { @Volatile var answer: (Line) -> Unit = {}; val lines = java.util.concurrent.CopyOnWriteArrayList<Line>() }
class Response(val code: Int, val message: String)
class Request { class Builder { fun url(s: String) = this; fun build() = Request() } }
abstract class WebSocketListener { open fun onOpen(webSocket: WebSocket, response: Response) {}; open fun onMessage(webSocket: WebSocket, text: String) {}; open fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) {}
    open fun onClosing(webSocket: WebSocket, code: Int, reason: String) {}; open fun onClosed(webSocket: WebSocket, code: Int, reason: String) {}; open fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {} }
interface WebSocket { fun send(text: String): Boolean; fun close(code: Int, reason: String?): Boolean; fun cancel() }
class Line(val l: WebSocketListener) : WebSocket {
    val sent = java.util.concurrent.CopyOnWriteArrayList<String>(); @Volatile var onSend: (String) -> Unit = {}; @Volatile var gone = false
    private val ex = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it).apply { isDaemon = true } }
    override fun send(text: String): Boolean { if (gone) return false; sent += text; ex.execute { onSend(text) }; return true }
    override fun close(code: Int, reason: String?): Boolean { gone = true; return true }
    override fun cancel() { gone = true }
    fun tell(s: String) { ex.execute { if (!gone) l.onMessage(this, s) } }
    fun drop(code: Int, why: String) { ex.execute { l.onClosing(this, code, why); l.onClosed(this, code, why) } }
    fun open() { ex.execute { l.onOpen(this, Response(101, "")) } }
}
class OkHttpClient { class Builder { fun connectTimeout(a: Long, b: TimeUnit) = this; fun readTimeout(a: Long, b: TimeUnit) = this; fun pingInterval(a: Long, b: TimeUnit) = this; fun build() = OkHttpClient() }
    fun newWebSocket(r: Request, l: WebSocketListener): WebSocket = Line(l).also { Google.lines += it; Google.answer(it); it.open() } }

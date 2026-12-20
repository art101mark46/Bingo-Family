package family.bingo.host

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Minimal Hearth v1 client for the Android host spike: hello/welcome only. */
class HearthRelayClient(
    private val endpoint: String,
    private val deviceId: String,
    private val secret: String?,
    private val onState: (String, String?) -> Unit,
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()
    @Volatile private var socket: WebSocket? = null

    fun connect() {
        val url = endpoint.trim().let { if (it.endsWith("/ws")) it else it.trimEnd('/') + "/ws" }
        val request = Request.Builder().url(url).build()
        onState("connecting", null)
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val hello = JSONObject()
                    .put("t", "hello")
                    .put("protocol", 1)
                    .put("uuid", deviceId)
                    .put("name", "Bingo Family Host")
                    .put("device", "Android")
                    .put("app", "Bingo Family")
                if (!secret.isNullOrBlank()) hello.put("secret", secret)
                webSocket.send(hello.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val frame = JSONObject(text)
                    when (frame.optString("t")) {
                        "welcome" -> {
                            if (frame.optInt("protocol") == 1) onState("connected", null)
                            else onState("error", "Hearth protocol mismatch")
                        }
                        "error" -> onState("error", "${frame.optString("code")}: ${frame.optString("message")}")
                    }
                } catch (error: Exception) {
                    onState("error", "Invalid Hearth frame: ${error.message}")
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                onState("disconnected", t.message ?: "Hearth connection failed")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                onState("disconnected", "Hearth closed ($code): $reason")
            }
        })
    }

    fun close() {
        socket?.close(1000, "Bingo Family host stopping")
        socket = null
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }
}

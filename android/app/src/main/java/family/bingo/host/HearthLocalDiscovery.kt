package family.bingo.host

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Looks for Hearth on this device and verifies the actual v1 welcome handshake. */
object HearthLocalDiscovery {
    private const val PROTOCOL_VERSION = 1

    fun probe(endpoint: String, deviceId: String, secret: String?, onResult: (Boolean, String?) -> Unit) {
        val completed = AtomicBoolean(false)
        val client = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
        fun finish(found: Boolean, message: String?) {
            if (!completed.compareAndSet(false, true)) return
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
            onResult(found, message)
        }
        val wsUrl = endpoint.trim().let { if (it.endsWith("/ws")) it else it.trimEnd('/') + "/ws" }
        val httpUrl = when {
            wsUrl.startsWith("ws://", true) -> "http://" + wsUrl.substring(5)
            wsUrl.startsWith("wss://", true) -> "https://" + wsUrl.substring(6)
            else -> wsUrl
        }
        val request = try { Request.Builder().url(httpUrl).build() } catch (_: Exception) {
            finish(false, "The local Hearth address is invalid.")
            return
        }
        val socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val hello = JSONObject()
                    .put("t", "hello")
                    .put("protocol", PROTOCOL_VERSION)
                    .put("uuid", deviceId)
                    .put("name", "Bingo Family Discovery")
                    .put("device", "Android")
                    .put("app", "Bingo Family")
                if (!secret.isNullOrBlank()) hello.put("secret", secret)
                webSocket.send(hello.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val frame = try { JSONObject(text) } catch (_: Exception) {
                    finish(false, "The local service returned an invalid handshake.")
                    webSocket.cancel()
                    return
                }
                when (frame.optString("t")) {
                    "welcome" -> {
                        if (frame.optInt("protocol") == PROTOCOL_VERSION) {
                            finish(true, null)
                            webSocket.close(1000, "Bingo Family discovery complete")
                        } else {
                            finish(false, "A Hearth service responded, but its protocol version is not supported.")
                            webSocket.close(1002, "protocol mismatch")
                        }
                    }
                    "error" -> {
                        finish(false, "Hearth rejected the connection: " + frame.optString("message"))
                        webSocket.close(1008, "discovery rejected")
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                finish(false, "No Hearth v1 relay responded at this phone local address.")
            }
        })
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (completed.compareAndSet(false, true)) {
                socket.cancel()
                client.dispatcher.executorService.shutdown()
                client.connectionPool.evictAll()
                onResult(false, "No Hearth v1 response was received. You can enter a Wi-Fi relay address manually.")
            }
        }, 4_000)
    }
}

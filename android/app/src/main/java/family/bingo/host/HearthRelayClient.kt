package family.bingo.host

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Bingo Family's small native Hearth v1 client.
 *
 * Implements only the verified wire-protocol subset needed by the game host:
 * hello/welcome, subscribe/unsubscribe acknowledgements, publish acknowledgements
 * and incoming channel messages. It is intentionally not a copy of Hearth's
 * server or a replacement for its SDK.
 */
class HearthRelayClient(
    private val endpoint: String,
    private val deviceId: String,
    private val secret: String?,
    private val onState: (String, String?) -> Unit,
    private val onMessage: (channel: String, message: JSONObject, senderUuid: String?) -> Unit = { _, _, _ -> },
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()
    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
    private val requestSequence = AtomicInteger(0)
    private val pending = ConcurrentHashMap<String, CompletableFuture<JSONObject>>()
    private val desiredChannels = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var socket: WebSocket? = null
    @Volatile private var connected = false
    @Volatile private var manuallyClosed = false
    @Volatile private var reconnectAttempt = 0
    @Volatile private var reconnectTask: java.util.concurrent.ScheduledFuture<*>? = null

    fun connect() {
        manuallyClosed = false
        openSocket()
    }

    private fun openSocket() {
        if (manuallyClosed) return
        val websocketUrl = endpoint.trim().let { if (it.endsWith("/ws")) it else it.trimEnd('/') + "/ws" }
        val httpUrl = when {
            websocketUrl.startsWith("ws://", ignoreCase = true) -> "http://" + websocketUrl.substring(5)
            websocketUrl.startsWith("wss://", ignoreCase = true) -> "https://" + websocketUrl.substring(6)
            else -> websocketUrl
        }
        onState(if (reconnectAttempt == 0) "connecting" else "reconnecting", null)
        val request = try {
            Request.Builder().url(httpUrl).build()
        } catch (error: Exception) {
            manuallyClosed = true
            onState("error", "Invalid Hearth relay URL: ${error.message}")
            return
        }
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val hello = JSONObject()
                    .put("t", "hello")
                    .put("protocol", PROTOCOL_VERSION)
                    .put("uuid", deviceId)
                    .put("name", "Bingo Family Host")
                    .put("device", "Android")
                    .put("app", "Bingo Family")
                if (!secret.isNullOrBlank()) hello.put("secret", secret)
                webSocket.send(hello.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleFrame(webSocket, text)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (socket !== webSocket || manuallyClosed) return
                connected = false
                socket = null
                failPending(t.message ?: "Hearth connection failed")
                scheduleReconnect(t.message ?: "Hearth connection failed")
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                // Start recovery as soon as the peer initiates a close handshake.
                // Waiting for onClosed can leave the host appearing connected while
                // OkHttp completes the close exchange.
                if (socket !== webSocket || manuallyClosed) return
                connected = false
                socket = null
                failPending("Hearth is closing ($code): $reason")
                scheduleReconnect("Hearth is closing ($code): $reason")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (socket !== webSocket || manuallyClosed) return
                connected = false
                socket = null
                failPending("Hearth closed ($code): $reason")
                scheduleReconnect("Hearth closed ($code): $reason")
            }
        })
    }

    private fun handleFrame(webSocket: WebSocket, text: String) {
        val frame = try { JSONObject(text) } catch (error: Exception) {
            onState("error", "Invalid Hearth frame: ${error.message}")
            return
        }
        when (frame.optString("t")) {
            "welcome" -> {
                if (frame.optInt("protocol") != PROTOCOL_VERSION) {
                    connected = false
                    onState("error", "Hearth protocol mismatch")
                    manuallyClosed = true
                    webSocket.close(1002, "protocol mismatch")
                    return
                }
                connected = true
                reconnectAttempt = 0
                reconnectTask?.cancel(false)
                reconnectTask = null
                val channels = desiredChannels.toList()
                if (channels.isEmpty()) {
                    onState("connected", null)
                } else {
                    val restores = channels.map { sendSubscribe(it) }
                    CompletableFuture.allOf(*restores.toTypedArray()).whenComplete { _, error ->
                        if (socket !== webSocket || !connected) return@whenComplete
                        if (error == null) onState("connected", null)
                        else {
                            onState("reconnecting", error.message ?: "Could not restore Hearth subscriptions")
                            webSocket.close(1011, "subscription restoration failed")
                        }
                    }
                }
            }
            "subscribed", "unsubscribed", "puback", "herenow", "pong" -> {
                val id = frame.optString("id")
                pending.remove(id)?.complete(frame)
            }
            "msg" -> {
                if (frame.has("message") && frame.opt("message") is JSONObject) {
                    val sender = frame.optJSONObject("from")?.optString("uuid")?.takeIf { it.isNotBlank() }
                    onMessage(frame.optString("channel"), frame.getJSONObject("message"), sender)
                }
            }
            "error" -> {
                val id = frame.optString("id")
                val message = "${frame.optString("code")}: ${frame.optString("message")}"
                if (id.isNotBlank()) {
                    pending.remove(id)?.completeExceptionally(IllegalStateException(message))
                } else {
                    onState("error", message)
                    if (frame.optString("code") == "AUTH_FAILED" || frame.optString("code") == "PROTOCOL_MISMATCH") {
                        manuallyClosed = true
                        socket?.close(1008, "Hearth rejected the connection")
                    }
                }
            }
        }
    }

    fun subscribe(channel: String): CompletableFuture<Unit> {
        requireValidChannel(channel)
        desiredChannels.add(channel)
        if (!connected) return failedFuture(IllegalStateException("Hearth is not connected yet."))
        return sendSubscribe(channel).thenApply { Unit }
    }

    private fun sendSubscribe(channel: String): CompletableFuture<JSONObject> =
        request(JSONObject().put("t", "sub").put("channels", org.json.JSONArray().put(channel)), "subscribed")

    fun unsubscribe(channel: String): CompletableFuture<Unit> {
        desiredChannels.remove(channel)
        if (!connected) return CompletableFuture.completedFuture(Unit)
        return request(JSONObject().put("t", "unsub").put("channels", org.json.JSONArray().put(channel)), "unsubscribed")
            .thenApply { Unit }
    }

    fun publish(channel: String, message: JSONObject): CompletableFuture<String> {
        requireValidChannel(channel)
        if (!connected) return failedFuture(IllegalStateException("Hearth is not connected."))
        return request(
            JSONObject().put("t", "pub").put("channel", channel).put("message", message),
            "puback",
        ).thenApply { it.optString("timetoken") }
    }

    private fun request(frame: JSONObject, expectedReply: String): CompletableFuture<JSONObject> {
        val webSocket = socket
        if (!connected || webSocket == null) return failedFuture(IllegalStateException("Hearth is not connected."))
        val id = "bf${requestSequence.incrementAndGet()}-${UUID.randomUUID().toString().take(8)}"
        frame.put("id", id)
        val future = CompletableFuture<JSONObject>()
        pending[id] = future
        scheduler.schedule({
            if (pending.remove(id) != null) {
                future.completeExceptionally(IllegalStateException("Hearth request timed out ($expectedReply)."))
            }
        }, REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        if (!webSocket.send(frame.toString())) {
            pending.remove(id)
            future.completeExceptionally(IllegalStateException("Hearth could not send the request."))
        }
        return future
    }

    private fun scheduleReconnect(reason: String) {
        if (manuallyClosed) return
        reconnectAttempt += 1
        onState("reconnecting", reason)
        val delay = minOf(5_000L, 250L * (1L shl minOf(reconnectAttempt - 1, 4)))
        reconnectTask?.cancel(false)
        reconnectTask = scheduler.schedule({ openSocket() }, delay, TimeUnit.MILLISECONDS)
    }

    private fun failPending(reason: String) {
        val entries = pending.entries.toList()
        entries.forEach { (id, future) ->
            if (pending.remove(id, future)) future.completeExceptionally(IllegalStateException(reason))
        }
    }

    fun close() {
        manuallyClosed = true
        connected = false
        reconnectTask?.cancel(false)
        reconnectTask = null
        failPending("Bingo Family host stopping")
        socket?.cancel()
        socket = null
        scheduler.shutdownNow()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
        onState("disconnected", null)
    }

    private fun requireValidChannel(channel: String) {
        require(channel.matches(Regex("[A-Za-z0-9._:~-]{1,128}"))) { "Invalid Hearth channel name." }
    }

    private fun <T> failedFuture(error: Throwable): CompletableFuture<T> =
        CompletableFuture<T>().also { it.completeExceptionally(error) }

    companion object {
        const val PROTOCOL_VERSION = 1
        private const val REQUEST_TIMEOUT_MS = 10_000L
    }
}

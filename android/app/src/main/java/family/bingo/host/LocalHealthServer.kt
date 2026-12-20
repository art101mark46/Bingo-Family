package family.bingo.host

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

/** Tiny LAN-only status endpoint. It deliberately exposes no game credentials or controls. */
class LocalHealthServer(private val port: Int = 8091) {
    private val active = AtomicBoolean(false)
    private var server: ServerSocket? = null
    private var thread: Thread? = null

    fun start() {
        if (!active.compareAndSet(false, true)) return
        thread = Thread({
            try {
                ServerSocket(port).use { socketServer ->
                    server = socketServer
                    while (active.get()) {
                        val client = socketServer.accept()
                        Thread { handle(client) }.start()
                    }
                }
            } catch (error: Exception) {
                if (active.get()) HostStatus.lastError.set("Local status server: ${error.message}")
            } finally {
                active.set(false)
                server = null
            }
        }, "bf-health-server").apply { isDaemon = true; start() }
    }

    private fun handle(socket: Socket) {
        socket.use { client ->
            try {
                val reader = BufferedReader(InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII))
                val request = reader.readLine() ?: return
                while (reader.readLine()?.isNotEmpty() == true) { /* consume headers */ }
                val path = request.split(" ").getOrNull(1)
                val body = if (path == "/health") {
                    JSONObject()
                        .put("ok", HostStatus.running.get())
                        .put("service", "bingo-family-android-host")
                        .put("relayConnected", HostStatus.relayConnected.get())
                        .put("relayState", HostStatus.relayState.get())
                        .put("relayUrl", HostStatus.relayUrl.get())
                        .put("deviceId", HostStatus.deviceId.get())
                        .put("lastError", HostStatus.lastError.get())
                        .toString()
                } else JSONObject().put("error", "Not found").toString()
                val status = if (path == "/health") "200 OK" else "404 Not Found"
                val bytes = body.toByteArray(StandardCharsets.UTF_8)
                val output = client.getOutputStream()
                output.write("HTTP/1.1 $status\r\nContent-Type: application/json; charset=utf-8\r\nCache-Control: no-store\r\nConnection: close\r\nContent-Length: ${bytes.size}\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                output.write(bytes)
                output.flush()
            } catch (_: Exception) { /* client disconnected */ }
        }
    }

    fun stop() {
        active.set(false)
        try { server?.close() } catch (_: Exception) { }
        thread?.interrupt()
    }
}

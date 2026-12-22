package family.bingo.host

import family.bingo.host.session.BingoSessionAuthority
import family.bingo.host.session.HostParticipation
import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.NetworkInterface
import java.net.Inet4Address
import java.util.Collections
import java.nio.charset.StandardCharsets
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Trusted-LAN HTTP API for the Android-owned Bingo session authority.
 *
 * This is an early integration surface, not an internet-facing server. Player and
 * host tokens are bearer credentials and must only be sent over a trusted local
 * network. Serves the embedded browser join/play and host dashboards to devices on the trusted LAN.
 */
class LocalBingoApiServer(
    private val authority: BingoSessionAuthority,
    private val relay: HearthRelayClient,
    private val bridge: BingoHearthBridge,
    private val automaticCaller: AutomaticCallerController,
    private val readAsset: (String) -> String,
    private val port: Int = 8091,
) {
    private val active = AtomicBoolean(false)
    @Volatile private var server: ServerSocket? = null
    @Volatile private var workers: ExecutorService? = null
    private var acceptThread: Thread? = null

    fun start() {
        if (!active.compareAndSet(false, true)) return
        workers = Executors.newFixedThreadPool(8)
        acceptThread = Thread({
            try {
                ServerSocket(port).use { listener ->
                    server = listener
                    while (active.get()) {
                        val client = listener.accept()
                        workers?.execute { handle(client) } ?: client.close()
                    }
                }
            } catch (error: Exception) {
                if (active.get()) HostStatus.lastError.set("Local Bingo API: ${error.message}")
            } finally {
                active.set(false)
                server = null
            }
        }, "bf-local-api").apply { isDaemon = true; start() }
    }

    private fun handle(socket: Socket) {
        socket.use { client ->
            try {
                client.soTimeout = 5000
                val input = BufferedInputStream(client.getInputStream())
                val requestLine = readLine(input) ?: return
                val requestParts = requestLine.split(" ")
                if (requestParts.size < 2) {
                    respond(client, 400, JSONObject().put("error", "Invalid request"))
                    return
                }
                val method = requestParts[0].uppercase()
                val uri = URI(requestParts[1])
                val path = uri.path ?: "/"
                val headers = linkedMapOf<String, String>()
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    val separator = line.indexOf(':')
                    if (separator > 0) headers[line.substring(0, separator).trim().lowercase()] =
                        line.substring(separator + 1).trim()
                }
                if (method == "OPTIONS") {
                    respond(client, 204, JSONObject())
                    return
                }
                val length = headers["content-length"]?.toIntOrNull() ?: 0
                if (length !in 0..MAX_BODY_BYTES) {
                    respond(client, 413, JSONObject().put("error", "Request body too large"))
                    return
                }
                val bytes = ByteArray(length)
                var offset = 0
                while (offset < length) {
                    val count = input.read(bytes, offset, length - offset)
                    if (count < 0) throw IllegalArgumentException("Incomplete request body")
                    offset += count
                }
                val body = if (length == 0) JSONObject() else JSONObject(String(bytes, StandardCharsets.UTF_8))
                if (method == "GET" && path == "/api/network") {
                    respond(client, 200, JSONObject().put("hostAddress", lanAddress()).put("port", port))
                    return
                }
                if (method == "GET" && path == "/display") {
                    val roomCode = Regex("(?:^|&)room=([0-9]{6})(?:&|$)").find(uri.rawQuery ?: "")?.groupValues?.get(1)
                        ?: throw IllegalArgumentException("Display URL needs a six-digit room code.")
                    val page = """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"><title>Bingo Family Display</title><style>body{margin:0;background:#101b38;color:white;font-family:system-ui;text-align:center}main{padding:3vh 3vw}.room{font-size:2vw;opacity:.7}.number{font-size:min(32vw,42vh);font-weight:900;line-height:1.1;color:#facc15}.list{display:flex;flex-wrap:wrap;justify-content:center;gap:1vw}.list span{font-size:3vw;background:#26375e;border-radius:12px;padding:1vw 1.5vw}</style></head><body><main><div class="room">BINGO FAMILY · ROOM $roomCode</div><div id="number" class="number">—</div><div id="remaining"></div><h2>Numbers called</h2><div id="list" class="list"></div></main><script>async function update(){try{const r=await fetch('/api/rooms/$roomCode/display');if(!r.ok)return;const d=await r.json();document.querySelector('#number').textContent=d.calledNumbers?.at(-1)??'—';document.querySelector('#remaining').textContent=d.remainingCount+' remaining';document.querySelector('#list').innerHTML=[...(d.calledNumbers||[])].reverse().map(n=>'<span>'+n+'</span>').join('')}catch(e){}}update();setInterval(update,1000)</script></body></html>"""
                    respondText(client, 200, page, "text/html; charset=utf-8")
                    return
                }
                if (method == "GET" && (path == "/" || path == "/host")) {
                    respondText(client, 200, readAsset("index.html"), "text/html; charset=utf-8")
                    return
                }
                val qrMatch = Regex("^/api/rooms/([0-9]{6})/qr\\.png$").matchEntire(path)
                if (method == "GET" && qrMatch != null) {
                    val invite = "http://${lanAddress()}:$port/?room=${qrMatch.groupValues[1]}"
                    respondBytes(client, 200, qrPng(invite), "image/png")
                    return
                }
                val result = route(method, path, body, uri.rawQuery)
                respond(client, 200, result)
            } catch (error: IllegalArgumentException) {
                respond(client, 400, JSONObject().put("error", error.message ?: "Invalid request"))
            } catch (error: IllegalStateException) {
                respond(client, 403, JSONObject().put("error", error.message ?: "Request rejected"))
            } catch (error: NoSuchElementException) {
                respond(client, 404, JSONObject().put("error", error.message ?: "Endpoint not found"))
            } catch (error: Exception) {
                respond(client, 500, JSONObject().put("error", "Local API error"))
            }
        }
    }

    @Synchronized
    private fun route(method: String, path: String, body: JSONObject, rawQuery: String? = null): JSONObject {
        val displayMatch = Regex("^/api/rooms/([0-9]{6})/display$").matchEntire(path)
        if (method == "GET" && displayMatch != null) {
            val snapshot = authority.publicDisplaySnapshot(displayMatch.groupValues[1])
            return JSONObject()
                .put("calledNumbers", JSONArray(snapshot.calledNumbers))
                .put("remainingCount", snapshot.remainingCount)
                .put("phase", snapshot.phase.name)
        }

        if (method == "GET" && path == "/health") {
            return JSONObject()
                .put("ok", HostStatus.running.get())
                .put("service", "bingo-family-android-host")
                .put("relayConnected", HostStatus.relayConnected.get())
                .put("relayState", HostStatus.relayState.get())
                .put("relayUrl", HostStatus.relayUrl.get())
                .put("deviceId", HostStatus.deviceId.get())
                .put("roomCode", HostStatus.activeRoomCode.get())
                .put("channel", HostStatus.activeChannel.get())
                .put("lastError", HostStatus.lastError.get())
        }

        if (method == "POST" && path == "/api/rooms") {
            check(HostStatus.activeRoomCode.get().isBlank()) { "A room is already active." }
            val participation = when (body.optString("participation", "HOST_ONLY").uppercase()) {
                "HOST_ONLY" -> HostParticipation.HOST_ONLY
                "HOST_AND_PLAYER" -> HostParticipation.HOST_AND_PLAYER
                else -> throw IllegalArgumentException("Unknown host participation mode.")
            }
            check(HostStatus.relayConnected.get()) { "Connect to Hearth before creating a room." }
            val credentials = authority.createSession(
                hostName = body.optString("hostName", ""),
                participation = participation,
                allowMultipleWinners = body.optBoolean("allowMultipleWinners", true),
                cardCount = body.optInt("cardCount", 1),
                highlightCalledNumbers = body.optBoolean("highlightCalledNumbers", true),
                calledNumbersDisplay = body.optString("calledNumbersDisplay", "ROLLING"),
                winningRuleset = body.optString("winningRuleset", "TRADITIONAL"),
                playerBoardMode = body.optString("playerBoardMode", "STANDARD"),
            )
            val channel = "bf1.${credentials.sessionId}"
            try {
                relay.subscribe(channel).get(10, java.util.concurrent.TimeUnit.SECONDS)
            } catch (error: Exception) {
                authority.closeSession(credentials.roomCode, credentials.hostToken)
                throw IllegalStateException("Could not subscribe to the Bingo session channel: ${error.cause?.message ?: error.message}")
            }
            bridge.registerSession(credentials.roomCode, credentials.sessionId, credentials.hostToken, HostStatus.deviceId.get())
            if (credentials.playerId != null && credentials.playerToken != null) {
                bridge.registerPlayer(credentials.roomCode, credentials.playerId, credentials.playerToken, HostStatus.deviceId.get())
            }
            HostStatus.activeRoomCode.set(credentials.roomCode)
            HostStatus.activeChannel.set(channel)
            val response = JSONObject()
                .put("roomCode", credentials.roomCode)
                .put("sessionId", credentials.sessionId)
                .put("channel", channel)
                .put("hostId", credentials.hostId)
                .put("hostToken", credentials.hostToken)
                .put("participation", credentials.participation.name)
            credentials.playerId?.let { response.put("playerId", it) }
            credentials.playerToken?.let { response.put("playerToken", it) }
            return response
        }

        val parts = path.trim('/').split('/')
        if (parts.size < 3 || parts[0] != "api" || parts[1] != "rooms") {
            throw NoSuchElementException("Endpoint not found.")
        }
        val roomCode = parts[2]
        val action = parts.getOrNull(3) ?: throw NoSuchElementException("Endpoint not found.")

        if (method == "GET" && action == "events") {
            val after = rawQuery.orEmpty().split("&")
                .firstOrNull { it.startsWith("after=") }
                ?.substringAfter("=")?.toLongOrNull()
                ?: throw IllegalArgumentException("A numeric after cursor is required.")
            return bridge.eventsAfter(roomCode, after)
        }
        if (method == "GET" && action == "auto-call-status") {
            return JSONObject()
                .put("running", automaticCaller.isRunning())
                .put("status", automaticCaller.status(roomCode))
        }
        if (method == "POST" && action == "join") {
            val credentials = authority.joinSession(roomCode, body.optString("playerName", ""), body.optInt("cardCount", 1))
            bridge.publishCurrentState(roomCode, "player-joined")
            return JSONObject()
                .put("roomCode", credentials.roomCode)
                .put("playerId", credentials.playerId)
                .put("playerToken", credentials.playerToken)
        }
        if (method == "POST" && action == "admit") {
            bridge.registerPlayer(
                roomCode,
                body.optString("playerId", ""),
                body.optString("playerToken", ""),
                body.optString("deviceId", ""),
            )
            bridge.publishCurrentState(roomCode, "player-admitted")
            return JSONObject().put("ok", true)
        }
        if (method == "POST" && action == "snapshot") {
            val sequenced = bridge.snapshotAtCurrentSequence(roomCode) {
                when (body.optString("role").lowercase()) {
                    "host" -> authority.hostSnapshot(roomCode, body.optString("token", ""))
                    "player" -> authority.playerSnapshot(
                        roomCode, body.optString("playerId", ""), body.optString("token", ""),
                    )
                    else -> throw IllegalArgumentException("Snapshot role must be host or player.")
                }
            }
            return snapshotJson(sequenced.snapshot).put("eventSequence", sequenced.sequence)
        }
        if (method != "POST") throw NoSuchElementException("Endpoint not found.")

        when (action) {
            "card-ready" -> {
                val waiting = authority.acknowledgeCardsVisible(
                    roomCode, body.optString("playerId", ""), body.optString("playerToken", ""),
                )
                return JSONObject().put("ok", true).put("playersStillLoading", waiting)
            }
            "ready" -> {
                authority.setPlayerReady(roomCode, body.optString("playerId", ""), body.optString("playerToken", ""),
                    body.optBoolean("ready", false))
                bridge.publishCurrentState(roomCode, "ready")
            }
            "start" -> {
                authority.startGame(roomCode, body.optString("hostToken", ""))
                bridge.publishCurrentState(roomCode, "start")
            }
            "draw" -> {
                val number = authority.drawNextNumber(roomCode, body.optString("hostToken", ""))
                bridge.publishCurrentState(roomCode, "draw")
                return JSONObject().put("number", number)
            }
            "auto-call-start" -> {
                automaticCaller.start(
                    roomCode,
                    body.optString("hostToken", ""),
                    body.optLong("intervalMs", 5_000L),
                )
                return JSONObject().put("ok", true).put("automaticCalling", true).put("waitingForCards", !authority.allPlayerCardsVisible(roomCode))
            }
            "auto-call-stop" -> {
                authority.hostSnapshot(roomCode, body.optString("hostToken", ""))
                automaticCaller.stop(roomCode)
                return JSONObject().put("ok", true).put("automaticCalling", false)
            }
            "pause" -> {
                authority.pauseGame(roomCode, body.optString("hostToken", ""))
                bridge.publishCurrentState(roomCode, "pause")
            }
            "resume" -> {
                authority.resumeGame(roomCode, body.optString("hostToken", ""))
                bridge.publishCurrentState(roomCode, "resume")
            }
            "mark" -> {
                authority.markNumber(roomCode, body.optString("playerId", ""), body.optString("playerToken", ""),
                    body.optInt("number", -1), body.optBoolean("marked", true), body.optString("ticketId").takeIf { it.isNotBlank() })
                bridge.publishCurrentState(roomCode, "mark")
            }
            "rematch-vote" -> {
                authority.voteRematch(
                    roomCode, body.optString("playerId", ""), body.optString("playerToken", ""),
                    body.optBoolean("continuePlaying", false),
                )
                bridge.publishCurrentState(roomCode, "rematch-vote")
            }
            "rematch-start" -> {
                authority.startRematch(roomCode, body.optString("hostToken", ""))
                bridge.publishCurrentState(roomCode, "rematch-start")
            }
            "claim" -> {
                val winType = runCatching { family.bingo.host.game.WinType.valueOf(body.optString("winType").uppercase()) }
                    .getOrElse { throw IllegalArgumentException("Choose Line, Two Lines or Full House.") }
                authority.submitClaim(
                    roomCode, body.optString("playerId", ""), body.optString("playerToken", ""),
                    winType, body.optString("ticketId").takeIf { it.isNotBlank() },
                    (body.optJSONArray("rowIndices") ?: JSONArray()).let { rows -> (0 until rows.length()).map { rows.getInt(it) } },
                )
                bridge.publishCurrentState(roomCode, "claim")
            }
            "claim-accept", "claim-reject" -> {
                authority.resolveClaim(roomCode, body.optString("hostToken", ""), action == "claim-accept")
                bridge.publishCurrentState(roomCode, action)
            }
            "settings" -> {
                authority.configureDisplay(
                    roomCode, body.optString("hostToken", ""),
                    body.optBoolean("highlightCalledNumbers", true),
                    body.optString("calledNumbersDisplay", "ROLLING"),
                    body.optString("winningRuleset", "TRADITIONAL"),
                    body.optString("playerBoardMode", "STANDARD"),
                )
                bridge.publishCurrentState(roomCode, "settings")
            }
            "close" -> {
                authority.hostSnapshot(roomCode, body.optString("hostToken", ""))
                automaticCaller.stop(roomCode)
                authority.closeSession(roomCode, body.optString("hostToken", ""))
                bridge.unregisterSession(roomCode)
                if (HostStatus.activeRoomCode.get() == roomCode) {
                    val channel = HostStatus.activeChannel.get()
                    if (channel.isNotBlank()) runCatching { relay.unsubscribe(channel) }
                    HostStatus.activeRoomCode.set("")
                    HostStatus.activeChannel.set("")
                }
            }
            else -> throw NoSuchElementException("Endpoint not found.")
        }
        return JSONObject().put("ok", true)
    }

    private fun snapshotJson(snapshot: family.bingo.host.session.PlayerSessionSnapshot): JSONObject {
        val players = JSONArray()
        snapshot.players.forEach { player ->
            players.put(JSONObject()
                .put("id", player.id)
                .put("name", player.name)
                .put("ready", player.ready)
                .put("connected", player.connected))
        }
        val called = JSONArray()
        snapshot.calledNumbers.forEach { number -> called.put(number) }
        val winners = JSONArray()
        snapshot.winnerIds.forEach { winnerId -> winners.put(winnerId) }
        val marked = JSONArray()
        snapshot.yourMarkedNumbers.forEach { number -> marked.put(number) }
        val tickets = JSONArray()
        snapshot.yourTickets.forEach { ticket ->
            val rows = JSONArray()
            ticket.rows.forEach { row ->
                val values = JSONArray()
                row.forEach { value -> values.put(value ?: JSONObject.NULL) }
                rows.put(values)
            }
            tickets.put(JSONObject().put("id", ticket.id).put("rows", rows))
        }
        val marksByTicket = JSONObject()
        snapshot.yourMarkedNumbersByTicket.forEach { (ticketId, numbers) ->
            val values = JSONArray()
            numbers.forEach { values.put(it) }
            marksByTicket.put(ticketId, values)
        }
        val response = JSONObject()
            .put("roomCode", snapshot.roomCode)
            .put("sessionId", snapshot.sessionId)
            .put("phase", snapshot.phase.name)
            .put("hostParticipation", snapshot.hostParticipation.name)
            .put("players", players)
            .put("calledNumbers", called)
            .put("yourMarkedNumbers", marked)
            .put("remainingCount", snapshot.remainingCount)
            .put("winnerIds", winners)
            .put("yourTickets", tickets)
            .put("yourMarkedNumbersByTicket", marksByTicket)
            .put("highlightCalledNumbers", snapshot.highlightCalledNumbers)
            .put("calledNumbersDisplay", snapshot.calledNumbersDisplay)
            .put("allowMultipleWinners", snapshot.allowMultipleWinners)
            .put("winningStage", snapshot.winningStage.name)
            .put("winningRuleset", snapshot.winningRuleset)
            .put("playerBoardMode", snapshot.playerBoardMode)
            .put("rematchVotes", JSONObject(snapshot.rematchVotes))
        snapshot.yourPlayerId?.let { response.put("yourPlayerId", it) }
        snapshot.yourTicket?.let { ticket ->
            val rows = JSONArray()
            ticket.rows.forEach { row ->
                val values = JSONArray()
                row.forEach { value -> values.put(value ?: JSONObject.NULL) }
                rows.put(values)
            }
            response.put("yourTicket", JSONObject().put("id", ticket.id).put("rows", rows))
        }
        snapshot.pendingClaim?.let { claim ->
            response.put("pendingClaim", JSONObject()
                .put("playerId", claim.playerId)
                .put("winType", claim.winType.name)
                .put("ticketId", claim.ticketId ?: JSONObject.NULL)
                .put("submittedAt", claim.submittedAt)
                .put("rowIndices", JSONArray(claim.rowIndices))
                .put("valid", claim.valid)
                .put("validationMessage", claim.validationMessage ?: JSONObject.NULL))
        }
        return response
    }

    private fun lanAddress(): String =
        Collections.list(NetworkInterface.getNetworkInterfaces())
            .filter { it.isUp && !it.isLoopback }
            .sortedBy { if (it.name.startsWith("wlan") || it.name.startsWith("ap")) 0 else 1 }
            .flatMap { Collections.list(it.inetAddresses) }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { it.isSiteLocalAddress && !it.isLoopbackAddress }
            ?.hostAddress ?: "127.0.0.1"

    private fun qrPng(value: String): ByteArray {
        val matrix = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, 480, 480)
        val bitmap = Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.RGB_565)
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            bitmap.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
        }
        val output = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
        bitmap.recycle()
        return output.toByteArray()
    }

    private fun respondText(socket: Socket, status: Int, value: String, contentType: String) =
        respondBytes(socket, status, value.toByteArray(StandardCharsets.UTF_8), contentType)

    private fun respondBytes(socket: Socket, status: Int, bytes: ByteArray, contentType: String) {
        val reason = if (status == 200) "OK" else "Not Found"
        val output = socket.getOutputStream()
        output.write(("HTTP/1.1 $status $reason\r\nContent-Type: $contentType\r\nCache-Control: no-store\r\nConnection: close\r\nContent-Length: ${bytes.size}\r\n\r\n")
            .toByteArray(StandardCharsets.US_ASCII))
        output.write(bytes)
        output.flush()
    }

    private fun readLine(input: BufferedInputStream): String? {
        val bytes = ByteArrayOutputStream()
        while (bytes.size() <= MAX_HEADER_LINE_BYTES) {
            val value = input.read()
            if (value < 0) return if (bytes.size() == 0) null else bytes.toString("US-ASCII")
            if (value == 10) break
            if (value != 13) bytes.write(value)
        }
        require(bytes.size() <= MAX_HEADER_LINE_BYTES) { "HTTP header line too long." }
        return bytes.toString("US-ASCII")
    }

    private fun respond(socket: Socket, status: Int, body: JSONObject) {
        val reason = when (status) {
            200 -> "OK"
            204 -> "No Content"
            400 -> "Bad Request"
            403 -> "Forbidden"
            404 -> "Not Found"
            413 -> "Payload Too Large"
            else -> "Internal Server Error"
        }
        val bytes = body.toString().toByteArray(StandardCharsets.UTF_8)
        val output = socket.getOutputStream()
        output.write(
            ("HTTP/1.1 $status $reason\r\n" +
                "Content-Type: application/json; charset=utf-8\r\n" +
                "Cache-Control: no-store\r\n" +
                "Connection: close\r\n" +
                "Content-Length: ${if (status == 204) 0 else bytes.size}\r\n\r\n")
                .toByteArray(StandardCharsets.US_ASCII),
        )
        if (status != 204) output.write(bytes)
        output.flush()
    }

    fun stop() {
        active.set(false)
        try { server?.close() } catch (_: Exception) { }
        workers?.shutdownNow()
        acceptThread?.interrupt()
    }

    companion object {
        private const val MAX_BODY_BYTES = 16 * 1024
        private const val MAX_HEADER_LINE_BYTES = 8 * 1024
    }
}

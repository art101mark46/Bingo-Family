package family.bingo.host

import family.bingo.host.session.BingoSessionAuthority
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.ArrayDeque
import java.util.LinkedHashMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import java.security.MessageDigest
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Application-level Bingo protocol over Hearth's transport.
 * Hearth provides delivery only; BF owns authorization, deduplication and event sequencing.
 */
class BingoHearthBridge(
    private val authority: BingoSessionAuthority,
    private val publishFrame: (String, JSONObject) -> CompletableFuture<String>,
) {
    private data class PlayerBinding(val playerId: String, val token: String)
    private data class Room(
        val roomCode: String,
        val sessionId: String,
        val channel: String,
        val hostToken: String,
        val hostDeviceId: String,
        val playersByDevice: MutableMap<String, PlayerBinding> = linkedMapOf(),
        val processedCommands: LinkedHashMap<String, Long> = linkedMapOf(),
        var sequence: Long = 0,
        val recentEvents: ArrayDeque<JSONObject> = ArrayDeque(),
    )

    private val rooms = ConcurrentHashMap<String, Room>()
    private val roomByCode = ConcurrentHashMap<String, String>()
    private val worker: ExecutorService = Executors.newSingleThreadExecutor()

    fun registerSession(roomCode: String, sessionId: String, hostToken: String, hostDeviceId: String) {
        require(hostDeviceId.isNotBlank())
        val channel = "bf1.$sessionId"
        check(rooms.putIfAbsent(channel, Room(roomCode, sessionId, channel, hostToken, hostDeviceId)) == null) {
            "Bingo session channel already registered."
        }
        roomByCode[roomCode] = channel
    }

    fun registerPlayer(roomCode: String, playerId: String, playerToken: String, deviceId: String) {
        require(deviceId.isNotBlank()) { "A Hearth device UUID is required." }
        val channel = roomByCode[roomCode] ?: throw IllegalArgumentException("Session not registered.")
        val room = rooms[channel] ?: throw IllegalArgumentException("Session not registered.")
        authority.playerSnapshot(roomCode, playerId, playerToken)
        synchronized(room) {
            val existing = room.playersByDevice[deviceId]
            require(existing == null || existing.playerId == playerId) {
                "This device is already bound to another player."
            }
            require(room.playersByDevice.entries.none { it.key != deviceId && it.value.playerId == playerId }) {
                "This player is already bound to another device."
            }
            room.playersByDevice[deviceId] = PlayerBinding(playerId, playerToken)
        }
    }

    fun accept(channel: String, message: JSONObject, senderUuid: String?) {
        worker.execute {
            val room = rooms[channel] ?: return@execute
            try { handleCommand(room, message, senderUuid) } catch (_: Exception) {
                // Reject malformed/unauthorized messages without disclosing credential details.
            }
        }
    }

    private fun handleCommand(room: Room, envelope: JSONObject, senderUuid: String?) {
        if (senderUuid.isNullOrBlank()) return
        if (envelope.optString("kind") != "command" ||
            envelope.optInt("version") != PROTOCOL_VERSION ||
            envelope.optString("gameId") != GAME_ID ||
            envelope.optString("sessionId") != room.sessionId ||
            envelope.optString("eventId").isBlank()
        ) return
        val payload = envelope.optJSONObject("payload") ?: return
        val commandId = payload.optString("commandId")
        val action = payload.optString("action")
        val role = payload.optString("actorRole")
        if (!commandId.matches(Regex("[A-Za-z0-9._:-]{1,128}"))) return
        val dedupeKey = "$senderUuid:$commandId"

        synchronized(room) {
            if (room.processedCommands.containsKey(dedupeKey)) return
            val authToken = when (role) {
                "host" -> {
                    if (senderUuid != room.hostDeviceId) return
                    room.hostToken
                }
                "player" -> {
                    val playerId = payload.optString("playerId")
                    val binding = room.playersByDevice[senderUuid] ?: return
                    if (binding.playerId != playerId) return
                    binding.token
                }
                else -> return
            }
            val suppliedAuth = payload.optString("auth")
            val expectedAuth = signCommand(authToken, room.sessionId, envelope.optString("eventId"), payload)
            if (!constantTimeEquals(expectedAuth, suppliedAuth)) return

            when (role) {
                "host" -> when (action) {
                    "start" -> authority.startGame(room.roomCode, room.hostToken)
                    "draw" -> authority.drawNextNumber(room.roomCode, room.hostToken)
                    "pause" -> authority.pauseGame(room.roomCode, room.hostToken)
                    "resume" -> authority.resumeGame(room.roomCode, room.hostToken)
                    else -> return
                }
                "player" -> {
                    val playerId = payload.optString("playerId")
                    val binding = room.playersByDevice[senderUuid] ?: return
                    when (action) {
                        "ready" -> authority.setPlayerReady(room.roomCode, playerId, binding.token, payload.optBoolean("ready", false))
                        "mark" -> authority.markNumber(room.roomCode, playerId, binding.token,
                            payload.optInt("number", -1), payload.optBoolean("marked", true))
                        else -> return
                    }
                }
            }
            room.processedCommands[dedupeKey] = room.sequence + 1
            while (room.processedCommands.size > MAX_DEDUPE_ENTRIES) {
                val iterator = room.processedCommands.entries.iterator()
                if (iterator.hasNext()) { iterator.next(); iterator.remove() } else break
            }
            publishPublicState(room, action, commandId)
        }
    }

    data class SequencedSnapshot(
        val sequence: Long,
        val snapshot: family.bingo.host.session.PlayerSessionSnapshot,
    )

    /** Waits for queued room work, then captures state and sequence under the room lock. */
    fun snapshotAtCurrentSequence(
        roomCode: String,
        snapshotFactory: () -> family.bingo.host.session.PlayerSessionSnapshot,
    ): SequencedSnapshot {
        val channel = roomByCode[roomCode] ?: throw IllegalArgumentException("Session not registered.")
        val barrier = CompletableFuture<SequencedSnapshot>()
        worker.execute {
            val room = rooms[channel]
            if (room == null) {
                barrier.completeExceptionally(IllegalArgumentException("Session not registered."))
            } else {
                try {
                    synchronized(room) { barrier.complete(SequencedSnapshot(room.sequence, snapshotFactory())) }
                } catch (error: Exception) {
                    barrier.completeExceptionally(error)
                }
            }
        }
        return barrier.get(5, TimeUnit.SECONDS)
    }

    /**
     * Returns public events newer than the supplied cursor. A reset is required
     * when the caller has fallen behind the bounded in-memory event window.
     * Work is serialized with command handling and snapshot capture.
     */
    fun eventsAfter(roomCode: String, afterSequence: Long): JSONObject {
        require(afterSequence >= 0) { "Event cursor cannot be negative." }
        val channel = roomByCode[roomCode] ?: throw IllegalArgumentException("Session not registered.")
        val result = CompletableFuture<JSONObject>()
        worker.execute {
            val room = rooms[channel]
            if (room == null) {
                result.completeExceptionally(IllegalArgumentException("Session not registered."))
            } else {
                synchronized(room) {
                    val earliest = room.recentEvents.firstOrNull()
                        ?.optJSONObject("payload")?.optLong("sequence", room.sequence + 1)
                        ?: (room.sequence + 1)
                    val reset = afterSequence < earliest - 1
                    val events = JSONArray()
                    if (!reset) {
                        room.recentEvents.forEach { event ->
                            val sequence = event.optJSONObject("payload")?.optLong("sequence", 0) ?: 0
                            if (sequence > afterSequence) events.put(JSONObject(event.toString()))
                        }
                    }
                    result.complete(JSONObject()
                        .put("resetRequired", reset)
                        .put("latestSequence", room.sequence)
                        .put("events", events))
                }
            }
        }
        return result.get(5, TimeUnit.SECONDS)
    }

    fun publishCurrentState(roomCode: String, action: String, commandId: String = UUID.randomUUID().toString()) {
        worker.execute {
            val channel = roomByCode[roomCode] ?: return@execute
            val room = rooms[channel] ?: return@execute
            synchronized(room) { publishPublicState(room, action, commandId) }
        }
    }

    private fun publishPublicState(room: Room, action: String, commandId: String) {
        val snapshot = authority.hostSnapshot(room.roomCode, room.hostToken)
        room.sequence += 1
        val players = JSONArray()
        snapshot.players.forEach { player -> players.put(JSONObject()
            .put("id", player.id).put("name", player.name).put("ready", player.ready).put("connected", player.connected)) }
        val called = JSONArray()
        snapshot.calledNumbers.forEach { called.put(it) }
        val winners = JSONArray()
        snapshot.winnerIds.forEach { winners.put(it) }
        val publicState = JSONObject()
            .put("roomCode", snapshot.roomCode)
            .put("phase", snapshot.phase.name)
            .put("hostParticipation", snapshot.hostParticipation.name)
            .put("players", players)
            .put("calledNumbers", called)
            .put("remainingCount", snapshot.remainingCount)
            .put("winnerIds", winners)
            .put("highlightCalledNumbers", snapshot.highlightCalledNumbers)
            .put("calledNumbersDisplay", snapshot.calledNumbersDisplay)
            .put("allowMultipleWinners", snapshot.allowMultipleWinners)
            .put("winningStage", snapshot.winningStage.name)
            .put("winningRuleset", snapshot.winningRuleset)
            .put("playerBoardMode", snapshot.playerBoardMode)
            .put("rematchVotes", JSONObject(snapshot.rematchVotes))
            .put("pendingClaim", snapshot.pendingClaim?.let { claim ->
                JSONObject().put("playerId", claim.playerId)
                    .put("winType", claim.winType.name)
                    .put("ticketId", claim.ticketId ?: JSONObject.NULL)
                    .put("rowIndices", JSONArray(claim.rowIndices))
                    .put("valid", claim.valid)
                    .put("validationMessage", claim.validationMessage ?: JSONObject.NULL)
            } ?: JSONObject.NULL)
        val event = JSONObject()
            .put("kind", "event")
            .put("version", PROTOCOL_VERSION)
            .put("gameId", GAME_ID)
            .put("sessionId", room.sessionId)
            .put("eventId", UUID.randomUUID().toString())
            .put("payload", JSONObject()
                .put("sequence", room.sequence)
                .put("commandId", commandId)
                .put("eventType", action)
                .put("publicState", publicState))
        room.recentEvents.addLast(JSONObject(event.toString()))
        while (room.recentEvents.size > MAX_RECENT_EVENTS) room.recentEvents.removeFirst()
        publishFrame(room.channel, event)
    }

    private fun constantTimeEquals(expected: String, actual: String): Boolean =
        MessageDigest.isEqual(expected.toByteArray(Charsets.UTF_8), actual.toByteArray(Charsets.UTF_8))

    fun unregisterSession(roomCode: String) {
        val channel = roomByCode.remove(roomCode) ?: return
        rooms.remove(channel)
    }

    fun close() {
        worker.shutdownNow()
        rooms.clear()
        roomByCode.clear()
    }

    companion object {
        const val GAME_ID = "bingo-family"
        const val PROTOCOL_VERSION = 1
        private const val MAX_DEDUPE_ENTRIES = 512
        private const val MAX_RECENT_EVENTS = 256

        /** HMAC-SHA256 signature for a command. The bearer token itself is never sent on the shared channel. */
        fun signCommand(token: String, sessionId: String, eventId: String, payload: JSONObject): String {
            val action = payload.optString("action")
            val canonical = JSONArray()
                .put(sessionId)
                .put(eventId)
                .put(payload.optString("commandId"))
                .put(payload.optString("actorRole"))
                .put(payload.optString("playerId"))
                .put(action)
                .put(if (action == "ready") payload.optBoolean("ready", false) else JSONObject.NULL)
                .put(if (action == "mark") payload.optInt("number", -1) else JSONObject.NULL)
                .put(if (action == "mark") payload.optBoolean("marked", true) else JSONObject.NULL)
                .toString()
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(token.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            return mac.doFinal(canonical.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
    }
}

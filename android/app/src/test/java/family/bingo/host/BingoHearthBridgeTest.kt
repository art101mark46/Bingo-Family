package family.bingo.host

import family.bingo.host.session.BingoSessionAuthority
import family.bingo.host.session.HostParticipation
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class BingoHearthBridgeTest {
    @Test fun authenticatesDeviceRolePublishesSequencedPublicEventsAndDeduplicatesCommands() {
        val authority = BingoSessionAuthority()
        val host = authority.createSession("Caller", HostParticipation.HOST_ONLY)
        val first = authority.joinSession(host.roomCode, "First")
        val second = authority.joinSession(host.roomCode, "Second")
        val published = CopyOnWriteArrayList<JSONObject>()
        val fourEvents = CountDownLatch(4)
        val channel = "bf1.${host.sessionId}"
        val bridge = BingoHearthBridge(authority) { actualChannel, message ->
            assertEquals(channel, actualChannel)
            published.add(message)
            fourEvents.countDown()
            CompletableFuture.completedFuture("test-timetoken")
        }
        bridge.registerSession(host.roomCode, host.sessionId, host.hostToken, "host-device")
        bridge.registerPlayer(host.roomCode, first.playerId, first.playerToken, "first-device")
        bridge.registerPlayer(host.roomCode, second.playerId, second.playerToken, "second-device")

        try {
            bridge.accept(channel, signedWrap(host.sessionId, command(host.sessionId, "ready-first", "player", first.playerId, "ready")
                .put("ready", true), first.playerToken), "first-device")
            bridge.accept(channel, signedWrap(host.sessionId, command(host.sessionId, "ready-second", "player", second.playerId, "ready")
                .put("ready", true), second.playerToken), "second-device")
            bridge.accept(channel, signedWrap(host.sessionId, command(host.sessionId, "start-1", "host", null, "start"), host.hostToken), "host-device")
            bridge.accept(channel, signedWrap(host.sessionId, command(host.sessionId, "draw-1", "host", null, "draw"), host.hostToken), "host-device")
            assertTrue("Expected four published state events", fourEvents.await(3, TimeUnit.SECONDS))

            val draw = signedWrap(host.sessionId, command(host.sessionId, "draw-1", "host", null, "draw"), host.hostToken)
            bridge.accept(channel, draw, "host-device")
            Thread.sleep(150)
            assertEquals("A repeated command must not draw twice or publish twice", 4, published.size)
            assertEquals(listOf(1, 2, 3, 4), published.map { it.getJSONObject("payload").getInt("sequence") })
            published.forEach { event ->
                assertFalse("Shared Hearth events must never contain private tickets",
                    event.getJSONObject("payload").getJSONObject("publicState").has("yourTicket"))
            }
            assertEquals(1, authority.hostSnapshot(host.roomCode, host.hostToken).calledNumbers.size)
        } finally {
            bridge.close()
        }
    }

    @Test fun rejectsCommandsFromUnboundOrMismatchedDevices() {
        val authority = BingoSessionAuthority()
        val host = authority.createSession("Caller", HostParticipation.HOST_ONLY)
        val player = authority.joinSession(host.roomCode, "Player")
        val published = CopyOnWriteArrayList<JSONObject>()
        val channel = "bf1.${host.sessionId}"
        val bridge = BingoHearthBridge(authority) { _, message ->
            published.add(message)
            CompletableFuture.completedFuture("test")
        }
        bridge.registerSession(host.roomCode, host.sessionId, host.hostToken, "host-device")
        bridge.registerPlayer(host.roomCode, player.playerId, player.playerToken, "player-device")
        try {
            bridge.accept(channel, signedWrap(host.sessionId, command(host.sessionId, "bad-host", "host", null, "start"), host.hostToken), "attacker")
            bridge.accept(channel, signedWrap(host.sessionId, command(host.sessionId, "bad-player", "player", player.playerId, "ready")
                .put("ready", true), player.playerToken), "other-device")
            Thread.sleep(200)
            assertTrue(published.isEmpty())
            assertFalse(authority.playerSnapshot(host.roomCode, player.playerId, player.playerToken).players.first().ready)
        } finally {
            bridge.close()
        }
    }

    @Test fun snapshotBarrierReturnsSequenceMatchingPrivatePlayerState() {
        val authority = BingoSessionAuthority()
        val host = authority.createSession("Caller", HostParticipation.HOST_ONLY)
        val player = authority.joinSession(host.roomCode, "Player")
        val published = CountDownLatch(1)
        val bridge = BingoHearthBridge(authority) { _, _ ->
            published.countDown()
            CompletableFuture.completedFuture("snapshot-test")
        }
        bridge.registerSession(host.roomCode, host.sessionId, host.hostToken, "host-device")
        try {
            bridge.publishCurrentState(host.roomCode, "player-joined")
            val result = bridge.snapshotAtCurrentSequence(host.roomCode) {
                authority.playerSnapshot(host.roomCode, player.playerId, player.playerToken)
            }
            assertTrue("Snapshot barrier should drain earlier queued publication", published.await(3, TimeUnit.SECONDS))
            assertEquals(1L, result.sequence)
            assertEquals(player.playerId, result.snapshot.yourPlayerId)
            assertTrue(result.snapshot.yourTicket != null)
            assertTrue(result.snapshot.yourMarkedNumbers.isEmpty())
        } finally {
            bridge.close()
        }
    }

    @Test fun eventHistoryReturnsContiguousUpdatesAndRequestsSnapshotWhenCursorExpires() {
        val authority = BingoSessionAuthority()
        val host = authority.createSession("Caller", HostParticipation.HOST_ONLY)
        val bridge = BingoHearthBridge(authority) { _, _ ->
            CompletableFuture.completedFuture("history-test")
        }
        bridge.registerSession(host.roomCode, host.sessionId, host.hostToken, "host-device")
        try {
            repeat(3) { bridge.publishCurrentState(host.roomCode, "test-$it") }
            val recent = bridge.eventsAfter(host.roomCode, 1)
            assertFalse(recent.getBoolean("resetRequired"))
            assertEquals(3L, recent.getLong("latestSequence"))
            val events = recent.getJSONArray("events")
            assertEquals(2, events.length())
            assertEquals(2L, events.getJSONObject(0).getJSONObject("payload").getLong("sequence"))
            assertEquals(3L, events.getJSONObject(1).getJSONObject("payload").getLong("sequence"))

            repeat(260) { bridge.publishCurrentState(host.roomCode, "overflow-$it") }
            val expired = bridge.eventsAfter(host.roomCode, 1)
            assertTrue("A cursor older than retained history must force snapshot recovery",
                expired.getBoolean("resetRequired"))
            assertEquals(263L, expired.getLong("latestSequence"))
            assertEquals(0, expired.getJSONArray("events").length())
        } finally {
            bridge.close()
        }
    }

    private fun command(sessionId: String, id: String, role: String, playerId: String?, action: String): JSONObject {
        val payload = JSONObject().put("commandId", id).put("actorRole", role).put("action", action)
        playerId?.let { payload.put("playerId", it) }
        return payload
    }

    private fun signedWrap(sessionId: String, payload: JSONObject, token: String): JSONObject {
        val eventId = UUID.randomUUID().toString()
        payload.put("auth", BingoHearthBridge.signCommand(token, sessionId, eventId, payload))
        return JSONObject()
            .put("kind", "command")
            .put("version", BingoHearthBridge.PROTOCOL_VERSION)
            .put("gameId", BingoHearthBridge.GAME_ID)
            .put("sessionId", sessionId)
            .put("eventId", eventId)
            .put("payload", payload)
    }
}

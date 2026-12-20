package family.bingo.host

import family.bingo.host.game.GamePhase
import family.bingo.host.session.BingoSessionAuthority
import family.bingo.host.session.HostParticipation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

class AutomaticCallerControllerTest {
    @Test fun automaticallyCallsNumbersAndPublishesEachState() {
        val authority = readyPlayingAuthority()
        val credentials = createPlayingRoom(authority)
        val published = CopyOnWriteArrayList<String>()
        val caller = AutomaticCallerController(authority, { room, reason -> published.add("$room:$reason") })
        try {
            caller.start(credentials.first, credentials.second, 1_000)
            await { authority.hostSnapshot(credentials.first, credentials.second).calledNumbers.size == 1 }
            assertEquals(listOf("${credentials.first}:automatic-draw"), published.toList())
        } finally {
            caller.close()
        }
    }

    @Test fun pausedGameDoesNotDrawAndResumesOnHostResume() {
        val authority = BingoSessionAuthority()
        val credentials = createPlayingRoom(authority)
        authority.pauseGame(credentials.first, credentials.second)
        val caller = AutomaticCallerController(authority, { _, _ -> })
        try {
            // Start requires PLAYING; start before pause to exercise pause-aware ticks.
            authority.resumeGame(credentials.first, credentials.second)
            caller.start(credentials.first, credentials.second, 1_000)
            authority.pauseGame(credentials.first, credentials.second)
            Thread.sleep(1_200)
            assertEquals(0, authority.hostSnapshot(credentials.first, credentials.second).calledNumbers.size)
            authority.resumeGame(credentials.first, credentials.second)
            await { authority.hostSnapshot(credentials.first, credentials.second).calledNumbers.size == 1 }
        } finally {
            caller.close()
        }
    }

    @Test fun rejectsInvalidIntervalsAndStopsExplicitly() {
        val authority = BingoSessionAuthority()
        val credentials = createPlayingRoom(authority)
        val caller = AutomaticCallerController(authority, { _, _ -> })
        try {
            try {
                caller.start(credentials.first, credentials.second, 100)
                throw AssertionError("Expected invalid interval to be rejected")
            } catch (_: IllegalArgumentException) { }
            caller.start(credentials.first, credentials.second, 60_000)
            assertTrue(caller.isRunning())
            caller.stop(credentials.first)
            assertFalse(caller.isRunning())
        } finally {
            caller.close()
        }
    }

    private fun readyPlayingAuthority(): BingoSessionAuthority = BingoSessionAuthority()

    private fun createPlayingRoom(authority: BingoSessionAuthority): Pair<String, String> {
        val host = authority.createSession("Host", HostParticipation.HOST_ONLY)
        val player = authority.joinSession(host.roomCode, "Player")
        authority.setPlayerReady(host.roomCode, player.playerId, player.playerToken, true)
        // HOST_ONLY has no host player; one guest is the only player, which is enough
        // for a valid game only when a second guest is added.
        val second = authority.joinSession(host.roomCode, "Player 2")
        authority.setPlayerReady(host.roomCode, second.playerId, second.playerToken, true)
        authority.startGame(host.roomCode, host.hostToken)
        assertEquals(GamePhase.PLAYING, authority.hostSnapshot(host.roomCode, host.hostToken).phase)
        return host.roomCode to host.hostToken
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4)
        while (!condition()) {
            if (System.nanoTime() >= deadline) throw AssertionError("Timed out waiting for automatic call.")
            Thread.sleep(20)
        }
    }
}

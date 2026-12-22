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
        val authority = BingoSessionAuthority()
        val credentials = createPlayingRoom(authority)
        val published = CopyOnWriteArrayList<String>()
        val caller = AutomaticCallerController(authority, { room, reason -> published.add("$room:$reason") })
        try {
            caller.start(credentials.first, credentials.second, 1_000)
            await { authority.hostSnapshot(credentials.first, credentials.second).calledNumbers.size == 1 && published.size == 1 }
            assertEquals(listOf("${credentials.first}:automatic-draw"), published.toList())
        } finally {
            caller.close()
        }
    }

    @Test fun waitsForEveryPlayerToDisplayTheirCardsBeforeFirstAutomaticNumber() {
        val authority = BingoSessionAuthority()
        val host = authority.createSession("Host", HostParticipation.HOST_ONLY)
        val first = authority.joinSession(host.roomCode, "Player")
        val second = authority.joinSession(host.roomCode, "Player 2")
        listOf(first, second).forEach { authority.setPlayerReady(host.roomCode, it.playerId, it.playerToken, true) }
        authority.startGame(host.roomCode, host.hostToken)
        val published = CopyOnWriteArrayList<String>()
        val caller = AutomaticCallerController(authority, { room, reason -> published.add("$room:$reason") },
            canCall = authority::allPlayerCardsVisible)
        try {
            caller.start(host.roomCode, host.hostToken, 1_000)
            Thread.sleep(1_200)
            assertEquals(0, authority.hostSnapshot(host.roomCode, host.hostToken).calledNumbers.size)
            assertTrue(published.isEmpty())
            authority.acknowledgeCardsVisible(host.roomCode, first.playerId, first.playerToken)
            Thread.sleep(1_100)
            assertEquals(0, authority.hostSnapshot(host.roomCode, host.hostToken).calledNumbers.size)
            authority.acknowledgeCardsVisible(host.roomCode, second.playerId, second.playerToken)
            await { authority.hostSnapshot(host.roomCode, host.hostToken).calledNumbers.size == 1 }
            assertEquals(listOf("${host.roomCode}:automatic-draw"), published.toList())
        } finally { caller.close() }
    }

    @Test fun stopsAutomaticCallingWhenPlayerCardsNeverBecomeVisible() {
        val authority = BingoSessionAuthority()
        val credentials = createPlayingRoom(authority)
        val statuses = CopyOnWriteArrayList<String>()
        val caller = AutomaticCallerController(
            authority,
            { _, _ -> },
            onStatus = { statuses.add(it) },
            canCall = { false },
            cardReadyTimeoutMs = 1_000,
        )
        try {
            caller.start(credentials.first, credentials.second, 1_000)
            await { !caller.isRunning() }
            assertTrue(statuses.any { it.contains("did not display their bingo cards") })
            assertTrue(caller.status(credentials.first).contains("did not display their bingo cards"))
            assertEquals(0, authority.hostSnapshot(credentials.first, credentials.second).calledNumbers.size)
        } finally {
            caller.close()
        }
    }

    @Test fun pausedGameDoesNotDrawAndResumesOnHostResume() {
        val authority = BingoSessionAuthority()
        val credentials = createPlayingRoom(authority)
        val caller = AutomaticCallerController(authority, { _, _ -> })
        try {
            // Start before pause to exercise pause-aware ticks.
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

    private fun createPlayingRoom(authority: BingoSessionAuthority): Pair<String, String> {
        val host = authority.createSession("Host", HostParticipation.HOST_ONLY)
        // Admit both players before starting; readiness no longer closes admission.
        val player = authority.joinSession(host.roomCode, "Player")
        val second = authority.joinSession(host.roomCode, "Player 2")
        authority.setPlayerReady(host.roomCode, player.playerId, player.playerToken, true)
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

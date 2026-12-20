package family.bingo.host.session

import family.bingo.host.game.GamePhase
import org.junit.Assert.*
import org.junit.Test

class BingoSessionAuthorityTest {
    @Test fun hostOnlyModeDoesNotCreateAPlayerOrTicket() {
        val authority = BingoSessionAuthority()
        val host = authority.createSession("Caller", HostParticipation.HOST_ONLY)
        val snapshot = authority.snapshot(host.roomCode)

        assertNull(host.playerId)
        assertNull(host.playerToken)
        assertTrue(snapshot.players.isEmpty())
        assertNull(snapshot.yourTicket)
        assertEquals(HostParticipation.HOST_ONLY, snapshot.hostParticipation)
    }

    @Test fun hostAndPlayerModeCreatesDistinctHostAndPlayerCredentials() {
        val authority = BingoSessionAuthority()
        val host = authority.createSession("Caller", HostParticipation.HOST_AND_PLAYER)
        val snapshot = authority.snapshot(host.roomCode, host.playerId)

        assertNotNull(host.playerId)
        assertNotEquals(host.hostId, host.playerId)
        assertNotNull(host.playerToken)
        assertEquals(1, snapshot.players.size)
        assertEquals(host.playerId, snapshot.yourPlayerId)
        assertNotNull(snapshot.yourTicket)
    }

    @Test fun hostPlayerCanPlayAlongsideAnotherPlayer() {
        val authority = BingoSessionAuthority()
        val host = authority.createSession("Caller", HostParticipation.HOST_AND_PLAYER)
        val guest = authority.joinSession(host.roomCode, "Guest")
        authority.setPlayerReady(host.roomCode, host.playerId!!, host.playerToken!!, true)
        authority.setPlayerReady(guest.roomCode, guest.playerId, guest.playerToken, true)
        authority.startGame(host.roomCode, host.hostToken)

        assertEquals(GamePhase.PLAYING, authority.snapshot(host.roomCode).phase)
        val hostTicketNumbers = authority.snapshot(host.roomCode, host.playerId).yourTicket!!
            .rows.flatten().filterNotNull().toSet()
        var called = authority.drawNextNumber(host.roomCode, host.hostToken)
        while (called !in hostTicketNumbers) {
            called = authority.drawNextNumber(host.roomCode, host.hostToken)
        }
        assertTrue(called in 1..90)
        authority.markNumber(host.roomCode, host.playerId, host.playerToken, called, true)
    }

    @Test fun lobbyRemainsOpenWhenAnEarlyPlayerMarksReady() {
        val authority = BingoSessionAuthority()
        val host = authority.createSession("Caller", HostParticipation.HOST_ONLY)
        val first = authority.joinSession(host.roomCode, "First")
        authority.setPlayerReady(host.roomCode, first.playerId, first.playerToken, true)

        // A later guest must still be able to join after the first guest is ready.
        val second = authority.joinSession(host.roomCode, "Second")
        authority.setPlayerReady(host.roomCode, second.playerId, second.playerToken, true)
        authority.startGame(host.roomCode, host.hostToken)

        assertEquals(GamePhase.PLAYING, authority.hostSnapshot(host.roomCode, host.hostToken).phase)
    }

    @Test fun hostOnlyDoesNotCountTowardMinimumPlayerCount() {
        val authority = BingoSessionAuthority()
        val host = authority.createSession("Caller", HostParticipation.HOST_ONLY)
        val guest = authority.joinSession(host.roomCode, "Guest")
        authority.setPlayerReady(guest.roomCode, guest.playerId, guest.playerToken, true)

        val error = runCatching { authority.startGame(host.roomCode, host.hostToken) }.exceptionOrNull()
        assertNotNull(error)
        assertTrue(error!!.message!!.contains("two players"))
    }

    @Test fun hostAndPlayerModeStillRequiresTwoReadyPlayers() {
        val authority = BingoSessionAuthority()
        val host = authority.createSession("Caller", HostParticipation.HOST_AND_PLAYER)
        authority.setPlayerReady(host.roomCode, host.playerId!!, host.playerToken!!, true)

        val error = runCatching { authority.startGame(host.roomCode, host.hostToken) }.exceptionOrNull()
        assertNotNull(error)
        assertTrue(error!!.message!!.contains("two players"))
    }

    @Test fun playerCannotSeeAnotherPlayersTicket() {
        val authority = BingoSessionAuthority()
        val host = authority.createSession("Caller", HostParticipation.HOST_ONLY)
        val first = authority.joinSession(host.roomCode, "First")
        val second = authority.joinSession(host.roomCode, "Second")

        assertNotNull(authority.snapshot(host.roomCode, first.playerId).yourTicket)
        assertNull(authority.snapshot(host.roomCode).yourTicket)
        assertNotEquals(
            authority.snapshot(host.roomCode, first.playerId).yourTicket,
            authority.snapshot(host.roomCode, second.playerId).yourTicket,
        )
    }

    @Test fun playerSnapshotIncludesOnlyThatPlayersMarks() {
        val authority = BingoSessionAuthority()
        val host = authority.createSession("Caller", HostParticipation.HOST_AND_PLAYER)
        val guest = authority.joinSession(host.roomCode, "Guest")
        authority.setPlayerReady(host.roomCode, host.playerId!!, host.playerToken!!, true)
        authority.setPlayerReady(guest.roomCode, guest.playerId, guest.playerToken, true)
        authority.startGame(host.roomCode, host.hostToken)

        val hostNumbers = authority.playerSnapshot(host.roomCode, host.playerId, host.playerToken)
            .yourTicket!!.rows.flatten().filterNotNull().toSet()
        var called = authority.drawNextNumber(host.roomCode, host.hostToken)
        while (called !in hostNumbers) called = authority.drawNextNumber(host.roomCode, host.hostToken)
        authority.markNumber(host.roomCode, host.playerId, host.playerToken, called, true)

        assertEquals(setOf(called), authority.playerSnapshot(host.roomCode, host.playerId, host.playerToken).yourMarkedNumbers)
        assertTrue(authority.playerSnapshot(guest.roomCode, guest.playerId, guest.playerToken).yourMarkedNumbers.isEmpty())
    }

    @Test fun hostSnapshotRequiresValidHostToken() {
        val authority = BingoSessionAuthority()
        val host = authority.createSession("Caller", HostParticipation.HOST_ONLY)
        assertEquals(host.roomCode, authority.hostSnapshot(host.roomCode, host.hostToken).roomCode)
        assertThrows(IllegalStateException::class.java) {
            authority.hostSnapshot(host.roomCode, "invalid-token")
        }
    }

    @Test fun playerSnapshotRequiresValidTokenAndReturnsOnlyThatPlayersTicket() {
        val authority = BingoSessionAuthority()
        val host = authority.createSession("Caller", HostParticipation.HOST_ONLY)
        val first = authority.joinSession(host.roomCode, "First")
        val second = authority.joinSession(host.roomCode, "Second")

        val firstSnapshot = authority.playerSnapshot(first.roomCode, first.playerId, first.playerToken)
        assertEquals(first.playerId, firstSnapshot.yourPlayerId)
        assertNotNull(firstSnapshot.yourTicket)
        assertThrows(IllegalStateException::class.java) {
            authority.playerSnapshot(first.roomCode, first.playerId, "invalid-token")
        }
        assertNotEquals(
            firstSnapshot.yourTicket,
            authority.playerSnapshot(second.roomCode, second.playerId, second.playerToken).yourTicket,
        )
    }

    @Test fun invalidHostAndPlayerTokensAreRejected() {
        val authority = BingoSessionAuthority()
        val host = authority.createSession("Caller", HostParticipation.HOST_ONLY)
        val guest = authority.joinSession(host.roomCode, "Guest")

        assertThrows(IllegalStateException::class.java) {
            authority.drawNextNumber(host.roomCode, "wrong-token")
        }
        assertThrows(IllegalStateException::class.java) {
            authority.setPlayerReady(host.roomCode, guest.playerId, "wrong-token", true)
        }
    }
}

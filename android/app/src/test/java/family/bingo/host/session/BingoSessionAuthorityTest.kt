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

    @Test fun rematchKeepsOnlyPlayersWhoOptedInAndCreatesFreshTickets() {
        val authority = BingoSessionAuthority()
        val host = authority.createSession("Caller", HostParticipation.HOST_ONLY)
        val first = authority.joinSession(host.roomCode, "First", cardCount = 2)
        val second = authority.joinSession(host.roomCode, "Second")
        val leaving = authority.joinSession(host.roomCode, "Leaving")
        listOf(first, second, leaving).forEach {
            authority.setPlayerReady(host.roomCode, it.playerId, it.playerToken, true)
        }
        authority.startGame(host.roomCode, host.hostToken)
        val original = authority.playerSnapshot(host.roomCode, first.playerId, first.playerToken).yourTickets
        repeat(90) { authority.drawNextNumber(host.roomCode, host.hostToken) }
        authority.submitClaim(host.roomCode, first.playerId, first.playerToken,
            family.bingo.host.game.WinType.LINE,
            original.first().id, listOf(0))
        authority.resolveClaim(host.roomCode, host.hostToken, true)
        // Complete the remaining winning stages.
        authority.submitClaim(host.roomCode, first.playerId, first.playerToken,
            family.bingo.host.game.WinType.TWO_LINES, original.first().id, listOf(0, 1))
        authority.resolveClaim(host.roomCode, host.hostToken, true)
        authority.submitClaim(host.roomCode, first.playerId, first.playerToken,
            family.bingo.host.game.WinType.FULL_HOUSE, original.first().id)
        authority.resolveClaim(host.roomCode, host.hostToken, true)

        authority.voteRematch(host.roomCode, first.playerId, first.playerToken, true)
        authority.voteRematch(host.roomCode, second.playerId, second.playerToken, true)
        authority.voteRematch(host.roomCode, leaving.playerId, leaving.playerToken, false)
        authority.startRematch(host.roomCode, host.hostToken)

        val next = authority.hostSnapshot(host.roomCode, host.hostToken)
        assertEquals(GamePhase.LOBBY, next.phase)
        assertEquals(setOf(first.playerId, second.playerId), next.players.map { it.id }.toSet())
        assertEquals(2, authority.playerSnapshot(host.roomCode, first.playerId, first.playerToken).yourTickets.size)
        assertNotEquals(original, authority.playerSnapshot(host.roomCode, first.playerId, first.playerToken).yourTickets)
        assertThrows(IllegalArgumentException::class.java) {
            authority.playerSnapshot(host.roomCode, leaving.playerId, leaving.playerToken)
        }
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

    @Test fun playerCanReceiveSeveralUniqueCardsAndMarkThemIndependently() {
        val authority = BingoSessionAuthority()
        val host = authority.createSession("Caller", HostParticipation.HOST_ONLY)
        val player = authority.joinSession(host.roomCode, "Player", cardCount = 3)
        val second = authority.joinSession(host.roomCode, "Second")
        authority.setPlayerReady(host.roomCode, player.playerId, player.playerToken, true)
        authority.setPlayerReady(host.roomCode, second.playerId, second.playerToken, true)
        authority.startGame(host.roomCode, host.hostToken)

        val before = authority.playerSnapshot(player.roomCode, player.playerId, player.playerToken)
        assertEquals(3, before.yourTickets.size)
        assertEquals(3, before.yourTickets.map { it.id }.toSet().size)
        assertEquals(3, before.yourTickets.map { it.rows.toString() }.toSet().size)

        val firstTicket = before.yourTickets.first()
        val firstNumbers = firstTicket.rows.flatten().filterNotNull().toSet()
        var called = authority.drawNextNumber(host.roomCode, host.hostToken)
        while (called !in firstNumbers) called = authority.drawNextNumber(host.roomCode, host.hostToken)
        authority.markNumber(player.roomCode, player.playerId, player.playerToken, called, true, firstTicket.id)

        val after = authority.playerSnapshot(player.roomCode, player.playerId, player.playerToken)
        assertTrue(called in after.yourMarkedNumbersByTicket[firstTicket.id].orEmpty())
        assertTrue(after.yourTickets.drop(1).all { after.yourMarkedNumbersByTicket[it.id].orEmpty().isEmpty() })
    }

    @Test fun hostCanConfigureCalledNumberDisplayAndHighlightBeforeStarting() {
        val authority = BingoSessionAuthority()
        val host = authority.createSession("Caller", HostParticipation.HOST_ONLY)
        authority.configureDisplay(host.roomCode, host.hostToken, false, "FULL_GRID")
        val snapshot = authority.hostSnapshot(host.roomCode, host.hostToken)
        assertFalse(snapshot.highlightCalledNumbers)
        assertEquals("FULL_GRID", snapshot.calledNumbersDisplay)
    }

    @Test fun playerCanSubmitWinClaimAndHostCanResolveIt() {
        val authority = BingoSessionAuthority()
        val host = authority.createSession("Caller", HostParticipation.HOST_ONLY, allowMultipleWinners = true)
        val player = authority.joinSession(host.roomCode, "Player")
        val second = authority.joinSession(host.roomCode, "Second")
        authority.setPlayerReady(host.roomCode, player.playerId, player.playerToken, true)
        authority.setPlayerReady(host.roomCode, second.playerId, second.playerToken, true)
        authority.startGame(host.roomCode, host.hostToken)
        repeat(90) { authority.drawNextNumber(host.roomCode, host.hostToken) }
        val ticketId = authority.playerSnapshot(player.roomCode, player.playerId, player.playerToken).yourTicket!!.id
        authority.submitClaim(player.roomCode, player.playerId, player.playerToken,
            family.bingo.host.game.WinType.LINE, ticketId, listOf(0))
        assertEquals(GamePhase.CLAIM_PENDING, authority.hostSnapshot(host.roomCode, host.hostToken).phase)
        authority.resolveClaim(host.roomCode, host.hostToken, true)
        assertEquals(family.bingo.host.game.WinType.TWO_LINES, authority.hostSnapshot(host.roomCode, host.hostToken).winningStage)
        assertEquals(GamePhase.PLAYING, authority.hostSnapshot(host.roomCode, host.hostToken).phase)
    }
}

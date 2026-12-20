package family.bingo.host.game

import org.junit.Assert.*
import org.junit.Test

class BingoEngineTest {
    private val engine = BingoEngine()

    private fun playingState(): Pair<GameState, BingoPlayer> {
        val player = BingoPlayer("p1", "Player One", engine.generateTicket("ticket-1"))
        val game = engine.startGame(engine.setReady(engine.addPlayer(engine.createGame(), player)))
        return game to player
    }

    @Test fun generatedTicketsMatchNinetyBallLayout() {
        repeat(100) {
            val ticket = engine.generateTicket("ticket-$it")
            assertTrue(engine.isValidTicket(ticket))
            assertEquals(5, ticket.rows[0].count { value -> value != null })
            assertEquals(5, ticket.rows[1].count { value -> value != null })
            assertEquals(5, ticket.rows[2].count { value -> value != null })
        }
    }

    @Test fun drawRemovesNumberAndNeverDuplicates() {
        var game = playingState().first
        repeat(90) { game = engine.drawNumber(game, game.remainingNumbers.first()) }
        assertEquals(90, game.calledNumbers.size)
        assertEquals(90, game.calledNumbers.toSet().size)
        assertTrue(game.remainingNumbers.isEmpty())
        assertThrows(IllegalStateException::class.java) { engine.drawNumber(game) }
    }

    @Test fun markingRequiresCalledNumberOnOwnTicket() {
        val (game, player) = playingState()
        val number = player.ticket.rows.flatten().filterNotNull().first()
        assertThrows(IllegalArgumentException::class.java) { engine.markNumber(game, player.id, number, true) }
        val called = engine.drawNumber(game, number)
        val marked = engine.markNumber(called, player.id, number, true)
        assertTrue(marked.players.single().markedNumbers.contains(number))
        assertFalse(engine.markNumber(marked, player.id, number, false).players.single().markedNumbers.contains(number))
    }

    @Test fun pauseAndResumeControlDrawing() {
        val game = playingState().first
        val paused = engine.pauseGame(game)
        assertEquals(GamePhase.PAUSED, paused.phase)
        assertThrows(IllegalStateException::class.java) { engine.drawNumber(paused) }
        assertEquals(GamePhase.PLAYING, engine.resumeGame(paused).phase)
    }

    @Test fun completedTicketCanSubmitAndResolveFullHouseClaim() {
        val (initial, player) = playingState()
        var game = initial
        player.ticket.rows.flatten().filterNotNull().forEach { game = engine.drawNumber(game, it) }
        val claim = engine.submitClaim(game, player.id, WinType.FULL_HOUSE, 1234L)
        assertEquals(GamePhase.CLAIM_PENDING, claim.phase)
        assertEquals(WinType.FULL_HOUSE, claim.pendingClaim?.winType)
        val resolved = engine.resolveClaim(claim, true)
        assertEquals(listOf(player.id), resolved.winnerIds)
        assertEquals(GamePhase.PLAYING, resolved.phase)
    }

    @Test fun singleWinnerGameCompletesAfterAcceptedClaim() {
        val player = BingoPlayer("p1", "Player One", engine.generateTicket("ticket-1"))
        var game = engine.startGame(engine.setReady(engine.addPlayer(engine.createGame(false), player)))
        player.ticket.rows.flatten().filterNotNull().forEach { game = engine.drawNumber(game, it) }
        game = engine.resolveClaim(engine.submitClaim(game, player.id, WinType.FULL_HOUSE, 99L), true)
        assertEquals(GamePhase.COMPLETED, game.phase)
    }
}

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

    @Test fun winningStagesMustBeClaimedInOrderAndFullHouseEndsGame() {
        val (initial, player) = playingState()
        var game = initial
        player.ticket.rows.flatten().filterNotNull().forEach { game = engine.drawNumber(game, it) }

        game = engine.resolveClaim(engine.submitClaim(game, player.id, WinType.LINE, 1L,
            player.ticket.id, listOf(0)), true)
        assertEquals(WinType.TWO_LINES, game.winningStage)
        assertEquals(GamePhase.PLAYING, game.phase)

        game = engine.resolveClaim(engine.submitClaim(game, player.id, WinType.TWO_LINES, 2L,
            player.ticket.id, listOf(0, 1)), true)
        assertEquals(WinType.FULL_HOUSE, game.winningStage)
        assertEquals(GamePhase.PLAYING, game.phase)

        game = engine.resolveClaim(engine.submitClaim(game, player.id, WinType.FULL_HOUSE, 3L,
            player.ticket.id), true)
        assertEquals(GamePhase.COMPLETED, game.phase)
    }

    @Test fun claimsMustIdentifyTheRequiredCompletedRowsOnOneTicket() {
        val (initial, player) = playingState()
        var game = initial
        player.ticket.rows.flatten().filterNotNull().forEach { game = engine.drawNumber(game, it) }
        val noRow = engine.submitClaim(game, player.id, WinType.LINE, 1L, player.ticket.id)
        assertFalse(noRow.pendingClaim!!.valid)
        assertEquals(GamePhase.CLAIM_PENDING, noRow.phase)
        assertThrows(IllegalStateException::class.java) { engine.resolveClaim(noRow, true) }
        assertEquals(GamePhase.PLAYING, engine.resolveClaim(noRow, false).phase)
        val wrongStage = engine.submitClaim(game, player.id, WinType.TWO_LINES, 2L, player.ticket.id, listOf(0))
        assertFalse(wrongStage.pendingClaim!!.valid)
    }

    @Test fun playerCanClaimTwoLinesDirectlyBeforeSingleLineClaim() {
        val (initial, player) = playingState()
        var game = initial
        player.ticket.rows.flatten().filterNotNull().forEach { game = engine.drawNumber(game, it) }
        val claim = engine.submitClaim(game, player.id, WinType.TWO_LINES, 1L, player.ticket.id, listOf(0, 1))
        assertTrue(claim.pendingClaim!!.valid)
        val resolved = engine.resolveClaim(claim, true)
        assertEquals(WinType.FULL_HOUSE, resolved.winningStage)
        assertEquals(GamePhase.PLAYING, resolved.phase)
    }

    @Test fun bingoOnlyRulesetStartsAtFullHouseAndCompletesOnBingo() {
        val player = BingoPlayer("p1", "Player One", engine.generateTicket("ticket-1"))
        var game = engine.startGame(engine.setReady(engine.addPlayer(engine.createGame(winningRuleset = "BINGO_ONLY"), player)))
        assertEquals(WinType.FULL_HOUSE, game.winningStage)
        player.ticket.rows.flatten().filterNotNull().forEach { game = engine.drawNumber(game, it) }
        game = engine.resolveClaim(engine.submitClaim(game, player.id, WinType.FULL_HOUSE, 1L, player.ticket.id), true)
        assertEquals(GamePhase.COMPLETED, game.phase)
    }

    @Test fun singleWinnerGameCompletesAfterAcceptedClaim() {
        val player = BingoPlayer("p1", "Player One", engine.generateTicket("ticket-1"))
        var game = engine.startGame(engine.setReady(engine.addPlayer(engine.createGame(false), player)))
        player.ticket.rows.flatten().filterNotNull().forEach { game = engine.drawNumber(game, it) }
        game = engine.resolveClaim(engine.submitClaim(game, player.id, WinType.LINE, 1L, player.ticket.id, listOf(0)), true)
        game = engine.resolveClaim(engine.submitClaim(game, player.id, WinType.TWO_LINES, 2L, player.ticket.id, listOf(0, 1)), true)
        game = engine.resolveClaim(engine.submitClaim(game, player.id, WinType.FULL_HOUSE, 99L, player.ticket.id), true)
        assertEquals(GamePhase.COMPLETED, game.phase)
    }
}

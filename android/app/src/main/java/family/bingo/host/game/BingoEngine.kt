package family.bingo.host.game

import kotlin.random.Random
import java.util.UUID

/**
 * Native Kotlin implementation of the Bingo Family 90-ball domain rules.
 *
 * This deliberately has no Android dependencies so it can be exercised in local JVM tests.
 * Keep behaviour aligned with packages/bingo-engine/src in the TypeScript workspace.
 */
class BingoEngine(private val random: Random = Random.Default) {
    fun createGame(allowMultipleWinners: Boolean = true, winningRuleset: String = "TRADITIONAL") =
        GameState(allowMultipleWinners = allowMultipleWinners, winningRuleset = winningRuleset, winningStage = if (winningRuleset == "BINGO_ONLY") WinType.FULL_HOUSE else WinType.LINE)

    fun generateTicket(id: String = UUID.randomUUID().toString()): BingoTicket {
        val doubledColumns = (0..8).shuffled(random).take(6).toSet()
        val counts = (0..8).map { if (it in doubledColumns) 2 else 1 }
        val rowCounts = IntArray(3)
        val columnRows = Array(9) { mutableListOf<Int>() }

        fun assign(column: Int): Boolean {
            if (column == 9) return rowCounts.all { it == 5 }
            val needed = counts[column]
            val candidates = (0..2).shuffled(random)
            fun choose(start: Int, selected: List<Int>): Boolean {
                if (selected.size == needed) {
                    selected.forEach { row ->
                        rowCounts[row]++
                        columnRows[column].add(row)
                    }
                    if (assign(column + 1)) return true
                    selected.forEach { row ->
                        rowCounts[row]--
                        columnRows[column].removeAt(columnRows[column].lastIndex)
                    }
                    return false
                }
                for (index in start until candidates.size) {
                    val row = candidates[index]
                    if (rowCounts[row] < 5 && choose(index + 1, selected + row)) return true
                }
                return false
            }
            return choose(0, emptyList())
        }

        check(assign(0)) { "Unable to construct a valid 90-ball ticket." }
        val rows = MutableList(3) { MutableList<Int?>(9) { null } }
        for (column in 0..8) {
            val first = if (column == 0) 1 else column * 10
            val last = if (column == 8) 90 else column * 10 + 9
            val values = (first..last).shuffled(random).take(columnRows[column].size).sorted()
            columnRows[column].sorted().forEachIndexed { index, row ->
                rows[row][column] = values[index]
            }
        }
        return BingoTicket(id, rows).also { require(isValidTicket(it)) }
    }

    fun isValidTicket(ticket: BingoTicket): Boolean {
        if (ticket.id.isBlank() || ticket.rows.size != 3 || ticket.rows.any { it.size != 9 }) return false
        if (ticket.rows.any { row -> row.count { it != null } != 5 }) return false
        val numbers = ticket.rows.flatten().filterNotNull()
        if (numbers.size != 15 || numbers.toSet().size != 15 || numbers.any { it !in 1..90 }) return false
        for (column in 0..8) {
            val values = ticket.rows.mapNotNull { it[column] }
            if (values.isEmpty() || values.size > 2) return false
            if (values != values.sorted()) return false
            if (values.any { columnForNumber(it) != column }) return false
        }
        return true
    }

    fun columnForNumber(number: Int): Int {
        require(number in 1..90) { "Bingo numbers must be integers from 1 to 90." }
        return if (number <= 9) 0 else minOf(8, number / 10)
    }

    fun addPlayer(state: GameState, player: BingoPlayer): GameState {
        check(state.phase == GamePhase.LOBBY) { "Players can only join in the lobby." }
        require(state.players.none { it.id == player.id }) { "That player is already in this game." }
        require(player.tickets.all(::isValidTicket)) { "A player ticket is invalid." }
        require(player.tickets.map { it.id }.toSet().size == player.tickets.size) { "Player ticket IDs must be unique." }
        return state.copy(players = state.players + player.copy(markedNumbers = emptySet(), marksByTicket = emptyMap()))
    }

    fun setReady(state: GameState): GameState {
        check(state.phase == GamePhase.LOBBY || state.phase == GamePhase.READY) {
            "The game cannot be made ready in its current phase."
        }
        check(state.players.isNotEmpty()) { "At least one player is required." }
        return state.copy(phase = GamePhase.READY)
    }

    fun startGame(state: GameState): GameState {
        check(state.phase == GamePhase.READY) { "The game is not ready to start." }
        return state.copy(phase = GamePhase.PLAYING)
    }

    fun drawNumber(state: GameState, number: Int? = null): GameState {
        check(state.phase == GamePhase.PLAYING) { "Numbers can only be called during play." }
        check(state.remainingNumbers.isNotEmpty()) { "All numbers have been called." }
        val selected = number ?: state.remainingNumbers[random.nextInt(state.remainingNumbers.size)]
        require(selected in state.remainingNumbers) { "That number is invalid or has already been called." }
        return state.copy(
            calledNumbers = state.calledNumbers + selected,
            remainingNumbers = state.remainingNumbers - selected,
        )
    }

    fun markNumber(
        state: GameState,
        playerId: String,
        number: Int,
        marked: Boolean,
        ticketId: String? = null,
    ): GameState {
        check(state.phase == GamePhase.PLAYING) { "Tickets can only be marked during play." }
        require(number in 1..90) { "Bingo numbers must be integers from 1 to 90." }
        val player = state.players.find { it.id == playerId } ?: error("Player not found.")
        val ticket = player.tickets.firstOrNull { ticketId == null && it.id == player.ticket.id || it.id == ticketId }
            ?: throw IllegalArgumentException("Ticket not found.")
        require(ticket.rows.any { number in it }) { "That number is not on this ticket." }
        require(!marked || number in state.calledNumbers) { "You can only mark a number after it has been called." }
        val current = player.marksFor(ticket.id)
        val next = if (marked) current + number else current - number
        if (next == current) return state
        val byTicket = player.marksByTicket.toMutableMap().apply { put(ticket.id, next) }
        return state.copy(players = state.players.map {
            if (it.id == playerId) it.copy(
                markedNumbers = if (ticket.id == player.ticket.id) next else it.markedNumbers,
                marksByTicket = byTicket,
            ) else it
        })
    }

    fun pauseGame(state: GameState): GameState {
        check(state.phase == GamePhase.PLAYING) { "Only a running game can be paused." }
        return state.copy(phase = GamePhase.PAUSED)
    }

    fun resumeGame(state: GameState): GameState {
        check(state.phase == GamePhase.PAUSED) { "The game is not paused." }
        return state.copy(phase = GamePhase.PLAYING)
    }

    fun getWinType(ticket: BingoTicket, calledNumbers: List<Int>): WinType? {
        val called = calledNumbers.toSet()
        val completedRows = ticket.rows.count { row -> row.all { it == null || it in called } }
        val allNumbers = ticket.rows.flatten().filterNotNull()
        return when {
            allNumbers.all { it in called } -> WinType.FULL_HOUSE
            completedRows >= 2 -> WinType.TWO_LINES
            completedRows >= 1 -> WinType.LINE
            else -> null
        }
    }

    fun validateClaim(
        state: GameState,
        playerId: String,
        requested: WinType,
        ticketId: String? = null,
        rowIndices: List<Int> = emptyList(),
    ): ClaimValidation {
        val player = state.players.find { it.id == playerId }
            ?: return ClaimValidation(false, null, "Player not found.")
        if (requested == WinType.LINE && state.winningStage != WinType.LINE ||
            requested == WinType.TWO_LINES && state.winningStage == WinType.FULL_HOUSE) {
            return ClaimValidation(false, null, "The next winning condition is ${state.winningStage.name.replace("_", " ")}.")
        }
        val candidates = player.tickets.filter { ticketId == null || it.id == ticketId }
        if (candidates.isEmpty()) return ClaimValidation(false, null, "Ticket not found.")
        candidates.forEach { ticket ->
            val completedRows = ticket.rows.mapIndexedNotNull { index, row ->
                if (row.filterNotNull().all { it in state.calledNumbers }) index else null
            }
            val validPattern = when (requested) {
                WinType.LINE -> rowIndices.size == 1 && rowIndices.distinct().size == 1 &&
                    rowIndices.all { it in completedRows }
                WinType.TWO_LINES -> rowIndices.size == 2 && rowIndices.distinct().size == 2 &&
                    rowIndices.all { it in completedRows }
                WinType.FULL_HOUSE -> ticket.rows.flatten().filterNotNull().all { it in state.calledNumbers }
            }
            if (validPattern) return ClaimValidation(true, requested, ticketId = ticket.id)
        }
        return ClaimValidation(false, null, when (requested) {
            WinType.LINE -> "Select one completed row on this ticket."
            WinType.TWO_LINES -> "Select two completed rows on the same ticket."
            WinType.FULL_HOUSE -> "All 15 numbers on this ticket must have been called."
        })
    }

    fun submitClaim(
        state: GameState,
        playerId: String,
        winType: WinType,
        submittedAt: Long,
        ticketId: String? = null,
        rowIndices: List<Int> = emptyList(),
    ): GameState {
        check(state.phase == GamePhase.PLAYING) { "Claims can only be submitted during play." }
        val validation = validateClaim(state, playerId, winType, ticketId, rowIndices)
        return state.copy(
            phase = GamePhase.CLAIM_PENDING,
            pendingClaim = PendingClaim(playerId, winType, submittedAt, ticketId, rowIndices, validation.valid, validation.reason),
        )
    }

    fun resolveClaim(state: GameState, accepted: Boolean): GameState {
        check(state.phase == GamePhase.CLAIM_PENDING && state.pendingClaim != null) {
            "There is no claim awaiting a decision."
        }
        if (!accepted) return state.copy(phase = GamePhase.PLAYING, pendingClaim = null)
        val claim = state.pendingClaim
        if (accepted) check(claim.valid) { claim.validationMessage ?: "This claim has not been verified." }
        val winner = claim.playerId
        val winners = if (winner in state.winnerIds) state.winnerIds else state.winnerIds + winner
        val nextStage = if (state.winningRuleset == "BINGO_ONLY" || claim.winType == WinType.FULL_HOUSE) null else when (claim.winType) {
            WinType.LINE -> WinType.TWO_LINES
            WinType.TWO_LINES -> WinType.FULL_HOUSE
            WinType.FULL_HOUSE -> null
        }
        return state.copy(
            phase = if (nextStage == null) GamePhase.COMPLETED else GamePhase.PLAYING,
            pendingClaim = null,
            winnerIds = winners,
            winningStage = nextStage ?: WinType.FULL_HOUSE,
        )
    }
}

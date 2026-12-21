package family.bingo.host.game

enum class GamePhase { LOBBY, READY, PLAYING, CLAIM_PENDING, COMPLETED, PAUSED }
enum class WinType { LINE, TWO_LINES, FULL_HOUSE }
enum class CalledNumbersDisplay { ROLLING, RECENT_GRID, FULL_GRID }

data class BingoTicket(val id: String, val rows: List<List<Int?>>)
data class BingoPlayer(
    val id: String,
    val name: String,
    val ticket: BingoTicket,
    val connected: Boolean = false,
    val markedNumbers: Set<Int> = emptySet(),
    val additionalTickets: List<BingoTicket> = emptyList(),
    val marksByTicket: Map<String, Set<Int>> = emptyMap(),
) {
    val tickets: List<BingoTicket> get() = listOf(ticket) + additionalTickets
    fun marksFor(ticketId: String): Set<Int> =
        marksByTicket[ticketId] ?: if (ticket.id == ticketId) markedNumbers else emptySet()
}
data class PendingClaim(
    val playerId: String,
    val winType: WinType,
    val submittedAt: Long,
    val ticketId: String? = null,
    val rowIndices: List<Int> = emptyList(),
    val valid: Boolean = true,
    val validationMessage: String? = null,
)
data class GameState(
    val phase: GamePhase = GamePhase.LOBBY,
    val players: List<BingoPlayer> = emptyList(),
    val calledNumbers: List<Int> = emptyList(),
    val remainingNumbers: List<Int> = (1..90).toList(),
    val pendingClaim: PendingClaim? = null,
    val winnerIds: List<String> = emptyList(),
    val allowMultipleWinners: Boolean = true,
    val winningStage: WinType = WinType.LINE,
    val winningRuleset: String = "TRADITIONAL",
)
data class ClaimValidation(
    val valid: Boolean,
    val winType: WinType?,
    val reason: String? = null,
    val ticketId: String? = null,
)

package family.bingo.host.game

enum class GamePhase { LOBBY, READY, PLAYING, CLAIM_PENDING, COMPLETED, PAUSED }
enum class WinType { LINE, TWO_LINES, FULL_HOUSE }

data class BingoTicket(val id: String, val rows: List<List<Int?>>)
data class BingoPlayer(
    val id: String,
    val name: String,
    val ticket: BingoTicket,
    val connected: Boolean = false,
    val markedNumbers: Set<Int> = emptySet(),
)
data class PendingClaim(val playerId: String, val winType: WinType, val submittedAt: Long)
data class GameState(
    val phase: GamePhase = GamePhase.LOBBY,
    val players: List<BingoPlayer> = emptyList(),
    val calledNumbers: List<Int> = emptyList(),
    val remainingNumbers: List<Int> = (1..90).toList(),
    val pendingClaim: PendingClaim? = null,
    val winnerIds: List<String> = emptyList(),
    val allowMultipleWinners: Boolean = true,
)
data class ClaimValidation(val valid: Boolean, val winType: WinType?, val reason: String? = null)

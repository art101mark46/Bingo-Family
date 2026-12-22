package family.bingo.host.session

import family.bingo.host.game.BingoEngine
import family.bingo.host.game.BingoPlayer
import family.bingo.host.game.BingoTicket
import family.bingo.host.game.GamePhase
import family.bingo.host.game.GameState
import family.bingo.host.game.PendingClaim
import family.bingo.host.game.WinType
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID

enum class HostParticipation { HOST_ONLY, HOST_AND_PLAYER }

data class HostCredentials(
    val roomCode: String,
    val sessionId: String,
    val hostId: String,
    val hostToken: String,
    val participation: HostParticipation,
    val playerId: String?,
    val playerToken: String?,
)

data class PlayerCredentials(
    val roomCode: String,
    val playerId: String,
    val playerToken: String,
)

data class SessionPlayer(
    val id: String,
    val name: String,
    val ready: Boolean,
    val connected: Boolean,
)

data class PlayerSessionSnapshot(
    val roomCode: String,
    val sessionId: String,
    val phase: GamePhase,
    val hostParticipation: HostParticipation,
    val players: List<SessionPlayer>,
    val yourPlayerId: String?,
    val yourTicket: BingoTicket?,
    val yourMarkedNumbers: Set<Int>,
    val calledNumbers: List<Int>,
    val remainingCount: Int,
    val winnerIds: List<String>,
    val yourTickets: List<BingoTicket> = emptyList(),
    val yourMarkedNumbersByTicket: Map<String, Set<Int>> = emptyMap(),
    val highlightCalledNumbers: Boolean = true,
    val calledNumbersDisplay: String = "ROLLING",
    val allowMultipleWinners: Boolean = true,
    val pendingClaim: PendingClaim? = null,
    val winningStage: WinType = WinType.LINE,
    val winningRuleset: String = "TRADITIONAL",
    val playerBoardMode: String = "STANDARD",
    val rematchVotes: Map<String, Boolean> = emptyMap(),
)

/**
 * In-memory, single-process authority for an Android-hosted Bingo Family session.
 *
 * Host control credentials and player credentials are deliberately separate. A
 * HOST_ONLY host has no player identity or ticket; HOST_AND_PLAYER creates a
 * distinct player identity and private ticket for the host.
 */
class BingoSessionAuthority(
    private val engine: BingoEngine = BingoEngine(),
    private val random: SecureRandom = SecureRandom(),
) {
    private data class PlayerRecord(
        val id: String,
        val name: String,
        val token: String,
        var ready: Boolean = false,
        var connected: Boolean = true,
    )

    private data class Session(
        val roomCode: String,
        val sessionId: String,
        val hostId: String,
        val hostToken: String,
        val hostParticipation: HostParticipation,
        val players: LinkedHashMap<String, PlayerRecord>,
        var game: GameState,
        var highlightCalledNumbers: Boolean = true,
        var calledNumbersDisplay: String = "ROLLING",
        var winningRuleset: String = "TRADITIONAL",
        var playerBoardMode: String = "STANDARD",
        val rematchVotes: MutableMap<String, Boolean> = linkedMapOf(),
        val cardsVisiblePlayers: MutableSet<String> = linkedSetOf(),
    )

    private val sessions = linkedMapOf<String, Session>()

    @Synchronized
    fun createSession(
        hostName: String,
        participation: HostParticipation,
        allowMultipleWinners: Boolean = true,
        cardCount: Int = 1,
        highlightCalledNumbers: Boolean = true,
        calledNumbersDisplay: String = "ROLLING",
        winningRuleset: String = "TRADITIONAL",
        playerBoardMode: String = "STANDARD",
    ): HostCredentials {
        require(validName(hostName)) { "Host name must be between 1 and 32 characters." }
        var code: String
        do {
            code = (0 until 6).joinToString("") { random.nextInt(10).toString() }
        } while (sessions.containsKey(code))

        val hostId = UUID.randomUUID().toString()
        val hostToken = newToken()
        val players = linkedMapOf<String, PlayerRecord>()
        require(winningRuleset in setOf("TRADITIONAL", "BINGO_ONLY")) { "Unknown winning ruleset." }
        require(playerBoardMode in setOf("STANDARD", "TICKET_ONLY")) { "Unknown player board mode." }
        var game = engine.createGame(allowMultipleWinners, winningRuleset)
        var playerId: String? = null
        var playerToken: String? = null
        require(cardCount in 1..12) { "Choose between 1 and 12 bingo cards." }
        require(calledNumbersDisplay in setOf("ROLLING", "RECENT_GRID", "FULL_GRID")) { "Unknown called-number display." }

        if (participation == HostParticipation.HOST_AND_PLAYER) {
            playerId = UUID.randomUUID().toString()
            playerToken = newToken()
            val tickets = generateUniqueTickets(cardCount, emptySet(), playerId)
            game = engine.addPlayer(game, BingoPlayer(
                id = playerId, name = hostName, ticket = tickets.first(), connected = true,
                additionalTickets = tickets.drop(1),
            ))
            players[playerId] = PlayerRecord(playerId, hostName, playerToken)
        }

        val sessionId = UUID.randomUUID().toString()
        sessions[code] = Session(
            roomCode = code,
            sessionId = sessionId,
            hostId = hostId,
            hostToken = hostToken,
            hostParticipation = participation,
            players = players,
            game = game,
            highlightCalledNumbers = highlightCalledNumbers,
            calledNumbersDisplay = calledNumbersDisplay,
            winningRuleset = winningRuleset,
            playerBoardMode = playerBoardMode,
        )
        return HostCredentials(code, sessionId, hostId, hostToken, participation, playerId, playerToken)
    }

    @Synchronized
    fun joinSession(roomCode: String, playerName: String, cardCount: Int = 1): PlayerCredentials {
        val session = session(roomCode)
        check(session.game.phase == GamePhase.LOBBY) { "Players can only join while the lobby is open." }
        require(validName(playerName)) { "Player name must be between 1 and 32 characters." }
        require(session.players.values.none { it.name.equals(playerName, ignoreCase = true) }) {
            "That player name is already in use."
        }
        val id = UUID.randomUUID().toString()
        val token = newToken()
        val existing = session.game.players.flatMap { it.tickets }.map { ticketSignature(it) }.toSet()
        val tickets = generateUniqueTickets(cardCount, existing, id)
        session.game = engine.addPlayer(
            session.game,
            BingoPlayer(id, playerName, tickets.first(), connected = true, additionalTickets = tickets.drop(1)),
        )
        session.players[id] = PlayerRecord(id, playerName, token)
        return PlayerCredentials(session.roomCode, id, token)
    }

    @Synchronized
    fun setPlayerReady(roomCode: String, playerId: String, playerToken: String, ready: Boolean) {
        val session = session(roomCode)
        check(session.game.phase == GamePhase.LOBBY || session.game.phase == GamePhase.READY) {
            "Ready status can only change in the lobby."
        }
        val player = authenticatePlayer(session, playerId, playerToken)
        // Readiness is a player flag, not a signal to close admission. Keep the
        // lobby open until the host explicitly starts the game so late joiners can
        // still enter after an earlier player marks themselves ready.
        player.ready = ready
    }

    @Synchronized
    fun startGame(roomCode: String, hostToken: String) {
        val session = session(roomCode)
        authenticateHost(session, hostToken)
        check(session.players.size >= 2) { "At least two players are required to start." }
        check(session.players.values.all { it.ready }) { "Every player must be ready before the game starts." }
        if (session.game.phase == GamePhase.LOBBY) session.game = engine.setReady(session.game)
        session.cardsVisiblePlayers.clear()
        session.game = engine.startGame(session.game)
    }

    @Synchronized
    fun acknowledgeCardsVisible(roomCode: String, playerId: String, playerToken: String): Int {
        val session = session(roomCode)
        val player = authenticatePlayer(session, playerId, playerToken)
        check(session.game.phase == GamePhase.PLAYING || session.game.phase == GamePhase.PAUSED) {
            "Bingo cards can only be acknowledged after the game starts."
        }
        val tickets = session.game.players.firstOrNull { it.id == player.id }?.tickets.orEmpty()
        check(tickets.isNotEmpty()) { "No bingo cards are available for this player." }
        session.cardsVisiblePlayers.add(player.id)
        return session.players.size - session.cardsVisiblePlayers.size
    }

    @Synchronized
    fun allPlayerCardsVisible(roomCode: String): Boolean {
        val session = sessions[roomCode] ?: return false
        return session.players.isNotEmpty() && session.players.keys.all { it in session.cardsVisiblePlayers }
    }

    @Synchronized
    fun drawNextNumber(roomCode: String, hostToken: String): Int {
        val session = session(roomCode)
        authenticateHost(session, hostToken)
        val next = engine.drawNumber(session.game)
        session.game = next
        return next.calledNumbers.last()
    }

    @Synchronized
    fun pauseGame(roomCode: String, hostToken: String) {
        val session = session(roomCode)
        authenticateHost(session, hostToken)
        session.game = engine.pauseGame(session.game)
    }

    @Synchronized
    fun resumeGame(roomCode: String, hostToken: String) {
        val session = session(roomCode)
        authenticateHost(session, hostToken)
        session.game = engine.resumeGame(session.game)
    }

    @Synchronized
    fun markNumber(
        roomCode: String, playerId: String, playerToken: String, number: Int, marked: Boolean, ticketId: String? = null,
    ) {
        val session = session(roomCode)
        authenticatePlayer(session, playerId, playerToken)
        session.game = engine.markNumber(session.game, playerId, number, marked, ticketId)
    }

    @Synchronized
    fun configureDisplay(
        roomCode: String, hostToken: String, highlightCalledNumbers: Boolean, calledNumbersDisplay: String,
        winningRuleset: String = "TRADITIONAL", playerBoardMode: String = "STANDARD",
    ) {
        val session = session(roomCode)
        authenticateHost(session, hostToken)
        check(session.game.phase == GamePhase.LOBBY) { "Game options can only be changed before the game starts." }
        require(calledNumbersDisplay in setOf("ROLLING", "RECENT_GRID", "FULL_GRID")) { "Unknown called-number display." }
        require(winningRuleset in setOf("TRADITIONAL", "BINGO_ONLY")) { "Unknown winning ruleset." }
        require(playerBoardMode in setOf("STANDARD", "TICKET_ONLY")) { "Unknown player board mode." }
        session.highlightCalledNumbers = highlightCalledNumbers
        session.calledNumbersDisplay = calledNumbersDisplay
        session.winningRuleset = winningRuleset
        session.playerBoardMode = playerBoardMode
        session.game = session.game.copy(winningRuleset = winningRuleset, winningStage = if (winningRuleset == "BINGO_ONLY") WinType.FULL_HOUSE else WinType.LINE)
    }

    @Synchronized
    fun submitClaim(
        roomCode: String, playerId: String, playerToken: String, winType: WinType,
        ticketId: String? = null, rowIndices: List<Int> = emptyList(),
    ) {
        val session = session(roomCode)
        authenticatePlayer(session, playerId, playerToken)
        session.game = engine.submitClaim(session.game, playerId, winType, System.currentTimeMillis(), ticketId, rowIndices)
    }

    @Synchronized
    fun resolveClaim(roomCode: String, hostToken: String, accepted: Boolean) {
        val session = session(roomCode)
        authenticateHost(session, hostToken)
        session.game = engine.resolveClaim(session.game, accepted)
    }

    /** Unauthenticated snapshot retained for in-module tests only. Network callers must use an authenticated method. */
    @Synchronized
    internal fun snapshot(roomCode: String, viewerPlayerId: String? = null): PlayerSessionSnapshot {
        val session = session(roomCode)
        val viewer = viewerPlayerId?.let { session.players[it] }
        if (viewerPlayerId != null) require(viewer != null) { "Player not found." }
        return buildSnapshot(session, viewer)
    }

    @Synchronized
    fun publicDisplaySnapshot(roomCode: String): PlayerSessionSnapshot = buildSnapshot(session(roomCode), null)

    @Synchronized
    fun hostSnapshot(roomCode: String, hostToken: String): PlayerSessionSnapshot {
        val session = session(roomCode)
        authenticateHost(session, hostToken)
        return buildSnapshot(session, null)
    }

    @Synchronized
    fun playerSnapshot(roomCode: String, playerId: String, playerToken: String): PlayerSessionSnapshot {
        val session = session(roomCode)
        val player = authenticatePlayer(session, playerId, playerToken)
        return buildSnapshot(session, player)
    }

    private fun buildSnapshot(session: Session, viewer: PlayerRecord?): PlayerSessionSnapshot {
        val ticket = viewer?.let { player -> session.game.players.firstOrNull { it.id == player.id }?.ticket }
        return PlayerSessionSnapshot(
            roomCode = session.roomCode,
            sessionId = session.sessionId,
            phase = session.game.phase,
            hostParticipation = session.hostParticipation,
            players = session.players.values.map { SessionPlayer(it.id, it.name, it.ready, it.connected) },
            yourPlayerId = viewer?.id,
            yourTicket = ticket,
            yourMarkedNumbers = viewer?.let { player -> session.game.players.firstOrNull { it.id == player.id }?.markedNumbers } ?: emptySet(),
            calledNumbers = session.game.calledNumbers.toList(),
            remainingCount = session.game.remainingNumbers.size,
            winnerIds = session.game.winnerIds.toList(),
            yourTickets = viewer?.let { player -> session.game.players.firstOrNull { it.id == player.id }?.tickets } ?: emptyList(),
            yourMarkedNumbersByTicket = viewer?.let { player ->
                session.game.players.firstOrNull { it.id == player.id }?.let { bingoPlayer ->
                    bingoPlayer.tickets.associate { it.id to bingoPlayer.marksFor(it.id) }
                }
            } ?: emptyMap(),
            highlightCalledNumbers = session.highlightCalledNumbers,
            calledNumbersDisplay = session.calledNumbersDisplay,
            allowMultipleWinners = session.game.allowMultipleWinners,
            pendingClaim = session.game.pendingClaim,
            winningStage = session.game.winningStage,
            winningRuleset = session.winningRuleset,
            playerBoardMode = session.playerBoardMode,
            rematchVotes = session.rematchVotes.toMap(),
        )
    }

    @Synchronized
    fun voteRematch(roomCode: String, playerId: String, playerToken: String, continuePlaying: Boolean) {
        val session = session(roomCode)
        check(session.game.phase == GamePhase.COMPLETED) { "A rematch vote is only available after a Full House." }
        authenticatePlayer(session, playerId, playerToken)
        session.rematchVotes[playerId] = continuePlaying
    }

    @Synchronized
    fun startRematch(roomCode: String, hostToken: String) {
        val session = session(roomCode)
        authenticateHost(session, hostToken)
        check(session.game.phase == GamePhase.COMPLETED) { "The current game has not finished." }
        val continuing = session.players.values.filter { session.rematchVotes[it.id] == true }
        check(continuing.size >= 2) { "At least two players must choose to continue." }
        val nextPlayers = linkedMapOf<String, PlayerRecord>()
        var nextGame = engine.createGame(session.game.allowMultipleWinners, session.winningRuleset)
        val existing = mutableSetOf<String>()
        continuing.forEach { player ->
            val tickets = generateUniqueTickets(
                session.game.players.firstOrNull { it.id == player.id }?.tickets?.size ?: 1,
                existing, player.id,
            )
            tickets.forEach { existing.add(ticketSignature(it)) }
            nextGame = engine.addPlayer(nextGame, BingoPlayer(
                id = player.id, name = player.name, ticket = tickets.first(),
                connected = player.connected, additionalTickets = tickets.drop(1),
            ))
            player.ready = false
            nextPlayers[player.id] = player
        }
        session.players.clear()
        session.players.putAll(nextPlayers)
        session.cardsVisiblePlayers.clear()
        session.rematchVotes.clear()
        session.game = nextGame
    }

    @Synchronized
    fun closeSession(roomCode: String, hostToken: String) {
        val session = session(roomCode)
        authenticateHost(session, hostToken)
        sessions.remove(session.roomCode)
    }

    private fun generateUniqueTickets(count: Int, existing: Set<String>, playerId: String): List<BingoTicket> {
        require(count in 1..12) { "Choose between 1 and 12 bingo cards." }
        val signatures = existing.toMutableSet()
        val result = mutableListOf<BingoTicket>()
        var attempts = 0
        while (result.size < count && attempts < 500) {
            attempts++
            val ticket = engine.generateTicket("ticket-$playerId-${result.size + 1}")
            if (signatures.add(ticketSignature(ticket))) result.add(ticket)
        }
        check(result.size == count) { "Could not generate enough unique bingo cards. Please try again." }
        return result
    }

    private fun ticketSignature(ticket: BingoTicket): String =
        ticket.rows.joinToString("|") { row -> row.joinToString(",") { it?.toString() ?: "-" } }
    private fun session(roomCode: String): Session =
        sessions[roomCode] ?: throw IllegalArgumentException("Session not found.")

    private fun authenticateHost(session: Session, token: String) {
        check(constantTimeEquals(session.hostToken, token)) { "Host authentication failed." }
    }

    private fun authenticatePlayer(session: Session, playerId: String, token: String): PlayerRecord {
        val player = session.players[playerId] ?: throw IllegalArgumentException("Player not found.")
        check(constantTimeEquals(player.token, token)) { "Player authentication failed." }
        check(player.connected) { "Player is disconnected." }
        return player
    }

    private fun newToken(): String = UUID.randomUUID().toString() + UUID.randomUUID().toString()

    private fun constantTimeEquals(expected: String, actual: String): Boolean =
        MessageDigest.isEqual(expected.toByteArray(Charsets.UTF_8), actual.toByteArray(Charsets.UTF_8))

    private fun validName(name: String): Boolean = name.trim().isNotEmpty() && name.length <= 32
}

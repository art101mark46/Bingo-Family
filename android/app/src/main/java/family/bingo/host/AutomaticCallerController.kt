package family.bingo.host

import family.bingo.host.game.GamePhase
import family.bingo.host.session.BingoSessionAuthority
import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Runs automatic number calling on the Android host service, never in a browser tab.
 * Paused and claim-pending games are held without drawing; completed games stop.
 */
class AutomaticCallerController(
    private val authority: BingoSessionAuthority,
    private val publishState: (String, String) -> Unit,
    private val onStatus: (String) -> Unit = {},
    private val canCall: (String) -> Boolean = { true },
    private val cardReadyTimeoutMs: Long = CARD_READY_TIMEOUT_MS,
    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor(),
) : Closeable {
    @Volatile private var activeRoom: String? = null
    @Volatile private var task: ScheduledFuture<*>? = null
    @Volatile private var waitingSinceMs: Long? = null
    @Volatile private var lastStatusRoom: String? = null
    @Volatile private var lastStatusText: String = "Automatic caller idle"

    private fun report(roomCode: String, message: String) {
        lastStatusRoom = roomCode
        lastStatusText = message
        onStatus(message)
    }

    @Synchronized
    fun status(roomCode: String): String = if (lastStatusRoom == roomCode) lastStatusText else "Automatic caller idle"

    @Synchronized
    fun start(roomCode: String, hostToken: String, intervalMs: Long) {
        require(intervalMs in MIN_INTERVAL_MS..MAX_INTERVAL_MS) {
            "Automatic calling interval must be between 1 and 60 seconds."
        }
        val snapshot = authority.hostSnapshot(roomCode, hostToken)
        check(snapshot.phase == GamePhase.PLAYING) { "Automatic calling can only start during a running game." }
        check(snapshot.remainingCount > 0) { "There are no numbers left to call." }
        stop()
        activeRoom = roomCode
        waitingSinceMs = null
        report(roomCode, "Automatic caller started; waiting for player cards if needed.")
        task = scheduler.scheduleWithFixedDelay(
            { tick(roomCode, hostToken) },
            intervalMs,
            intervalMs,
            TimeUnit.MILLISECONDS,
        )
        report(roomCode, "Automatic calling every ${intervalMs / 1000.0} seconds")
    }

    private fun tick(roomCode: String, hostToken: String) {
        if (activeRoom != roomCode) return
        try {
            val snapshot = authority.hostSnapshot(roomCode, hostToken)
            when {
                snapshot.phase == GamePhase.COMPLETED || snapshot.remainingCount == 0 -> {
                    stop(roomCode)
                    report(roomCode, "Automatic calling finished")
                }
                snapshot.phase == GamePhase.PLAYING && !canCall(roomCode) -> {
                    // Wait for every player's rendered-ticket acknowledgement, but never wait forever.
                    val now = System.currentTimeMillis()
                    val started = waitingSinceMs ?: now.also { waitingSinceMs = it }
                    if (now - started >= cardReadyTimeoutMs) {
                        stop(roomCode)
                        report(roomCode, "Automatic calling stopped: a player did not display their bingo cards within ${cardReadyTimeoutMs / 1000} seconds. Check their connection and start automatic calling again.")
                    } else {
                        val remaining = ((cardReadyTimeoutMs - (now - started)).coerceAtLeast(0) / 1000)
                        report(roomCode, "Waiting for players to display their bingo cards (${remaining}s remaining)")
                    }
                }
                snapshot.phase == GamePhase.PLAYING -> {
                    waitingSinceMs = null
                    report(roomCode, "Automatic calling is running")
                    authority.drawNextNumber(roomCode, hostToken)
                    publishState(roomCode, "automatic-draw")
                }
                // PAUSED and CLAIM_PENDING deliberately wait; the same schedule resumes
                // when the host resumes play, without accumulating missed calls.
                else -> Unit
            }
        } catch (error: Exception) {
            stop(roomCode)
            report(roomCode, "Automatic calling stopped: ${error.message ?: "host error"}")
        }
    }

    @Synchronized
    fun stop(roomCode: String? = null) {
        if (roomCode != null && activeRoom != roomCode) return
        val stoppedRoom = activeRoom
        task?.cancel(false)
        task = null
        activeRoom = null
        waitingSinceMs = null
        stoppedRoom?.let { report(it, "Automatic calling stopped") }
    }

    fun isRunning(): Boolean = activeRoom != null

    override fun close() {
        stop()
        scheduler.shutdownNow()
    }

    companion object {
        const val MIN_INTERVAL_MS = 1_000L
        const val MAX_INTERVAL_MS = 60_000L
        const val CARD_READY_TIMEOUT_MS = 60_000L
    }
}

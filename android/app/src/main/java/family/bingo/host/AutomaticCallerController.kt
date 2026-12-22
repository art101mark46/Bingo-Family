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
    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor(),
) : Closeable {
    @Volatile private var activeRoom: String? = null
    @Volatile private var task: ScheduledFuture<*>? = null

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
        task = scheduler.scheduleWithFixedDelay(
            { tick(roomCode, hostToken) },
            intervalMs,
            intervalMs,
            TimeUnit.MILLISECONDS,
        )
        onStatus("Automatic calling every ${intervalMs / 1000.0} seconds")
    }

    private fun tick(roomCode: String, hostToken: String) {
        if (activeRoom != roomCode) return
        try {
            val snapshot = authority.hostSnapshot(roomCode, hostToken)
            when {
                snapshot.phase == GamePhase.COMPLETED || snapshot.remainingCount == 0 -> {
                    stop(roomCode)
                    onStatus("Automatic calling finished")
                }
                snapshot.phase == GamePhase.PLAYING && !canCall(roomCode) -> {
                    // Wait until every player has rendered a private ticket before the first draw.
                    onStatus("Waiting for players to display their bingo cards")
                }
                snapshot.phase == GamePhase.PLAYING -> {
                    authority.drawNextNumber(roomCode, hostToken)
                    publishState(roomCode, "automatic-draw")
                }
                // PAUSED and CLAIM_PENDING deliberately wait; the same schedule resumes
                // when the host resumes play, without accumulating missed calls.
                else -> Unit
            }
        } catch (error: Exception) {
            stop(roomCode)
            onStatus("Automatic calling stopped: ${error.message ?: "host error"}")
        }
    }

    @Synchronized
    fun stop(roomCode: String? = null) {
        if (roomCode != null && activeRoom != roomCode) return
        task?.cancel(false)
        task = null
        activeRoom = null
    }

    fun isRunning(): Boolean = activeRoom != null

    override fun close() {
        stop()
        scheduler.shutdownNow()
    }

    companion object {
        const val MIN_INTERVAL_MS = 1_000L
        const val MAX_INTERVAL_MS = 60_000L
    }
}

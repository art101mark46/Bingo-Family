package family.bingo.host

import org.json.JSONObject
import java.io.Closeable
import java.util.TreeMap
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Applies ordered public Bingo events and repairs gaps using an authenticated
 * snapshot supplied by the caller.
 *
 * All state transitions and callbacks are serialized. While a snapshot is in
 * flight, incoming events are buffered; after the snapshot is applied, events
 * already represented by its eventSequence are discarded and later contiguous
 * events are replayed. Private player data may be carried by the snapshot but
 * is never read from or written to shared Hearth events.
 */
class BingoEventSequenceTracker(
    initialSequence: Long = 0,
    private val fetchSnapshot: () -> CompletableFuture<JSONObject>,
    private val applySnapshot: (JSONObject) -> Unit,
    private val applyEvent: (JSONObject) -> Unit,
    private val onError: (Throwable) -> Unit = {},
) : Closeable {
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val pendingEvents = TreeMap<Long, JSONObject>()
    private var lastSequence = initialSequence
    private var recovering = false
    private var closed = false

    init {
        require(initialSequence >= 0) { "Initial event sequence cannot be negative." }
    }

    /** Safe to call from Hearth's WebSocket callback thread. */
    fun accept(event: JSONObject) {
        executor.execute {
            if (closed) return@execute
            try {
                if (event.optString("kind") != "event") return@execute
                val payload = event.optJSONObject("payload") ?: return@execute
                val sequence = payload.optLong("sequence", -1)
                if (sequence <= 0) return@execute
                if (sequence <= lastSequence) return@execute
                if (recovering || sequence != lastSequence + 1) {
                    pendingEvents.putIfAbsent(sequence, JSONObject(event.toString()))
                    if (!recovering) recoverFromGap()
                    return@execute
                }
                applyOne(sequence, event)
                drainContiguousEvents()
            } catch (error: Throwable) {
                onError(error)
            }
        }
    }

    private fun applyOne(sequence: Long, event: JSONObject) {
        applyEvent(event)
        lastSequence = sequence
    }

    private fun recoverFromGap() {
        if (recovering || closed) return
        recovering = true
        val snapshotFuture = try {
            fetchSnapshot()
        } catch (error: Throwable) {
            recovering = false
            onError(error)
            return
        }
        snapshotFuture.whenComplete { snapshot, error ->
            executor.execute {
                if (closed) return@execute
                if (error != null || snapshot == null) {
                    recovering = false
                    onError(error ?: IllegalStateException("Snapshot request returned no data."))
                    // Keep buffered events. A later incoming event can trigger another attempt.
                    return@execute
                }
                try {
                    val snapshotSequence = snapshot.optLong("eventSequence", -1)
                    require(snapshotSequence >= 0) { "Snapshot has no valid eventSequence." }
                    applySnapshot(snapshot)
                    lastSequence = snapshotSequence
                    pendingEvents.headMap(lastSequence + 1).clear()
                    recovering = false
                    drainContiguousEvents()
                } catch (failure: Throwable) {
                    recovering = false
                    onError(failure)
                }
            }
        }
    }

    private fun drainContiguousEvents() {
        while (!closed) {
            val nextSequence = lastSequence + 1
            val next = pendingEvents.remove(nextSequence) ?: break
            applyOne(nextSequence, next)
        }
        if (pendingEvents.isNotEmpty() && pendingEvents.firstKey() > lastSequence + 1) {
            recoverFromGap()
        }
    }

    fun lastAppliedSequence(): CompletableFuture<Long> {
        val result = CompletableFuture<Long>()
        executor.execute { result.complete(lastSequence) }
        return result
    }

    override fun close() {
        executor.execute {
            closed = true
            pendingEvents.clear()
        }
        executor.shutdown()
    }
}

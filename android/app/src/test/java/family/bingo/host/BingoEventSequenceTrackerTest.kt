package family.bingo.host

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class BingoEventSequenceTrackerTest {
    @Test fun appliesContiguousEventsAndIgnoresDuplicates() {
        val applied = CopyOnWriteArrayList<Long>()
        val tracker = BingoEventSequenceTracker(
            fetchSnapshot = { CompletableFuture.failedFuture(IllegalStateException("Unexpected snapshot request")) },
            applySnapshot = {},
            applyEvent = { applied.add(sequence(it)) },
        )
        try {
            tracker.accept(event(1))
            tracker.accept(event(1))
            tracker.accept(event(2))
            assertEquals(2L, tracker.lastAppliedSequence().get(2, TimeUnit.SECONDS))
            assertEquals(listOf(1L, 2L), applied.toList())
        } finally {
            tracker.close()
        }
    }

    @Test fun gapFetchesSnapshotThenReplaysBufferedEventsInOrder() {
        val snapshotRequests = AtomicInteger()
        val snapshotFuture = CompletableFuture<JSONObject>()
        val snapshotsApplied = CopyOnWriteArrayList<Long>()
        val eventsApplied = CopyOnWriteArrayList<Long>()
        val recovered = CountDownLatch(1)
        val tracker = BingoEventSequenceTracker(
            fetchSnapshot = {
                snapshotRequests.incrementAndGet()
                snapshotFuture
            },
            applySnapshot = { snapshotsApplied.add(it.getLong("eventSequence")) },
            applyEvent = {
                eventsApplied.add(sequence(it))
                if (sequence(it) == 2L) recovered.countDown()
            },
        )
        try {
            tracker.accept(event(2))
            // Allow the tracker to observe the gap and start the asynchronous snapshot request.
            val requestStarted = CountDownLatch(1)
            val marker = tracker.lastAppliedSequence()
            assertEquals(0L, marker.get(2, TimeUnit.SECONDS))
            assertEquals(1, snapshotRequests.get())

            snapshotFuture.complete(JSONObject().put("eventSequence", 1).put("yourTicket", "private-to-this-player"))
            assertTrue("Buffered event should be replayed after snapshot", recovered.await(2, TimeUnit.SECONDS))
            assertEquals(listOf(1L), snapshotsApplied.toList())
            assertEquals(listOf(2L), eventsApplied.toList())
            assertEquals(2L, tracker.lastAppliedSequence().get(2, TimeUnit.SECONDS))
        } finally {
            tracker.close()
        }
    }

    @Test fun secondGapRequestsAnotherSnapshotAndDropsEventsAlreadyIncluded() {
        val snapshots = CopyOnWriteArrayList<CompletableFuture<JSONObject>>()
        val requests = AtomicInteger()
        val applied = CopyOnWriteArrayList<Long>()
        val tracker = BingoEventSequenceTracker(
            fetchSnapshot = {
                requests.incrementAndGet()
                CompletableFuture<JSONObject>().also { snapshots.add(it) }
            },
            applySnapshot = {},
            applyEvent = { applied.add(sequence(it)) },
        )
        try {
            tracker.accept(event(2))
            awaitCondition { requests.get() == 1 }
            snapshots[0].complete(JSONObject().put("eventSequence", 1))
            awaitCondition { tracker.lastAppliedSequence().get(1, TimeUnit.SECONDS) == 2L }

            tracker.accept(event(4))
            awaitCondition { requests.get() == 2 }
            snapshots[1].complete(JSONObject().put("eventSequence", 3))
            awaitCondition { tracker.lastAppliedSequence().get(1, TimeUnit.SECONDS) == 4L }
            assertEquals(listOf(2L, 4L), applied.toList())
        } finally {
            tracker.close()
        }
    }

    private fun event(sequence: Long) = JSONObject()
        .put("kind", "event")
        .put("payload", JSONObject().put("sequence", sequence).put("publicState", JSONObject()))

    private fun sequence(event: JSONObject) = event.getJSONObject("payload").getLong("sequence")

    private fun awaitCondition(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        while (!condition()) {
            if (System.nanoTime() >= deadline) throw AssertionError("Condition was not met before timeout.")
            Thread.sleep(10)
        }
    }
}

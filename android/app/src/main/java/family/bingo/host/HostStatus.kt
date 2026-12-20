package family.bingo.host

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

object HostStatus {
    val running = AtomicBoolean(false)
    val relayConnected = AtomicBoolean(false)
    val relayState = AtomicReference("stopped")
    val relayUrl = AtomicReference("")
    val lastError = AtomicReference<String?>(null)
    val deviceId = AtomicReference("")
    val activeRoomCode = AtomicReference("")
    val activeChannel = AtomicReference("")
}

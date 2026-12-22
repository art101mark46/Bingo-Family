package family.bingo.host

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import family.bingo.host.session.BingoSessionAuthority

class HostService : Service() {
    private var relay: HearthRelayClient? = null
    private var api: LocalBingoApiServer? = null
    private var authority: BingoSessionAuthority? = null
    private var bridge: BingoHearthBridge? = null
    private var automaticCaller: AutomaticCallerController? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, notification("Starting local host services"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val endpoint = intent?.getStringExtra(EXTRA_RELAY_URL).orEmpty()
        val secret = intent?.getStringExtra(EXTRA_RELAY_SECRET)
        if (endpoint.isBlank()) {
            HostStatus.lastError.set("A Hearth relay address is required")
            stopSelf()
            return START_NOT_STICKY
        }
        if (HostStatus.running.get() && HostStatus.relayUrl.get() == endpoint && relay != null) {
            return START_STICKY
        }
        if (HostStatus.running.get() && HostStatus.activeRoomCode.get().isNotBlank()) {
            HostStatus.lastError.set("Stop the active Bingo room before changing the Hearth relay.")
            return START_STICKY
        }
        api?.stop()
        api = null
        automaticCaller?.close()
        automaticCaller = null
        bridge?.close()
        bridge = null
        relay?.close()
        relay = null
        val prefs = getSharedPreferences("bf-host", MODE_PRIVATE)
        val deviceId = prefs.getString("device-id", null) ?: java.util.UUID.randomUUID().toString().also {
            prefs.edit().putString("device-id", it).apply()
        }
        HostStatus.deviceId.set(deviceId)
        HostStatus.relayUrl.set(endpoint)
        HostStatus.lastError.set(null)
        HostStatus.running.set(true)
        HostStatus.relayState.set("connecting")
        HostStatus.relayConnected.set(false)

        if (authority == null) authority = BingoSessionAuthority()
        val sessionAuthority = authority!!
        lateinit var gameBridge: BingoHearthBridge
        val hearth = HearthRelayClient(
            endpoint = endpoint,
            deviceId = deviceId,
            secret = secret,
            onState = { state, error ->
                HostStatus.relayState.set(state)
                HostStatus.relayConnected.set(state == "connected")
                HostStatus.lastError.set(error)
                updateNotification(if (state == "connected") "Connected to Hearth relay" else "Hearth: $state")
            },
            onMessage = { channel, message, senderUuid -> gameBridge.accept(channel, message, senderUuid) },
        )
        gameBridge = BingoHearthBridge(sessionAuthority) { channel, message -> hearth.publish(channel, message) }
        bridge = gameBridge
        val caller = AutomaticCallerController(sessionAuthority, { roomCode, reason -> gameBridge.publishCurrentState(roomCode, reason) }, canCall = { roomCode -> sessionAuthority.allPlayerCardsVisible(roomCode) })
        automaticCaller = caller
        relay = hearth.also { it.connect() }
        if (api == null) api = LocalBingoApiServer(sessionAuthority, hearth, gameBridge, caller, { asset -> assets.open(asset).bufferedReader().use { it.readText() } }).also { it.start() }
        return START_STICKY
    }

    override fun onDestroy() {
        automaticCaller?.close()
        automaticCaller = null
        relay?.close()
        api?.stop()
        bridge?.close()
        bridge = null
        api = null
        authority = null
        HostStatus.activeRoomCode.set("")
        HostStatus.activeChannel.set("")
        HostStatus.running.set(false)
        HostStatus.relayConnected.set(false)
        HostStatus.relayState.set("stopped")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Bingo Family host", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    @Suppress("DEPRECATION")
    private fun notification(message: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL_ID)
            else Notification.Builder(this)
        return builder.setContentTitle("Bingo Family host").setContentText(message)
            .setSmallIcon(android.R.drawable.ic_menu_share).setOngoing(true).build()
    }

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(message))
    }

    companion object {
        const val EXTRA_RELAY_URL = "relay_url"
        const val EXTRA_RELAY_SECRET = "relay_secret"
        private const val CHANNEL_ID = "bf-host"
        private const val NOTIFICATION_ID = 7101
    }
}

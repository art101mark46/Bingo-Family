package family.bingo.host

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var relayAddress: EditText
    private lateinit var relaySecret: EditText
    private lateinit var status: TextView
    private var discoveryInProgress = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNotificationPermission()
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
        }
        layout.addView(TextView(this).apply { text = "Bingo Family — Android host POC"; textSize = 22f })
        layout.addView(TextView(this).apply {
            text = "Bingo Family will look for Hearth running on this phone first. You can also enter a relay address on your local network."
            textSize = 15f
        })
        relayAddress = EditText(this).apply {
            setText(LOCAL_HEARTH_URL)
            hint = "ws://192.168.4.1:8080"
            setSingleLine(true)
        }
        layout.addView(relayAddress, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        relaySecret = EditText(this).apply {
            hint = "Hearth passcode (if required)"
            setSingleLine(true)
        }
        layout.addView(relaySecret, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        layout.addView(Button(this).apply {
            text = "Detect Hearth on this phone"
            setOnClickListener { detectLocalHearth() }
        })
        layout.addView(Button(this).apply {
            text = "Start host service"
            setOnClickListener { startHost() }
        })
        layout.addView(Button(this).apply {
            text = "Stop host service"
            setOnClickListener { stopService(Intent(this@MainActivity, HostService::class.java)) }
        })
        layout.addView(Button(this).apply {
            text = "Open host dashboard"
            setOnClickListener {
                startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("http://127.0.0.1:8091/host")))
            }
        })
        status = TextView(this).apply { textSize = 14f; text = statusText() }
        layout.addView(status)
        setContentView(layout)
        detectLocalHearth()
    }

    override fun onResume() {
        super.onResume()
        if (::status.isInitialized) status.text = statusText()
    }

    private fun detectLocalHearth() {
        if (discoveryInProgress) return
        discoveryInProgress = true
        status.text = "Looking for Hearth on this phone…"
        val prefs = getSharedPreferences("bf-host", MODE_PRIVATE)
        val deviceId = prefs.getString("device-id", null) ?: java.util.UUID.randomUUID().toString().also {
            prefs.edit().putString("device-id", it).apply()
        }
        HearthLocalDiscovery.probe(LOCAL_HEARTH_URL, deviceId, relaySecret.text.toString()) { found, message ->
            runOnUiThread {
                discoveryInProgress = false
                if (found) {
                    relayAddress.setText(LOCAL_HEARTH_URL)
                    status.text = "Hearth found on this phone and its v1 handshake was verified. Press Start host service when ready."
                } else {
                    status.text = "Hearth was not found locally. " + (message ?: "Enter a Wi-Fi relay address and retry.")
                }
            }
        }
    }

    private fun startHost() {
        val endpoint = relayAddress.text.toString().trim()
        if (endpoint.isBlank()) {
            Toast.makeText(this, "Enter the Hearth relay address first", Toast.LENGTH_LONG).show()
            return
        }
        val intent = Intent(this, HostService::class.java)
            .putExtra(HostService.EXTRA_RELAY_URL, endpoint)
            .putExtra(HostService.EXTRA_RELAY_SECRET, relaySecret.text.toString())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
        status.text = "Starting… Check /health on port 8091 from another device."
    }

    private fun statusText(): String =
        "Service: ${if (HostStatus.running.get()) "running" else "stopped"}\n" +
        "Hearth: ${HostStatus.relayState.get()}\n" +
        "Host dashboard: http://127.0.0.1:8091/host\n" +
        "Use Open host dashboard to create a room and display its QR invite.\n" +
        "Players scan the QR code using the same Wi-Fi network."

    companion object {
        private const val LOCAL_HEARTH_URL = "ws://127.0.0.1:8080"
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
    }
}

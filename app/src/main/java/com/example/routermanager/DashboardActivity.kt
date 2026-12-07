package com.example.routermanager

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class DashboardActivity : AppCompatActivity() {
    private val page = Color.rgb(9, 15, 27)
    private val cardColor = Color.rgb(18, 29, 47)
    private val secondary = Color.rgb(145, 163, 188)
    private val primaryText = Color.rgb(239, 245, 255)
    private val accent = Color.rgb(82, 211, 184)

    private lateinit var host: String
    private lateinit var username: String
    private lateinit var password: String
    private lateinit var statusText: TextView
    private lateinit var routerText: TextView
    private lateinit var wanText: TextView
    private lateinit var wifiText: TextView
    private lateinit var deviceCountText: TextView
    private lateinit var deviceList: LinearLayout
    private lateinit var wifiButton: MaterialButton
    private lateinit var refreshButton: MaterialButton
    private var currentSnapshot: RouterSnapshot? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        host = settingsPrefs.getString(PrefsKeys.KEY_ROUTER_HOST, "") ?: ""
        username = settingsPrefs.getString(PrefsKeys.KEY_ROUTER_USERNAME, "admin") ?: "admin"
        password = SecureStore.readPassword(this).orEmpty()

        if (host.isBlank() || password.isBlank()) {
            startActivity(Intent(this, SetupActivity::class.java).putExtra(Constants.EXTRA_FORCE_SETUP, true))
            finish()
            return
        }

        buildDashboard()
        refreshData()
    }

    private fun buildDashboard() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(page)
            clipToPadding = false
            setPadding(0, 0, 0, dp(24))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(24), dp(18), dp(18))
        }
        scroll.addView(root)
        setContentView(scroll)

        root.addView(text("ROUTER MANAGER", 12, accent, true))
        root.addView(text("Network dashboard", 28, primaryText, true, top = 5))
        root.addView(text(host + "  •  TP-Link local connection", 13, secondary, false, top = 5))

        val statusCard = card()
        statusText = text("Connecting to router…", 15, primaryText, true)
        statusCard.addView(statusText)
        statusCard.addView(text("Your phone talks directly to the router. No background server or cloud relay.", 12, secondary, false, top = 7))
        root.addView(statusCard, marginTop = 18)

        val systemCard = card()
        systemCard.addView(text("ROUTER STATUS", 11, accent, true))
        routerText = text("Model and firmware will appear after the first refresh.", 14, primaryText, true, top = 9)
        systemCard.addView(routerText)
        wanText = text("Internet status: not loaded", 13, secondary, false, top = 8)
        systemCard.addView(wanText)
        wifiText = text("Wi-Fi: not loaded", 13, secondary, false, top = 5)
        systemCard.addView(wifiText)
        root.addView(systemCard, marginTop = 12)

        val clientsCard = card()
        clientsCard.addView(text("CONNECTED DEVICES", 11, accent, true))
        deviceCountText = text("— devices reported by router", 22, primaryText, true, top = 8)
        clientsCard.addView(deviceCountText)
        clientsCard.addView(text("Wi-Fi-associated clients are marked active. Other entries may be DHCP leases that remain until they expire.", 12, secondary, false, top = 5))
        deviceList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        clientsCard.addView(deviceList, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        root.addView(clientsCard, marginTop = 12)

        val actionsCard = card()
        actionsCard.addView(text("QUICK CONTROLS", 11, accent, true))
        refreshButton = button("Refresh router data") { refreshData() }
        actionsCard.addView(refreshButton, buttonParams(top = 10))
        val adminButton = button("Open router admin") {
            startActivity(Intent(this, MainActivity::class.java))
        }
        actionsCard.addView(adminButton, buttonParams(top = 8))
        wifiButton = button("Wi-Fi ON / OFF") { confirmWifiToggle() }
        wifiButton.isEnabled = false
        actionsCard.addView(wifiButton, buttonParams(top = 8))
        val rebootButton = button("Reboot router") { confirmReboot() }
        actionsCard.addView(rebootButton, buttonParams(top = 8))
        val settingsButton = button("Router connection settings", outlined = true) {
            startActivity(Intent(this, SetupActivity::class.java).putExtra(Constants.EXTRA_FORCE_SETUP, true))
        }
        actionsCard.addView(settingsButton, buttonParams(top = 8))
        root.addView(actionsCard, marginTop = 12)

        val trafficCard = card()
        trafficCard.addView(text("TRAFFIC & BANDWIDTH", 11, accent, true))
        trafficCard.addView(text(
            "Your WR841N V14 has built-in Traffic Statistics and Bandwidth Control pages. Open the router admin portal to view per-PC totals and configure upload/download limits. This dashboard does not invent live Mbps figures.",
            13, secondary, false, top = 8
        ))
        val trafficButton = button("Open traffic & bandwidth pages") {
            startActivity(Intent(this, MainActivity::class.java))
        }
        trafficCard.addView(trafficButton, buttonParams(top = 10))
        root.addView(trafficCard, marginTop = 12)

        root.addView(text("Credentials are stored on this phone encrypted with Android Keystore. Router API access is local-network only.", 11, secondary, false, top = 14))
    }

    private fun refreshData() {
        statusText.text = "Connecting to " + host + "…"
        refreshButton.isEnabled = false
        wifiButton.isEnabled = false
        lifecycleScope.launch {
            try {
                val snapshot = withContext(Dispatchers.IO) {
                    TpLinkLegacyClient(host, username, password).getSnapshot()
                }
                currentSnapshot = snapshot
                render(snapshot)
                statusText.text = "Connected • router data updated"
            } catch (error: Exception) {
                statusText.text = "Could not read router data"
                Toast.makeText(
                    this@DashboardActivity,
                    error.message ?: "Connection failed. Check Wi-Fi and router credentials.",
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                refreshButton.isEnabled = true
            }
        }
    }

    private fun render(snapshot: RouterSnapshot) {
        val model = snapshot.model ?: "TP-Link router"
        val version = listOfNotNull(snapshot.hardware, snapshot.firmware).joinToString(" • ")
        routerText.text = model + if (version.isBlank()) "" else "\n" + version +
            (snapshot.uptimeSeconds?.let { "\nUptime: " + formatDuration(it) } ?: "")
        wanText.text = "Internet: " + (snapshot.wanStatus ?: "not reported by firmware")
        wifiText.text = "Wi-Fi: " +
            (when (snapshot.wifiEnabled) {
                true -> "Enabled"
                false -> "Disabled"
                null -> "status not reported"
            }) +
            (snapshot.ssid?.let { "  •  " + it } ?: "") +
            (snapshot.channel?.let { "  •  channel " + it } ?: "")
        deviceCountText.text = snapshot.clients.size.toString() + " router-reported devices"
        deviceList.removeAllViews()
        if (snapshot.clients.isEmpty()) {
            deviceList.addView(text("No client entries were returned.", 13, secondary, false))
        } else {
            snapshot.clients.forEach { client ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    setBackgroundColor(Color.rgb(25, 39, 60))
                }
                val title = client.hostname?.takeIf { it.isNotBlank() } ?: client.mac
                row.addView(text(title, 14, primaryText, true))
                row.addView(text(
                    listOfNotNull(client.ip, client.mac).joinToString("  •  "),
                    11, secondary, false, top = 4
                ))
                val presence = if (client.wifiAssociated) "Wi-Fi active" else if (client.wireless) "Wi-Fi DHCP lease" else "DHCP lease"
                row.addView(text(presence, 11, if (client.wifiAssociated) accent else secondary, true, top = 4))
                val packets = if (client.packetsSent != null || client.packetsReceived != null) {
                    "Packets  ↑ " + (client.packetsSent ?: 0) + "  ↓ " + (client.packetsReceived ?: 0)
                } else null
                if (packets != null) row.addView(text(packets, 11, secondary, false, top = 4))
                val params = LinearLayout.LayoutParams(-1, -2)
                params.bottomMargin = dp(7)
                deviceList.addView(row, params)
            }
        }
        if (snapshot.warnings.isNotEmpty()) {
            Toast.makeText(this, snapshot.warnings.first(), Toast.LENGTH_LONG).show()
        }
        wifiButton.isEnabled = snapshot.wifiEnabled != null
        wifiButton.text = if (snapshot.wifiEnabled == true) "Turn Wi-Fi off" else "Turn Wi-Fi on"
    }

    private fun confirmWifiToggle() {
        val snapshot = currentSnapshot ?: return
        val newValue = snapshot.wifiEnabled != true
        val message = if (newValue) {
            "Turn the router's Wi-Fi radio on?"
        } else {
            "Turn Wi-Fi off? This phone will disconnect from the router and the app may lose its local connection."
        }
        AlertDialog.Builder(this)
            .setTitle(if (newValue) "Enable Wi-Fi" else "Disable Wi-Fi")
            .setMessage(message)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue") { _, _ ->
                runRouterAction("Updating Wi-Fi…") {
                    TpLinkLegacyClient(host, username, password).setWirelessEnabled(newValue)
                }
            }
            .show()
    }

    private fun confirmReboot() {
        AlertDialog.Builder(this)
            .setTitle("Reboot router?")
            .setMessage("All devices will temporarily lose their internet connection. Continue?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Reboot") { _, _ ->
                runRouterAction("Sending reboot command…") {
                    TpLinkLegacyClient(host, username, password).reboot()
                }
            }
            .show()
    }

    private fun runRouterAction(message: String, action: suspend () -> Unit) {
        statusText.text = message
        refreshButton.isEnabled = false
        wifiButton.isEnabled = false
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { action() }
                Toast.makeText(this@DashboardActivity, "Command sent to router.", Toast.LENGTH_SHORT).show()
            } catch (error: Exception) {
                Toast.makeText(
                    this@DashboardActivity,
                    error.message ?: "Router command failed.",
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                refreshButton.isEnabled = true
                refreshData()
            }
        }
    }

    private fun card(): MaterialCardView {
        return MaterialCardView(this).apply {
            radius = dp(20).toFloat()
            cardElevation = 0f
            setCardBackgroundColor(cardColor)
            strokeWidth = dp(1)
            setStrokeColor(Color.rgb(34, 49, 72))
            val inner = LinearLayout(this@DashboardActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(16), dp(16), dp(16))
            }
            addView(inner)
            tag = inner
        }
    }

    private fun TextView.attachTo(card: MaterialCardView, top: Int = 0) {
        val inner = card.tag as LinearLayout
        inner.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })
    }

    private fun button(label: String, outlined: Boolean = false, onClick: () -> Unit): MaterialButton {
        return MaterialButton(this).apply {
            text = label
            isAllCaps = false
            cornerRadius = dp(14)
            textSize = 14f
            setTextColor(if (outlined) accent else Color.rgb(8, 20, 30))
            backgroundTintList = android.content.res.ColorStateList.valueOf(
                if (outlined) Color.rgb(25, 39, 60) else accent
            )
            setOnClickListener { onClick() }
        }
    }

    private fun buttonParams(top: Int = 0) = LinearLayout.LayoutParams(-1, dp(48)).apply {
        topMargin = dp(top)
    }

    private fun text(
        value: String,
        size: Int,
        color: Int,
        bold: Boolean,
        top: Int = 0
    ): TextView = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        if (top > 0) setPadding(0, dp(top), 0, 0)
        gravity = Gravity.START
    }

    private fun formatDuration(seconds: Long): String {
        val days = seconds / 86_400
        val hours = (seconds % 86_400) / 3_600
        val minutes = (seconds % 3_600) / 60
        return if (days > 0) {
            String.format(Locale.US, "%dd %02dh %02dm", days, hours, minutes)
        } else {
            String.format(Locale.US, "%02dh %02dm", hours, minutes)
        }
    }

    private fun LinearLayout.addView(view: View, marginTop: Int = 0) {
        addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(marginTop)
        })
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

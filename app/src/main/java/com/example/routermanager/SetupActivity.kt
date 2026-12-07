package com.example.routermanager

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import com.google.android.material.button.MaterialButton
import java.net.Inet4Address
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SetupActivity : AppCompatActivity() {
    private val backgroundColor = Color.rgb(9, 15, 27)
    private val panelColor = Color.rgb(18, 29, 47)
    private val accentColor = Color.rgb(82, 211, 184)
    private val titleColor = Color.rgb(239, 245, 255)
    private val mutedColor = Color.rgb(145, 163, 188)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = settingsPrefs
        val forceSetup = intent.getBooleanExtra(Constants.EXTRA_FORCE_SETUP, false)
        val hasConfig = !prefs.getString(PrefsKeys.KEY_ROUTER_HOST, "").isNullOrBlank() &&
            !SecureStore.readPassword(this).isNullOrBlank()

        if (!forceSetup && hasConfig) {
            startActivity(Intent(this, DashboardActivity::class.java))
            finish()
            return
        }

        val scroll = ScrollView(this).apply {
            setBackgroundColor(backgroundColor)
            clipToPadding = false
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(30), dp(22), dp(28))
        }
        scroll.addView(root)
        setContentView(scroll)

        root.addView(label("ROUTER MANAGER", 12, accentColor, true))
        root.addView(label("Connect your router", 27, titleColor, true, 7))
        root.addView(label(
            "Enter the local admin details for your TP-Link router. The connection works directly over your Wi-Fi.",
            14, mutedColor, false, 8
        ))

        val detectedGateway = detectGateway() ?: "192.168.0.1"
        val hostField = field("Router IP address", prefs.getString(PrefsKeys.KEY_ROUTER_HOST, detectedGateway) ?: detectedGateway)
        val userField = field("Router username", prefs.getString(PrefsKeys.KEY_ROUTER_USERNAME, "admin") ?: "admin")
        val passwordField = field("Router admin password", SecureStore.readPassword(this).orEmpty(), password = true)

        root.addView(label("ROUTER ADDRESS", 11, accentColor, true, 24))
        root.addView(hostField, params(top = 7))
        root.addView(label("USERNAME", 11, accentColor, true, 18))
        root.addView(userField, params(top = 7))
        root.addView(label("ADMIN PASSWORD", 11, accentColor, true, 18))
        root.addView(passwordField, params(top = 7))

        root.addView(label(
            "Your password is encrypted on this phone with Android Keystore. It is never uploaded to GitHub or a cloud server.",
            12, mutedColor, false, 15
        ))

        val connectButton = MaterialButton(this).apply {
            text = "Save and open dashboard"
            isAllCaps = false
            textSize = 15f
            cornerRadius = dp(16)
            setTextColor(Color.rgb(8, 20, 30))
            backgroundTintList = android.content.res.ColorStateList.valueOf(accentColor)
        }
        root.addView(connectButton, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(25) })
        root.addView(label("Router Manager • " + BuildConfig.VERSION_NAME, 11, mutedColor, false, 16))

        connectButton.setOnClickListener {
            val host = hostField.text.toString().trim().removePrefix("http://").removePrefix("https://").trimEnd('/')
            val username = userField.text.toString().trim()
            val password = passwordField.text.toString()

            if (host.isBlank() || username.isBlank() || password.isBlank()) {
                Toast.makeText(this, "Enter the router address, username and password.", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            if (!isPrivateRouterAddress(host)) {
                Toast.makeText(this, "Use your router's local private IP, such as 192.168.0.1.", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }

            prefs.edit {
                putString(PrefsKeys.KEY_ROUTER_HOST, host)
                putString(PrefsKeys.KEY_ROUTER_USERNAME, username)
                putString(PrefsKeys.KEY_ROUTER_URL, "http://" + host + "/")
            }
            try {
                SecureStore.savePassword(this, password)
            } catch (error: Exception) {
                Toast.makeText(this, "Could not securely save the password: " + (error.message ?: ""), Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }

            startActivity(Intent(this, DashboardActivity::class.java))
            finish()
        }
    }

    private fun detectGateway(): String? {
        return try {
            val connectivity = getSystemService(CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val network = connectivity?.activeNetwork
                connectivity?.getLinkProperties(network)
                    ?.routes
                    ?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }
                    ?.gateway
                    ?.hostAddress
            } else {
                val wifi = applicationContext.getSystemService(WIFI_SERVICE) as? WifiManager
                @Suppress("DEPRECATION")
                wifi?.dhcpInfo?.gateway?.takeIf { it != 0 }?.let { gateway ->
                    val bytes = ByteBuffer.allocate(4)
                        .order(ByteOrder.LITTLE_ENDIAN)
                        .putInt(gateway)
                        .array()
                    InetAddress.getByAddress(bytes).hostAddress
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun isPrivateRouterAddress(host: String): Boolean {
        if (host.equals("tplinkwifi.net", true)) return true
        return try {
            val address = InetAddress.getByName(host)
            address is Inet4Address && address.isSiteLocalAddress
        } catch (_: Exception) {
            false
        }
    }

    private fun field(hintText: String, value: String, password: Boolean = false): EditText {
        return EditText(this).apply {
            hint = hintText
            setText(value)
            textSize = 15f
            setTextColor(titleColor)
            setHintTextColor(mutedColor)
            setSingleLine(true)
            inputType = if (password) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            } else if (hintText.contains("IP", true)) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            } else {
                InputType.TYPE_CLASS_TEXT
            }
            background = GradientDrawable().apply {
                setColor(panelColor)
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.rgb(38, 54, 78))
            }
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
    }

    private fun label(value: String, size: Int, color: Int, bold: Boolean, top: Int = 0) =
        TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            if (top > 0) setPadding(0, dp(top), 0, 0)
        }

    private fun params(top: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)).apply {
            topMargin = dp(top)
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

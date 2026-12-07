package com.example.routermanager

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Bundle
import android.view.View
import android.webkit.JsResult
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebSettings
import androidx.core.content.edit
import android.widget.ProgressBar
import com.example.routermanager.BaseWebViewActivity
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.floatingactionbutton.FloatingActionButton

class MainActivity : BaseWebViewActivity() {
    private lateinit var progressBar: ProgressBar
    private lateinit var webView: WebView
    private var routerHost: String = ""

    private inner class RouterWebViewClient : WebViewClient() {
        @SuppressLint("WebViewClientOnReceivedSslError")
        override fun onReceivedSslError(
            view: WebView?,
            handler: SslErrorHandler?,
            error: SslError?
        ) {
            // Never bypass certificate validation or persist a trust-all decision.
            handler?.cancel()
            if (!isFinishing) {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle(getString(R.string.ssl_certificate_error_title))
                    .setMessage("The router presented an untrusted HTTPS certificate. Connection blocked for your safety. Use its local HTTP address if supported.")
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
        }

        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val uri = request?.url ?: return true
            val schemeAllowed = uri.scheme.equals("http", true) || uri.scheme.equals("https", true)
            val hostAllowed = uri.host.equals(routerHost, true)
            return !(schemeAllowed && hostAllowed)
        }

        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION")
        override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
            val uri = runCatching { android.net.Uri.parse(url ?: return true) }.getOrNull() ?: return true
            val schemeAllowed = uri.scheme.equals("http", true) || uri.scheme.equals("https", true)
            val hostAllowed = uri.host.equals(routerHost, true)
            return !(schemeAllowed && hostAllowed)
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            progressBar.visibility = View.VISIBLE
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
            progressBar.visibility = View.GONE
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError
        ) {
            super.onReceivedError(view, request, error)
            if (request.isForMainFrame) {
                progressBar.visibility = View.GONE
                showLoadError()
            }
        }

        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION")
        override fun onReceivedError(
            view: WebView?,
            errorCode: Int,
            description: String?,
            failingUrl: String?
        ) {
            super.onReceivedError(view, errorCode, description, failingUrl)
            val currentUrl = view?.url
            if (currentUrl != null && currentUrl == failingUrl) {
                progressBar.visibility = View.GONE
                showLoadError()
            }
        }
    }

    private fun showLoadError() {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.page_load_error_title))
            .setMessage(getString(R.string.page_load_error_message))
            .setPositiveButton(getString(R.string.action_back_to_setup)) { _, _ ->
                val intent = Intent(this, SetupActivity::class.java)
                intent.putExtra(Constants.EXTRA_FORCE_SETUP, true)
                startActivity(intent)
                finish()
            }
            .setCancelable(false)
            .show()
    }
    @SuppressLint("SetJavaScriptEnabled", "ObsoleteSdkInt")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = settingsPrefs
        val routerUrl = prefs.getString(PrefsKeys.KEY_ROUTER_URL, "") ?: ""
        routerHost = android.net.Uri.parse(routerUrl).host.orEmpty()
        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.routerWebView)
        val refreshButton: FloatingActionButton = findViewById(R.id.refreshButton)
        val speedTestButton: FloatingActionButton = findViewById(R.id.speedTestButton)
        val offButton: ExtendedFloatingActionButton = findViewById(R.id.offButton)
        val buttonContainer: View = findViewById(R.id.buttonContainer)
        val toggleFab: FloatingActionButton = findViewById(R.id.toggleFab)
        progressBar = findViewById(R.id.loadingProgress)
        webView.webViewClient = RouterWebViewClient()
        webView.webChromeClient = object : WebChromeClient() {
            override fun onJsAlert(
                view: WebView?,
                url: String?,
                message: String?,
                result: JsResult?
            ): Boolean {
                AlertDialog.Builder(this@MainActivity)
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok) { _, _ -> result?.confirm() }
                    .setCancelable(false)
                    .show()
                return true
            }
            override fun onJsConfirm(
                view: WebView?,
                url: String?,
                message: String?,
                result: JsResult?,
            ): Boolean {
                AlertDialog.Builder(this@MainActivity)
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        result?.confirm()
                    }
                    .setNegativeButton(android.R.string.cancel) { _, _ -> result?.cancel() }
                    .setCancelable(false)
                    .show()
                return true
            }
        }
        applyCommonWebViewSettings(webView)
        if (routerUrl.startsWith("https://")) {
            webView.settings.mixedContentMode =
                WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }

        webView.loadUrl(routerUrl)

        refreshButton.setOnClickListener {
            webView.url?.let { currentUrl -> webView.loadUrl(currentUrl) }
        }

        speedTestButton.setOnClickListener {
            startActivity(Intent(this, SpeedTestActivity::class.java))
        }

        toggleFab.setOnClickListener {
            toggleButtonContainer(buttonContainer, toggleFab)
        }

        offButton.setOnClickListener {
            prefs.edit { clear() }
            startActivity(Intent(this, SetupActivity::class.java))
            finish()
        }
    }

}

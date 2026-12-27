package com.tsun.solardash

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.util.Base64
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebResourceRequest
import android.webkit.WebViewClient
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : Activity() {

    private lateinit var web: WebView
    private var chooser: ValueCallback<Array<Uri>>? = null
    private var geoCallback: GeolocationPermissions.Callback? = null
    private var geoOrigin: String? = null

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (!this::web.isInitialized) { super.onBackPressed(); return }
        web.evaluateJavascript("(window.appBack&&window.appBack())?'1':'0'") { r ->
            if (r == null || !r.contains("1")) { if (web.canGoBack()) web.goBack() else finish() }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        setContentView(web)

        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        @Suppress("DEPRECATION")
        web.settings.databaseEnabled = true
        web.settings.setGeolocationEnabled(true)
        // Follow the phone's font size only up to +15%, so large-font phones keep the layout readable
        val fs = resources.configuration.fontScale
        web.settings.textZoom = (minOf(maxOf(fs, 0.9f), 1.15f) * 100).toInt()
        web.setBackgroundColor(0xFF0D1020.toInt())
        // Lock the page down: only the app's own page may run, it cannot read other files,
        // and links to other sites open in the browser instead of inside the app.
        web.settings.allowContentAccess = false
        @Suppress("DEPRECATION")
        web.settings.allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        web.settings.allowUniversalAccessFromFileURLs = false
        web.settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
        web.settings.setSupportMultipleWindows(false)
        web.addJavascriptInterface(Bridge(), "AndroidBridge")
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                if (u.scheme == "file" && u.path?.startsWith("/android_asset/") == true) return false
                if (u.scheme == "https") {
                    try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (_: Exception) {}
                }
                return true
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams
            ): Boolean {
                chooser?.onReceiveValue(null)
                chooser = callback
                val pick = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                @Suppress("DEPRECATION")
                startActivityForResult(Intent.createChooser(pick, "Select backup file"), REQ_FILES)
                return true
            }

            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                    callback.invoke(origin, true, false)
                } else {
                    geoCallback = callback
                    geoOrigin = origin
                    requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION), REQ_GEO)
                }
            }
        }
        web.loadUrl("file:///android_asset/index.html")
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_GEO) {
            val ok = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            geoCallback?.invoke(geoOrigin, ok, false)
            geoCallback = null
        }
    }

    override fun onResume() {
        super.onResume()
        if (this::web.isInitialized) web.evaluateJavascript("window.__resume && window.__resume()", null)
    }

    override fun onStop() {
        super.onStop()
        // keep page timers running in the background so readings continue
        web.resumeTimers()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQ_FILES) {
            chooser?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data))
            chooser = null
        } else {
            @Suppress("DEPRECATION")
            super.onActivityResult(requestCode, resultCode, data)
        }
    }

    private fun js(code: String) = runOnUiThread { web.evaluateJavascript(code, null) }

    private fun done(id: String, code: Int, bytes: ByteArray, err: String?) {
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val e = if (err == null) "null" else JSONObject.quote(err)
        js("window.__nativeDone(${JSONObject.quote(id)},$code,${JSONObject.quote(b64)},$e)")
    }

    // The app talks only to these servers (TSUN cloud, Proergy cloud, weather and place search).
    private val okHosts = listOf("talent-monitoring.com", "proergypower.com", "open-meteo.com", "nominatim.openstreetmap.org")
    private fun allowed(url: String): Boolean = try {
        val u = URL(url)
        u.protocol == "https" && okHosts.any { u.host == it || u.host.endsWith(".$it") }
    } catch (_: Exception) { false }

    inner class Bridge {
        // Native HTTP so the TSUN cloud can be reached without browser cross-origin limits
        @JavascriptInterface
        fun http(id: String, url: String, method: String, headersJson: String, body: String) {
            if (!allowed(url)) { done(id, 0, ByteArray(0), "blocked: only the solar servers are allowed"); return }
            Thread {
                try {
                    val c = URL(url).openConnection() as HttpURLConnection
                    c.connectTimeout = 20000
                    c.readTimeout = 45000
                    c.requestMethod = method
                    c.setRequestProperty("User-Agent", "TsunSolar/1.0 (Android)")
                    val h = JSONObject(headersJson)
                    val keys = h.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        c.setRequestProperty(k, h.getString(k))
                    }
                    if (body.isNotEmpty() && method != "GET") {
                        c.doOutput = true
                        c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    }
                    val code = c.responseCode
                    val stream = if (code >= 400) c.errorStream else c.inputStream
                    val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
                    done(id, code, bytes, null)
                } catch (e: Exception) {
                    done(id, 0, ByteArray(0), e.message ?: e.javaClass.simpleName)
                }
            }.start()
        }

        @JavascriptInterface
        fun keepAlive(on: Boolean) {
            runOnUiThread {
                val svc = Intent(this@MainActivity, MonitorService::class.java)
                if (on) {
                    if (Build.VERSION.SDK_INT >= 33 &&
                        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) {
                        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTE)
                    }
                    try {
                        startForegroundService(svc)
                    } catch (_: Exception) {
                    }
                } else {
                    stopService(svc)
                }
            }
        }

        @JavascriptInterface
        fun batteryExempt() {
            runOnUiThread {
                try {
                    val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                    if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                        startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    }
                } catch (_: Exception) {
                }
            }
        }

        @JavascriptInterface
        fun widgetData(pv: String, kwh: String, line: String) {
            try {
                getSharedPreferences("tsun_widget", Context.MODE_PRIVATE).edit()
                    .putString("pv", pv).putString("soc", kwh).putString("line", line).apply()
                SolarWidget.refresh(applicationContext)
            } catch (_: Exception) {
            }
        }

        @JavascriptInterface
        fun notify(title: String, text: String) {
            runOnUiThread {
                try {
                    if (Build.VERSION.SDK_INT >= 33 &&
                        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) {
                        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTE)
                        return@runOnUiThread
                    }
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.createNotificationChannel(NotificationChannel("alerts", "Alerts", NotificationManager.IMPORTANCE_HIGH))
                    val open = PendingIntent.getActivity(
                        this@MainActivity, 1, Intent(this@MainActivity, MainActivity::class.java),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                    val n = Notification.Builder(this@MainActivity, "alerts")
                        .setContentTitle(title)
                        .setContentText(text)
                        .setStyle(Notification.BigTextStyle().bigText(text))
                        .setContentIntent(open)
                        .setSmallIcon(android.R.drawable.stat_notify_sync)
                        .setAutoCancel(true)
                        .build()
                    nm.notify((System.currentTimeMillis() % 100000).toInt() + 10, n)
                } catch (_: Exception) {
                }
            }
        }

        @JavascriptInterface
        fun shareImage(b64: String, name: String, text: String) {
            Thread {
                try {
                    val uri = writeShare(b64, name)
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = if (name.endsWith(".gif")) "image/gif" else "image/png"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_TEXT, text)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runOnUiThread {
                        try {
                            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("Solar summary", text))
                        } catch (_: Exception) {
                        }
                        startActivity(Intent.createChooser(send, "Share daily summary"))
                    }
                } catch (_: Exception) {
                }
            }.start()
        }

        @JavascriptInterface
        fun shareFile(b64: String, name: String, mime: String) {
            Thread {
                try {
                    val uri = writeShare(b64, name)
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = mime
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, name)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runOnUiThread { startActivity(Intent.createChooser(send, "Save or send")) }
                } catch (_: Exception) {
                }
            }.start()
        }

        @JavascriptInterface
        fun shareText(text: String, whatsapp: Boolean) {
            runOnUiThread {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                if (whatsapp) {
                    try {
                        startActivity(Intent(send).setPackage("com.whatsapp"))
                        return@runOnUiThread
                    } catch (_: Exception) {
                    }
                }
                startActivity(Intent.createChooser(send, "Share"))
            }
        }
    }

    private fun writeShare(b64: String, name: String): Uri {
        val dir = File(cacheDir, "share").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        File(dir, safe).writeBytes(Base64.decode(b64, Base64.DEFAULT))
        return Uri.parse("content://$packageName.shareprovider/$safe")
    }

    companion object {
        private const val REQ_FILES = 1
        private const val REQ_GEO = 2
        private const val REQ_NOTE = 3
    }
}

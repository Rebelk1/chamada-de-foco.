package br.foco.chamada

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject

class MainActivity : ComponentActivity() {

    private lateinit var web: WebView
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var multiple = false

    private val pickAudio = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val cb = fileCallback
        fileCallback = null
        if (cb == null) return@registerForActivityResult
        if (uris.isNullOrEmpty()) cb.onReceiveValue(null)
        else cb.onReceiveValue(if (multiple) uris.toTypedArray() else arrayOf(uris[0]))
    }

    private val askNotif = registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.databaseEnabled = true
        web.settings.mediaPlaybackRequiresUserGesture = false
        web.setBackgroundColor(0xFFF6F3EE.toInt())
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                if (u.host == "appassets.androidplatform.net") return false
                try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (e: Exception) { }
                return true
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView, callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                multiple = params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
                return try {
                    pickAudio.launch(arrayOf("audio/*"))
                    true
                } catch (e: Exception) {
                    fileCallback = null
                    false
                }
            }
        }
        web.addJavascriptInterface(Bridge(), "Android")
        setContentView(web)
        web.loadUrl("https://appassets.androidplatform.net/assets/index.html")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (web.canGoBack()) web.goBack() else moveTaskToBack(true)
            }
        })

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        Scheduler.rescheduleAll(this)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        if (::web.isInitialized) web.evaluateJavascript("window.onNative&&window.onNative()", null)
    }

    private fun perms(): JSONObject {
        val notif = NotificationManagerCompat.from(this).areNotificationsEnabled()
        val exact = if (Build.VERSION.SDK_INT >= 31) getSystemService(AlarmManager::class.java).canScheduleExactAlarms() else true
        val full = if (Build.VERSION.SDK_INT >= 34) getSystemService(NotificationManager::class.java).canUseFullScreenIntent() else true
        val battery = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        return JSONObject().put("notif", notif).put("exact", exact).put("full", full).put("battery", battery)
    }

    private fun openPerm(which: String) {
        val pkg = Uri.parse("package:$packageName")
        val intent = when (which) {
            "notif" -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            "exact" -> if (Build.VERSION.SDK_INT >= 31) Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg) else null
            "full" -> if (Build.VERSION.SDK_INT >= 34) Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg) else null
            "battery" -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg)
            else -> null
        } ?: Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
        try {
            startActivity(intent)
        } catch (e: Exception) {
            try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)) } catch (x: Exception) { }
        }
    }

    inner class Bridge {
        @JavascriptInterface
        fun sync(json: String) {
            Store.saveData(this@MainActivity, json)
            Scheduler.rescheduleAll(this@MainActivity)
        }

        @JavascriptInterface
        fun saveAudio(key: String, b64: String): Boolean = try {
            Store.audioFile(this@MainActivity, key).writeBytes(Base64.decode(b64, Base64.DEFAULT))
            true
        } catch (e: Exception) { false }

        /** Duração em ms se o Android consegue tocar o arquivo; 0 ou menos se não consegue. */
        @JavascriptInterface
        fun checkAudio(key: String): Int {
            val f = Store.audioFile(this@MainActivity, key)
            if (!f.exists() || f.length() == 0L) return -2
            val mp = android.media.MediaPlayer()
            return try {
                mp.setDataSource(f.path)
                mp.prepare()
                maxOf(1, mp.duration)
            } catch (e: Exception) {
                -1
            } finally {
                try { mp.release() } catch (x: Exception) { }
            }
        }

        @JavascriptInterface
        fun hasAudio(key: String): Boolean = Store.audioFile(this@MainActivity, key).let { it.exists() && it.length() > 0 }

        @JavascriptInterface
        fun deleteAudio(key: String) {
            try { Store.audioFile(this@MainActivity, key).delete() } catch (e: Exception) { }
        }

        @JavascriptInterface
        fun test(id: String) {
            RingService.start(this@MainActivity, id, test = true)
            runOnUiThread {
                startActivity(
                    Intent(this@MainActivity, CallActivity::class.java)
                        .putExtra("id", id).putExtra("test", true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }

        @JavascriptInterface
        fun getLog(): String = Store.logJson(this@MainActivity)

        @JavascriptInterface
        fun perms(): String = this@MainActivity.perms().toString()

        @JavascriptInterface
        fun openPerm(which: String) {
            runOnUiThread {
                if (which == "notif" && Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                    shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
                ) {
                    askNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    openPerm(which)
                }
            }
        }
    }
}

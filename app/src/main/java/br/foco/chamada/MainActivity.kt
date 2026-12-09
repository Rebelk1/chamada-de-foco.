package br.foco.chamada

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.webkit.WebViewAssetLoader
import com.google.common.util.concurrent.ListenableFuture
import org.json.JSONArray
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

    /* ---------- Alta Performance: biblioteca e player ---------- */
    private val pickMedia = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNullOrEmpty()) { jsMedia(0, JSONArray()); return@registerForActivityResult }
        Thread {
            val errs = JSONArray()
            var ok = 0
            for (u in uris) {
                val e = MediaLib.add(this, u)
                if (e == null) ok++ else errs.put(e)
            }
            runOnUiThread { jsMedia(ok, errs) }
        }.start()
    }

    private fun jsMedia(added: Int, errs: JSONArray) {
        val j = JSONObject().put("added", added).put("errors", errs).toString()
        if (::web.isInitialized) web.evaluateJavascript("window.onMedia&&window.onMedia($j)", null)
    }

    private var ctrlFuture: ListenableFuture<MediaController>? = null
    private var ctrl: MediaController? = null
    @Volatile private var playerJson = "{}"
    @Volatile private var startTab: String? = null
    private val ui = Handler(Looper.getMainLooper())
    private val poll = object : Runnable {
        override fun run() {
            playerJson = stateOf(ctrl)
            ui.postDelayed(this, 400)
        }
    }

    private fun stateOf(p: Player?): String {
        if (p == null) return "{}"
        val dur = p.duration
        return JSONObject()
            .put("id", p.currentMediaItem?.mediaId ?: "")
            .put("title", p.mediaMetadata.title?.toString() ?: "")
            .put("playing", p.isPlaying)
            .put("buffering", p.playbackState == Player.STATE_BUFFERING)
            .put("pos", p.currentPosition)
            .put("dur", if (dur == C.TIME_UNSET) -1 else dur)
            .put("repeat", p.repeatMode)
            .put("shuffle", p.shuffleModeEnabled)
            .put("speed", p.playbackParameters.speed.toDouble())
            .put("count", p.mediaItemCount)
            .toString()
    }

    private fun connectPlayer() {
        if (ctrlFuture != null) return
        val f = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlayerService::class.java))).buildAsync()
        ctrlFuture = f
        f.addListener({ try { ctrl = f.get() } catch (e: Exception) { ctrlFuture = null } }, ContextCompat.getMainExecutor(this))
    }

    private fun withPlayer(block: (MediaController) -> Unit) {
        runOnUiThread {
            val c = ctrl
            if (c != null) { try { block(c) } catch (e: Exception) { } }
            else {
                connectPlayer()
                ctrlFuture?.addListener({ ctrl?.let { try { block(it) } catch (e: Exception) { } } }, ContextCompat.getMainExecutor(this))
            }
        }
    }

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
        startTab = intent?.getStringExtra("tab")
        connectPlayer()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("tab")?.let { t -> web.evaluateJavascript("window.showTabExt&&window.showTabExt('$t')", null) }
    }

    override fun onStart() {
        super.onStart()
        connectPlayer()
        ui.removeCallbacks(poll)
        ui.post(poll)
    }

    override fun onStop() {
        ui.removeCallbacks(poll)
        super.onStop()
    }

    override fun onDestroy() {
        ctrlFuture?.let { MediaController.releaseFuture(it) }
        ctrlFuture = null
        ctrl = null
        super.onDestroy()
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
        fun initialTab(): String { val t = startTab ?: ""; startTab = null; return t }

        @JavascriptInterface
        fun mediaList(): String = MediaLib.list(this@MainActivity).toString()

        @JavascriptInterface
        fun mediaPick() {
            runOnUiThread {
                try { pickMedia.launch(arrayOf("audio/*", "video/*")) } catch (e: Exception) { jsMedia(0, JSONArray().put("Não consegui abrir o seletor de arquivos.")) }
            }
        }

        @JavascriptInterface
        fun mediaRemove(id: String) {
            MediaLib.remove(this@MainActivity, id)
            withPlayer { p ->
                for (i in p.mediaItemCount - 1 downTo 0) if (p.getMediaItemAt(i).mediaId == id) p.removeMediaItem(i)
            }
        }

        @JavascriptInterface
        fun mediaRename(id: String, name: String) { MediaLib.rename(this@MainActivity, id, name) }

        @JavascriptInterface
        fun playerPlay(id: String) {
            withPlayer { p ->
                if (p.currentMediaItem?.mediaId == id && p.mediaItemCount > 0) {
                    if (p.isPlaying) p.pause() else { if (p.playbackState == Player.STATE_ENDED) p.seekTo(0); p.play() }
                } else {
                    val items = MediaLib.mediaItems(this@MainActivity)
                    val idx = items.indexOfFirst { it.mediaId == id }
                    if (idx >= 0) {
                        p.setMediaItems(items, idx, 0)
                        p.prepare()
                        p.play()
                    }
                }
            }
        }

        @JavascriptInterface
        fun playerToggle() { withPlayer { p -> if (p.isPlaying) p.pause() else { if (p.playbackState == Player.STATE_ENDED) p.seekTo(0); p.play() } } }

        @JavascriptInterface
        fun playerNext() { withPlayer { p -> if (p.hasNextMediaItem()) p.seekToNextMediaItem() } }

        @JavascriptInterface
        fun playerPrev() { withPlayer { p -> if (p.currentPosition > 3000 || !p.hasPreviousMediaItem()) p.seekTo(0) else p.seekToPreviousMediaItem() } }

        @JavascriptInterface
        fun playerSeek(ms: Double) { withPlayer { p -> p.seekTo(ms.toLong()) } }

        @JavascriptInterface
        fun playerRepeat(mode: Int) { withPlayer { p -> p.repeatMode = mode } }

        @JavascriptInterface
        fun playerShuffle(on: Boolean) { withPlayer { p -> p.shuffleModeEnabled = on } }

        @JavascriptInterface
        fun playerSpeed(s: Double) { withPlayer { p -> p.playbackParameters = PlaybackParameters(s.toFloat()) } }

        @JavascriptInterface
        fun playerStop() { withPlayer { p -> p.stop(); p.clearMediaItems() } }

        @JavascriptInterface
        fun playerState(): String = playerJson

        @JavascriptInterface
        fun openVideo() {
            runOnUiThread { startActivity(Intent(this@MainActivity, VideoActivity::class.java)) }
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

package br.foco.chamada

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject
import java.lang.ref.WeakReference

/** Tela de chamada recebida / em andamento, também sobre a tela bloqueada. */
class CallActivity : ComponentActivity() {

    companion object {
        private var current: WeakReference<CallActivity>? = null
        fun closeAll() {
            current?.get()?.let { a -> a.runOnUiThread { a.finishAndRemoveTask() } }
        }
    }

    private lateinit var web: WebView
    private var id = ""
    private var test = false
    private var answerNow = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = WeakReference(this)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        readIntent()

        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.mediaPlaybackRequiresUserGesture = false
        web.setBackgroundColor(0xFF16181C.toInt())
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(request.url)
        }
        web.addJavascriptInterface(Bridge(), "Call")
        setContentView(web)
        web.loadUrl("https://appassets.androidplatform.net/assets/call.html")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { /* como numa chamada real: voltar não encerra */ }
        })
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readIntent()
        if (answerNow) web.evaluateJavascript("window.answer&&window.answer()", null)
    }

    private fun readIntent() {
        id = intent.getStringExtra("id") ?: id
        test = intent.getBooleanExtra("test", test)
        answerNow = intent.getBooleanExtra("answer", false)
    }

    private fun dismissKeyguard() {
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                getSystemService(KeyguardManager::class.java)?.requestDismissKeyguard(this, null)
            } catch (e: Exception) { }
        }
    }

    override fun onDestroy() {
        if (current?.get() === this) current = null
        super.onDestroy()
    }

    inner class Bridge {
        @JavascriptInterface
        fun info(): String {
            val it = Store.item(this@CallActivity, id)
            return JSONObject()
                .put("name", it?.optString("name")?.ifBlank { "Celular" } ?: "Celular")
                .put("label", it?.optString("label") ?: "")
                .put("answer", answerNow)
                .put("ringing", RingService.state == "ringing")
                .toString()
        }

        @JavascriptInterface
        fun answer() { RingService.send(this@CallActivity, RingService.ANSWER) }

        @JavascriptInterface
        fun replay() { RingService.send(this@CallActivity, RingService.REPLAY) }

        @JavascriptInterface
        fun decline() {
            RingService.send(this@CallActivity, RingService.DECLINE)
            runOnUiThread { finishAndRemoveTask() }
        }

        @JavascriptInterface
        fun end() { RingService.send(this@CallActivity, RingService.END) }

        /** Depois de desligar: "voltei" ou "adiou" (me liga em 10 min). */
        @JavascriptInterface
        fun result(r: String) {
            if (!test) {
                Store.setLastResult(this@CallActivity, r)
                if (r == "adiou") Scheduler.snooze(this@CallActivity, id, 10)
            }
            runOnUiThread {
                if (r == "voltei") dismissKeyguard()
                finishAndRemoveTask()
            }
        }
    }
}

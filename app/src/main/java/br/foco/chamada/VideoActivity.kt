package br.foco.chamada

import android.content.ComponentName
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import com.google.common.util.concurrent.ListenableFuture

/** Vídeo em tela cheia. Ao sair ou bloquear a tela, o som continua no PlayerService. */
@OptIn(UnstableApi::class)
class VideoActivity : ComponentActivity() {
    private lateinit var view: PlayerView
    private var future: ListenableFuture<MediaController>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        view = PlayerView(this)
        view.setBackgroundColor(Color.BLACK)
        view.useController = true
        view.setShowNextButton(true)
        view.setShowPreviousButton(true)
        view.keepScreenOn = true
        setContentView(view)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onStart() {
        super.onStart()
        val f = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlayerService::class.java))).buildAsync()
        future = f
        f.addListener({
            try { view.player = f.get() } catch (e: Exception) { }
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onStop() {
        view.player = null
        future?.let { MediaController.releaseFuture(it) }
        future = null
        super.onStop()
    }
}

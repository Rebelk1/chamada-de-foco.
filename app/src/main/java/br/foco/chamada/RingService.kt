package br.foco.chamada

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.util.Locale

/** Toca a chamada: toque + vibração, depois o recado ao atender. */
class RingService : Service() {

    companion object {
        const val CHANNEL = "chamadas"
        const val NOTIF_ID = 7
        const val START = "START"
        const val ANSWER = "ANSWER"
        const val REPLAY = "REPLAY"
        const val DECLINE = "DECLINE"
        const val END = "END"
        const val SPEAKER = "SPEAKER"

        fun start(c: Context, id: String, test: Boolean) {
            val i = Intent(c, RingService::class.java).setAction(START).putExtra("id", id).putExtra("test", test)
            ContextCompat.startForegroundService(c, i)
        }

        fun send(c: Context, action: String, on: Boolean = false) {
            try {
                c.startService(Intent(c, RingService::class.java).setAction(action).putExtra("on", on))
            } catch (e: Exception) { }
        }

        var state: String = "idle"
    }

    private val handler = Handler(Looper.getMainLooper())
    private var item: JSONObject? = null
    private var test = false
    private var ringer: MediaPlayer? = null
    private var msg: MediaPlayer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeak: String? = null
    private var wake: PowerManager.WakeLock? = null
    private var speakerOn = false
    private var focus: AudioFocusRequest? = null

    /** Pausa a música/vídeo da Alta Performance enquanto a chamada toca; ela volta sozinha depois. */
    private fun takeFocus() {
        val am = getSystemService(AudioManager::class.java) ?: return
        try {
            val f = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                ).build()
            am.requestAudioFocus(f)
            focus = f
        } catch (e: Exception) { }
    }

    private fun dropFocus() {
        val am = getSystemService(AudioManager::class.java) ?: return
        try { focus?.let { am.abandonAudioFocusRequest(it) } } catch (e: Exception) { }
        focus = null
    }

    /** O recado repete, com uma pausa curta, até a pessoa desligar. */
    private val repeat = Runnable { if (state == "incall") playMsg() }
    private fun scheduleRepeat() { handler.removeCallbacks(repeat); handler.postDelayed(repeat, 1500) }

    /** Como numa ligação: recado no fone de ouvido do celular; viva-voz só se pedir. */
    @Suppress("DEPRECATION")
    private fun route() {
        val am = getSystemService(AudioManager::class.java) ?: return
        try {
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= 31) {
                val want = if (speakerOn) AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                val devs = am.availableCommunicationDevices
                val headset = devs.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                        (Build.VERSION.SDK_INT >= 33 && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
                }
                val dev = if (!speakerOn && headset != null) headset else devs.firstOrNull { it.type == want }
                if (dev != null) am.setCommunicationDevice(dev)
            } else {
                am.isSpeakerphoneOn = speakerOn
            }
        } catch (e: Exception) { }
    }

    @Suppress("DEPRECATION")
    private fun resetRoute() {
        val am = getSystemService(AudioManager::class.java) ?: return
        try {
            if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice()
            else am.isSpeakerphoneOn = false
            am.mode = AudioManager.MODE_NORMAL
        } catch (e: Exception) { }
    }

    private val voiceAttrs: AudioAttributes
        get() = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

    private val missed = Runnable {
        if (state == "ringing") {
            stopRing()
            item?.let {
                if (!test) {
                    Store.log(this, it.optString("label"), "adiou")
                    Scheduler.snooze(this, it.optString("id"), 5)
                }
            }
            CallActivity.closeAll()
            finish()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            START -> {
                val id = intent.getStringExtra("id") ?: ""
                val it = Store.item(this, id)
                if (it == null) { finish(); return START_NOT_STICKY }
                stopRing(); stopMsg()
                item = it
                test = intent.getBooleanExtra("test", false)
                state = "ringing"
                speakerOn = false
                goForeground(it)
                takeFocus()
                try {
                    val pm = getSystemService(PowerManager::class.java)
                    wake?.let { w -> if (w.isHeld) w.release() }
                    wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "foco:ring").apply { acquire(5 * 60_000L) }
                } catch (e: Exception) { }
                startRing(it)
                handler.removeCallbacks(missed)
                handler.postDelayed(missed, 90_000)
            }
            ANSWER -> {
                handler.removeCallbacks(missed)
                stopRing()
                state = "incall"
                playMsg()
            }
            REPLAY -> playMsg()
            SPEAKER -> {
                speakerOn = intent.getBooleanExtra("on", false)
                route()
            }
            DECLINE -> {
                handler.removeCallbacks(missed)
                stopRing(); stopMsg()
                item?.let {
                    if (!test) {
                        Store.log(this, it.optString("label"), "adiou")
                        Scheduler.snooze(this, it.optString("id"), 5)
                    }
                }
                CallActivity.closeAll()
                finish()
            }
            END -> {
                handler.removeCallbacks(missed)
                stopRing(); stopMsg()
                item?.let { if (!test) Store.log(this, it.optString("label"), "atendeu") }
                finish()
            }
            else -> if (state == "idle") finish()
        }
        return START_NOT_STICKY
    }

    private fun goForeground(it: JSONObject) {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            val ch = NotificationChannel(CHANNEL, "Chamadas de foco", NotificationManager.IMPORTANCE_HIGH)
            ch.setSound(null, null)
            ch.enableVibration(false)
            ch.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            nm.createNotificationChannel(ch)
        }
        val id = it.optString("id")
        val callIntent = Intent(this, CallActivity::class.java)
            .putExtra("id", id).putExtra("test", test)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        val full = PendingIntent.getActivity(this, 1, callIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val answerIntent = Intent(callIntent).putExtra("answer", true)
        val answer = PendingIntent.getActivity(this, 2, answerIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val decline = PendingIntent.getService(
            this, 3, Intent(this, RingService::class.java).setAction(DECLINE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val name = it.optString("name").ifBlank { "Celular" }
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(name)
            .setContentText("Chamada recebida")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(full)
            .setFullScreenIntent(full, true)
            .addAction(0, "Recusar", decline)
            .addAction(0, "Atender", answer)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun startRing(it: JSONObject) {
        val ring = Store.ring(this).ifBlank { it.optString("ring", "sistema") }
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val mp = MediaPlayer()
        try {
            mp.setAudioAttributes(attrs)
            when {
                ring.startsWith("a:") && Store.libFile(this, ring.substring(2)) != null ->
                    mp.setDataSource(Store.libFile(this, ring.substring(2))!!.path)
                ring == "sistema" -> {
                    val uri = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_RINGTONE)
                        ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                    mp.setDataSource(this, uri)
                }
                else -> setRaw(mp, ring)
            }
            mp.isLooping = true
            mp.prepare()
            mp.start()
            ringer = mp
        } catch (e: Exception) {
            try { mp.release() } catch (x: Exception) { }
            try {
                val fb = MediaPlayer()
                fb.setAudioAttributes(attrs)
                setRaw(fb, "classico")
                fb.isLooping = true
                fb.prepare()
                fb.start()
                ringer = fb
            } catch (x: Exception) { }
        }
        vibrate(true)
    }

    private fun setRaw(mp: MediaPlayer, name: String) {
        val res = when (name) {
            "suave" -> R.raw.suave
            "urgente" -> R.raw.urgente
            else -> R.raw.classico
        }
        resources.openRawResourceFd(res).use { fd -> mp.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length) }
    }

    private fun vibrator(): Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) getSystemService(VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") getSystemService(Vibrator::class.java)

    private fun vibrate(on: Boolean) {
        try {
            val v = vibrator() ?: return
            if (on) v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 900, 700), 0)) else v.cancel()
        } catch (e: Exception) { }
    }

    private fun stopRing() {
        try { ringer?.stop() } catch (e: Exception) { }
        try { ringer?.release() } catch (e: Exception) { }
        ringer = null
        vibrate(false)
    }

    private fun stopMsg() {
        handler.removeCallbacks(repeat)
        try { msg?.stop() } catch (e: Exception) { }
        try { msg?.release() } catch (e: Exception) { }
        msg = null
        try { tts?.stop() } catch (e: Exception) { }
    }

    private fun playMsg() {
        val it = item ?: return
        stopMsg()
        route()
        val file = Store.libFile(this, it.optString("audio"))
        if (file != null) {
            try {
                val mp = MediaPlayer()
                mp.setAudioAttributes(voiceAttrs)
                mp.setDataSource(file.path)
                mp.setOnCompletionListener { if (state == "incall") scheduleRepeat() }
                mp.prepare()
                mp.start()
                msg = mp
                return
            } catch (e: Exception) { }
        }
        val text = it.optString("text").ifBlank { "Hora de: " + it.optString("label") + ". Volta para o plano." }
        speak(text)
    }

    private fun speak(text: String) {
        if (tts == null) {
            pendingSpeak = text
            tts = TextToSpeech(this) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    try { tts?.language = Locale("pt", "BR") } catch (e: Exception) { }
                    try { tts?.setAudioAttributes(voiceAttrs) } catch (e: Exception) { }
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) { handler.post { if (state == "incall") scheduleRepeat() } }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {}
                    })
                    pendingSpeak?.let { s -> tts?.speak(s, TextToSpeech.QUEUE_FLUSH, null, "msg") }
                    pendingSpeak = null
                }
            }
        } else if (ttsReady) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "msg")
        } else {
            pendingSpeak = text
        }
    }

    private fun finish() {
        resetRoute()
        dropFocus()
        state = "idle"
        handler.removeCallbacks(missed)
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
        stopSelf()
    }

    override fun onDestroy() {
        state = "idle"
        handler.removeCallbacks(missed)
        stopRing(); stopMsg()
        resetRoute()
        dropFocus()
        try { tts?.shutdown() } catch (e: Exception) { }
        tts = null
        try { wake?.let { if (it.isHeld) it.release() } } catch (e: Exception) { }
        super.onDestroy()
    }
}

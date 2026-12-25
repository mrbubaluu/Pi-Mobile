package dev.pimobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/** Keeps an explicitly started microphone session alive while the activity is not visible. */
class VoiceService : Service() {
    companion object {
        private const val CHANNEL = "voice_capture"
        private const val ID = 1802
        private const val STOP = "dev.pimobile.voice.STOP"
        private const val MUTE = "dev.pimobile.voice.MUTE"
        private var owner: Chat? = null
        private var pending: (() -> Unit)? = null
        private var instance: VoiceService? = null

        fun begin(chat: Chat, start: () -> Unit): Boolean {
            if (owner != null) return false
            owner = chat
            pending = start
            return try {
                ContextCompat.startForegroundService(chat.getApplication(), Intent(chat.getApplication(), VoiceService::class.java))
                true
            } catch (_: Exception) {
                owner = null
                pending = null
                false
            }
        }

        fun finish(chat: Chat) {
            if (owner !== chat) return
            owner = null
            pending = null
            chat.getApplication<android.app.Application>().stopService(Intent(chat.getApplication(), VoiceService::class.java))
        }

        fun refresh(chat: Chat) {
            if (owner === chat) instance?.showNotification()
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Llamada y dictado", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val chat = owner
        if (chat == null) { stopSelf(); return START_NOT_STICKY }
        try {
            startForeground(ID, notification())
        } catch (_: Exception) {
            owner = null
            pending = null
            chat.endCall()
            chat.stopRecording(false)
            chat.notice = "No se pudo mantener activo el micrófono en segundo plano"
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            STOP -> {
                if (chat.call != null) chat.endCall() else chat.stopRecording(true)
            }
            MUTE -> chat.call?.let { it.setMuted(!it.muted) }
            else -> {
                if (wakeLock == null) {
                    wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
                        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PiMobile:voice").also { it.acquire(3 * 60 * 60 * 1000L) }
                }
                val start = pending
                pending = null
                if (runCatching { start?.invoke() }.isFailure) {
                    chat.endCall()
                    chat.stopRecording(false)
                    chat.notice = "No se pudo iniciar el micrófono"
                }
                if (owner === chat && chat.call == null && !chat.recording) finish(chat)
                else if (owner === chat) showNotification()
            }
        }
        return START_NOT_STICKY
    }

    private fun action(action: String, request: Int): PendingIntent = PendingIntent.getService(
        this, request, Intent(this, VoiceService::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun notification(): Notification {
        val chat = owner
        val call = chat?.call
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(if (call != null) "Llamada con Pi" else "Dictado de Pi")
            .setContentText(if (call?.muted == true) "En silencio; el micrófono sigue activo" else "Micrófono activo")
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, if (call != null) "Colgar" else "Terminar dictado", action(STOP, 1))
        if (call != null) builder.addAction(0, if (call.muted) "Activar" else "Silenciar", action(MUTE, 2))
        return builder.build()
    }

    private fun showNotification() {
        getSystemService(NotificationManager::class.java).notify(ID, notification())
    }

    override fun onDestroy() {
        instance = null
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        val chat = owner
        owner = null
        pending = null
        if (chat != null) {
            chat.endCall()
            chat.stopRecording(false)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

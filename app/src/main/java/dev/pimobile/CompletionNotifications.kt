package dev.pimobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal object CompletionNotifications {
    const val ACTION_OPEN = "dev.pimobile.OPEN_COMPLETED_CHAT"
    const val PREF = "completionNotifications"
    private const val CURSOR = "completionCursor"
    private const val CHANNEL = "chat-completions"
    private const val JOB_ID = 7178
    private val cursorPattern = Regex("[a-f0-9-]{36}:[0-9]{1,16}")
    private val lock = Mutex()
    // Set only while MainActivity is visible. Read and invoked on the main thread.
    var visibleChat: (() -> Chat?)? = null

    fun validCursor(value:String) = cursorPattern.matches(value)
    fun enable(vault:Vault,cursor:String?) {
        vault.prefs.edit().putBoolean(PREF,cursor!=null).putString(CURSOR,cursor).apply()
    }

    fun schedule(context:Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        val enabled = loadProfiles(context).any { Vault(context,it.id).prefs.getBoolean(PREF,false) }
        if (!enabled) scheduler.cancel(JOB_ID)
        else if (scheduler.getPendingJob(JOB_ID)==null) {
            scheduler.schedule(JobInfo.Builder(JOB_ID,ComponentName(context,CompletionJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(TimeUnit.MINUTES.toMillis(15)).setPersisted(true).build())
        }
    }

    suspend fun refresh(context:Context,profile:ServerProfile,client:OkHttpClient?=null) = lock.withLock {
        val vault = Vault(context,profile.id)
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!vault.prefs.getBoolean(PREF,false) || !manager.areNotificationsEnabled()) return@withLock
        val cursor = vault.prefs.getString(CURSOR,"").orEmpty()
        if (!validCursor(cursor) || profile.cert.isBlank()) return@withLock
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val token = vault.read() ?: return@runCatching null
                val request = Request.Builder().url("https://${profile.host}/v1/completions?after=$cursor")
                    .header("Authorization","Bearer $token").build()
                val call=(client ?: pinnedClient(profile.cert)).newCall(request)
                call.timeout().timeout(9,TimeUnit.SECONDS)
                call.execute().use { if (it.isSuccessful) JSONObject(it.body!!.string()) else null }
            }.getOrNull()
        } ?: return@withLock
        deliver(context,profile,cursor,result)
    }

    internal fun deliver(context:Context,profile:ServerProfile,expectedCursor:String,result:JSONObject) {
        val vault = Vault(context,profile.id)
        val manager = context.getSystemService(NotificationManager::class.java)
        // Unlinking or toggling notifications during the request invalidates it.
        if (!vault.prefs.getBoolean(PREF,false) || vault.prefs.getString(CURSOR,null)!=expectedCursor ||
            !manager.areNotificationsEnabled()) return
        val next = result.str("cursor")
        if (!validCursor(next) || next==expectedCursor) return
        val chat = visibleChat?.invoke()
        for (item in result.objects("items")) {
            if (chat?.server?.id==profile.id && chat.current==item.str("id") &&
                chat.ready && !chat.pickServer && chat.sheet.isEmpty() && chat.dialog.isEmpty() &&
                !chat.state.optBoolean("native")) continue
            post(context,manager,profile,item,next.substringBefore(':'))
        }
        vault.prefs.edit().putString(CURSOR,next).apply()
    }

    private fun post(context:Context,manager:NotificationManager,profile:ServerProfile,item:JSONObject,epoch:String) {
        val project=item.str("project")
        val session=item.str("id")
        if (project.isBlank() || session.isBlank()) return
        val title=when(item.str("status")) {
            "aborted" -> "Pi se ha interrumpido"
            "error" -> "Pi ha terminado con un error"
            else -> "Pi ha terminado"
        }
        val label=item.str("title").ifBlank { project }
        val text=item.str("text").ifBlank { "Abre la conversación para ver el resultado." }
        val uri=Uri.Builder().scheme("pimobile").authority("completed").appendPath(profile.id)
            .appendPath(project).appendPath(session).build()
        val intent=Intent(context,MainActivity::class.java).setAction(ACTION_OPEN).setData(uri)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val open=PendingIntent.getActivity(context,0,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager.createNotificationChannel(NotificationChannel(CHANNEL,"Chats terminados",NotificationManager.IMPORTANCE_DEFAULT))
        val public=Notification.Builder(context,CHANNEL).setSmallIcon(R.drawable.ic_chat_notification)
            .setContentTitle("Pi Mobile").setContentText("Hay novedades en un chat").build()
        val notification=Notification.Builder(context,CHANNEL).setSmallIcon(R.drawable.ic_chat_notification)
            .setContentTitle("$title · $label").setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open).setSubText(profile.name).setWhen(item.optLong("at"))
            .setAutoCancel(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(public).build()
        // Stable identifiers also prevent duplicate cards if Android kills us before persisting the cursor.
        runCatching { manager.notify("${profile.id}:$epoch:${item.optLong("seq")}",0,notification) }
    }
}

class CompletionJob:JobService() {
    private var work:Job?=null
    override fun onStartJob(params:JobParameters):Boolean {
        work=CoroutineScope(Dispatchers.Main).launch {
            try {
                for (profile in loadProfiles(this@CompletionJob)) CompletionNotifications.refresh(this@CompletionJob,profile)
            } finally {
                if (isActive) jobFinished(params,false)
            }
        }
        return true
    }
    override fun onStopJob(params:JobParameters):Boolean {
        work?.cancel()
        return false
    }
    override fun onDestroy() {
        work?.cancel()
        super.onDestroy()
    }
}

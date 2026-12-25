package dev.pimobile

import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceServiceTest {
    @Test fun callNotificationControlsAndCleanup() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val chat = Chat(app, ServerProfile("voice-test", "Test", "localhost", ""))
        chat.state = JSONObject().put("id", "session")
        chat.ready = true
        chat.callAgentAvailable = true
        val audio = FakeCallAudio()
        assertTrue(VoiceService.begin(chat) { chat.startCall(audio) })
        val controller = Robolectric.buildService(VoiceService::class.java).create()
        val service = controller.get()
        service.onStartCommand(Intent(app, VoiceService::class.java), 0, 1)
        assertNotNull(chat.call)
        val notifications = app.getSystemService(NotificationManager::class.java).activeNotifications
        assertTrue(notifications.any { it.notification.actions?.size == 2 })
        service.onStartCommand(Intent().setAction("dev.pimobile.voice.MUTE"), 0, 2)
        assertTrue(chat.call!!.muted)
        service.onStartCommand(Intent().setAction("dev.pimobile.voice.STOP"), 0, 3)
        assertNull(chat.call)
        assertTrue(audio.closed)
        controller.destroy()
        chat.deactivate()
    }

    @Test fun cancellationBeforeServiceStartsDoesNotCapture() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val chat = Chat(app, ServerProfile("voice-cancel", "Test", "localhost", ""))
        var started = false
        assertTrue(VoiceService.begin(chat) { started = true })
        chat.stopRecording(false)
        val controller = Robolectric.buildService(VoiceService::class.java).create()
        controller.get().onStartCommand(Intent(app, VoiceService::class.java), 0, 1)
        assertFalse(started)
        controller.destroy()
        chat.deactivate()
    }
}

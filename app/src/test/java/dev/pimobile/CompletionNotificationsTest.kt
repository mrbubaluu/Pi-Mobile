package dev.pimobile

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class CompletionNotificationsTest {
    @Test fun announcesOtherChatsAndBackgroundButNotTheVisibleChat() {
        val app=ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val profile=ServerProfile("notify","Estudio","100.72.10.11:8787","")
        val chat=Chat(app,profile)
        val manager=app.getSystemService(NotificationManager::class.java)
        val epoch="a1234567-1234-1234-1234-123456789abc"
        val current="12345678-1234-1234-1234-123456789abc"
        val other="22345678-1234-1234-1234-123456789abc"
        fun item(id:String,seq:Int)=JSONObject().put("id",id).put("project","Mi proyecto")
            .put("title","Chat de prueba").put("text","Resultado de Pi").put("status","done").put("seq",seq)
        fun batch(cursor:Int,vararg items:JSONObject)=JSONObject().put("cursor","$epoch:$cursor")
            .put("items",JSONArray(items.toList()))
        val vault=Vault(app,profile.id)
        CompletionNotifications.enable(vault,"$epoch:0")
        chat.ready=true
        chat.state=JSONObject().put("id",current)
        CompletionNotifications.visibleChat={chat}
        try {
            val done=batch(2,item(current,1),item(other,2))
            CompletionNotifications.deliver(app,profile,"$epoch:0",done)
            val notification=manager.activeNotifications.single().notification
            check(notification.extras.getCharSequence(Notification.EXTRA_TEXT)=="Resultado de Pi")
            check(notification.visibility==Notification.VISIBILITY_PRIVATE)
            check(notification.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT)!="Resultado de Pi")
            val intent=shadowOf(notification.contentIntent).savedIntent
            check(intent.action==CompletionNotifications.ACTION_OPEN)
            check(intent.data!!.pathSegments==listOf(profile.id,"Mi proyecto",other))
            CompletionNotifications.deliver(app,profile,"$epoch:0",done)
            check(manager.activeNotifications.size==1)

            CompletionNotifications.visibleChat=null
            CompletionNotifications.deliver(app,profile,"$epoch:2",batch(3,item(current,3)))
            check(manager.activeNotifications.size==2)
            CompletionNotifications.enable(vault,null)
            CompletionNotifications.deliver(app,profile,"$epoch:3",batch(4,item(other,4)))
            check(manager.activeNotifications.size==2)
        } finally {
            CompletionNotifications.visibleChat=null
        }
    }
}

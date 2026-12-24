package dev.pimobile

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import okhttp3.*
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// Optional, explicitly enabled against a configured server. Does not send a prompt.
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class LiveTransportTest {
    @Test fun connectToConfiguredPi() {
        val code = System.getenv("PI_MOBILE_TEST_CODE")
        assumeTrue(!code.isNullOrBlank())
        val received = LinkedBlockingQueue<JSONObject>()
        val client = pinnedClient()
        val webSocket = client.newWebSocket(
            Request.Builder().url("wss://" + BuildConfig.HOST + "/v1").build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(JSONObject().put("type","auth").put("code",code).toString())
                }
                override fun onMessage(webSocket: WebSocket, text:String) {received.add(JSONObject(text))}
                override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?) {
                    received.add(JSONObject().put("type","error").put("message",t.toString()))
                }
            })
        fun expect(type:String):JSONObject {
            val result = received.poll(20,TimeUnit.SECONDS) ?: error("No llegó " + type)
            check(result.str("type")==type) { result.str("message") }
            return result
        }
        try {
            val welcome = expect("welcome")
            check(welcome.str("token").isNotEmpty())
            webSocket.send(JSONObject().put("type","open").put("project",welcome.strings("projects").first()).toString())
            val state = expect("snapshot").getJSONObject("state")
            check(state.str("id").isNotBlank())
            check(state.getJSONObject("model").str("id").isNotBlank())
        } finally {
            webSocket.close(1000,null)
        }
    }
}

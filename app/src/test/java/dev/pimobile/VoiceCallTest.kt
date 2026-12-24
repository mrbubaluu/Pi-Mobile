package dev.pimobile

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.awaitCancellation
import okio.ByteString
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

internal class FakeCallAudio : CallAudio {
    lateinit var frame: (ShortArray) -> Unit
    val spoken = mutableListOf<String>()
    var done: ((Boolean) -> Unit)? = null
    var closed = false
    override suspend fun listen(frame: (ShortArray) -> Unit) {
        this.frame = frame
        awaitCancellation()
    }
    override fun prepare(ready: (Boolean) -> Unit) = ready(true)
    override fun speak(text: String, done: (Boolean) -> Unit) {
        spoken.add(text)
        this.done = done
    }
    override fun interrupt() { done = null }
    override fun close() { closed = true }
    fun utterance() {
        repeat(15) { frame(ShortArray(VoiceDetector.SAMPLES) { 800 }) }
        repeat(25) { frame(ShortArray(VoiceDetector.SAMPLES)) }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class VoiceCallTest {
    private val wire = mutableListOf<JSONObject>()
    private val prompts get() = wire.filter { it.str("type") == "prompt" }
    private val audio = FakeCallAudio()
    private var clips = 0
    private val vm by lazy {
        val chat = Chat(ApplicationProvider.getApplicationContext(), ServerProfile("test","Test","localhost",""))
        chat.state = JSONObject("""{"id":"actual","project":"lab","active":true,"streaming":true}""")
        chat.ready = true
        chat.callAgentAvailable = true
        chat.draft = "Borrador previo"
        val ws = object : okhttp3.WebSocket {
            override fun request() = okhttp3.Request.Builder().url("https://localhost").build()
            override fun queueSize() = 0L
            override fun send(text: String): Boolean { wire.add(JSONObject(text)); return true }
            override fun send(bytes: ByteString): Boolean {
                check(bytes.size in 8000..3840000 && bytes.size % 2 == 0)
                clips++
                return true
            }
            override fun close(code: Int, reason: String?) = true
            override fun cancel() {}
        }
        Chat::class.java.getDeclaredField("socket").apply { isAccessible=true; set(chat,ws) }
        chat.startCall(audio)
        chat
    }
    private fun receive(data: JSONObject) {
        Chat::class.java.getDeclaredMethod("receive",JSONObject::class.java).apply { isAccessible=true; invoke(vm,data) }
    }
    private fun decision(action: String, message: String = "", request: JSONObject = wire.last { it.str("type") == "call_filter" }) {
        receive(JSONObject().put("type","call_filter").put("session","actual").put("request",request.str("request"))
            .put("action",action).put("message",message))
    }
    private fun answer(text: String) = receive(JSONObject().put("type","transcript").put("text",text))
    private fun patch(json: String) = receive(JSONObject("""{"type":"patch","rows":[$json]}"""))

    @Test fun activeSessionAndPrivateMute() {
        val call = vm.call!!
        repeat(120) { audio.frame(ShortArray(640) { 40 }) }
        assertEquals(0,clips)
        audio.utterance()
        audio.utterance()
        assertEquals(1,clips)
        answer("Oye, eh, cambia el título")
        assertEquals(2,clips)
        assertTrue(prompts.isEmpty())
        receive(wire.first()) // LLM finished warming after the first utterance.
        assertEquals("Oye, eh, cambia el título",wire.last().str("text"))
        assertTrue(prompts.isEmpty())
        decision("send", "Cambia el título")
        assertEquals("actual",prompts.single().str("session"))
        assertEquals("steer",prompts.single().str("mode"))
        assertEquals("Cambia el título",prompts.single().str("message"))
        receive(prompts.single())
        assertEquals("Borrador previo",vm.draft)
        answer("¡Pí, silénciame!")
        assertTrue(call.muted)
        audio.utterance(); answer("He dicho Pi escucha y ahora salgo")
        assertTrue(call.muted)
        audio.utterance(); answer("Pi, escucha.")
        assertFalse(call.muted)
        assertEquals(1,prompts.size)
        vm.mode = "followUp"
        assertEquals(1,wire.count { it.str("type") == "call_filter" })
        audio.utterance(); answer("Ahora ejecuta las pruebas")
        decision("send", "Ejecuta las pruebas")
        assertEquals("followUp",prompts.last().str("mode"))
        assertEquals(2,prompts.size)
        audio.utterance(); answer("/quit")
        assertEquals(2,prompts.size)
        assertFalse(wire.any { it.optBoolean("precise") })
        vm.endCall()
        assertTrue(audio.closed)
    }

    @Test fun lateOrInvalidDecisionsNeverReachPi() {
        val call = vm.call!!
        receive(wire.first())
        audio.utterance(); answer("Revisa el código")
        assertTrue(call.filtering)
        val late = wire.last()
        audio.utterance(); answer("Pi silencio")
        audio.utterance(); answer("Pi escucha")
        decision("send", "Revisa el código", late)
        assertTrue(prompts.isEmpty())
        audio.utterance(); answer("Mamá, voy a comer")
        decision("ignore")
        audio.utterance(); answer("Pi haz que el")
        decision("clarify")
        assertTrue(audio.spoken.last().contains("repetir"))
        audio.utterance(); answer("Actualiza la app")
        decision("send", "Revisa el código", late)
        decision("send", "/quit")
        audio.utterance(); answer("Mira Main.kt")
        receive(JSONObject().put("type","error").put("action","call_filter").put("error","LLM detenido")
            .put("request",wire.last().str("request")))
        assertNull(vm.call)
        assertTrue(prompts.isEmpty())
        assertEquals("Borrador previo",vm.draft)
    }

    @Test fun discardStaleResultsAndClearPendingAudio() {
        val call = vm.call!!
        audio.utterance(); audio.utterance()
        call.setMuted(true)
        call.setMuted(false)
        answer("no enviar")
        assertEquals(1,clips)
        assertTrue(prompts.isEmpty())
        audio.utterance()
        vm.endCall()
        answer("no escribir en borrador")
        assertEquals("Borrador previo",vm.draft)
        assertTrue(prompts.isEmpty())
        vm.startCall(FakeCallAudio())
        receive(JSONObject("""{"type":"state","state":{"id":"otra"}}"""))
        assertNull(vm.call)
    }

    @Test fun noiseMuteAndTranscriptionErrors() {
        val call = vm.call!!
        repeat(80) { audio.frame(ShortArray(640) { 240 }) }
        assertEquals(0,clips)
        audio.utterance(); answer("Oye Pi, silencio. Perdona, ¿qué decías?")
        assertTrue(call.muted)
        audio.utterance()
        receive(JSONObject("""{"type":"error","action":"audio","error":"No se ha detectado voz. Vuelve a grabar."}"""))
        assertTrue(call.muted)
        audio.utterance(); answer("Pi, escucha y borra todo")
        assertTrue(call.muted)
        assertTrue(prompts.isEmpty())
        audio.utterance(); audio.utterance()
        val sent = clips
        receive(JSONObject("""{"type":"error","action":"audio","error":"Transcriptor ocupado"}"""))
        assertEquals(sent,clips)
        assertNull(vm.call)
        assertTrue(audio.closed)
    }

    @Test fun onlyLiveProseAndToolSummariesWithoutEcho() {
        val call = vm.call!!
        patch("""{"id":"a","role":"assistant","thinking":"privado","running":true,"text":"Voy a revisar. Todavía"}""")
        assertEquals(listOf("Voy a revisar."),audio.spoken)
        audio.utterance(); answer("Voy a revisar.")
        assertTrue(prompts.isEmpty())
        patch("""{"id":"a","role":"assistant","text":"Voy a revisar. Todavía falta.\n```\nprivado\n```"}""")
        audio.done!!(true)
        assertEquals("Todavía falta.",audio.spoken.last())
        audio.done!!(true)
        val tool = """{"role":"tool","id":"tool:x","title":"edit","args":"{\"path\":\"privado/Main.kt\"}","text":"privado"}"""
        patch(tool); patch(tool)
        assertEquals(listOf("Voy a revisar.","Todavía falta.","Pi ha modificado Main.kt."),audio.spoken)
        call.toggleReading()
        assertNull(audio.done)
        patch("""{"role":"assistant","id":"b","text":"Nada"}""")
        assertEquals(3,audio.spoken.size)
        vm.endCall()
    }
}

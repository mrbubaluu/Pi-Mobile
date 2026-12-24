package dev.pimobile

import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.util.UUID

/** Main-thread WebSocket stream. Keep a second utterance behind the preceding final, never replay. */
internal class SpeechPipe(private val chat: Chat, private val agent: VoiceCall?) {
    private val session = chat.current
    private class Turn(val echo: String) {
        val id = UUID.randomUUID().toString()
        var index = 0
        val packets = ArrayDeque<ByteArray>()
        var finished = false
        var awaiting = false
    }
    private val turns = ArrayDeque<Turn>()
    private var queued = 0
    private fun send(turn: Turn, op: String, data: ByteArray? = null): Boolean {
        val msg = JSONObject().put("type", "voice_stream").put("session", session)
            .put("request", turn.id).put("index", turn.index++).put("op", op)
            .put("mode", if (agent == null) "dictation" else "call")
        if (data != null) msg.put("pcm", data.toByteString().base64())
        return chat.sendVoicePacket(msg)
    }
    fun append(data: ByteArray, echo: String = "", final: Boolean = false) {
        val turn = turns.lastOrNull()?.takeUnless { it.finished } ?: Turn(echo).also { turns.addLast(it) }
        if (data.isNotEmpty()) {
            turn.packets.addLast(data)
            queued += data.size
        }
        turn.finished = final
        if (queued > 160000 || turns.size > 3) return fail("El transcriptor no sigue el ritmo")
        pump()
    }
    private fun pump() {
        val turn = turns.firstOrNull() ?: return
        if (turn.awaiting) return
        while (turn.packets.isNotEmpty()) {
            val bytes = turn.packets.removeFirst()
            queued -= bytes.size
            if (!send(turn, "data", bytes)) return fail("No se pudo transmitir el audio")
        }
        if (turn.finished) {
            turn.awaiting = true
            if (!send(turn, "finish")) fail("No se pudo finalizar el audio")
        }
    }
    fun discardCurrent() {
        val turn = turns.lastOrNull()?.takeUnless { it.finished } ?: return
        turns.removeLast()
        queued -= turn.packets.sumOf { it.size }
        if (turn.index > 0) send(turn, "cancel")
        chat.voicePreview = ""
    }
    fun close() {
        val turn = turns.firstOrNull()
        if (turn != null && turn.index > 0) send(turn, "cancel")
        turns.clear()
        queued = 0
        chat.voicePreview = ""
    }
    private fun fail(reason: String) {
        close()
        chat.notice = reason
        if (agent != null) chat.endCall() else {
            chat.stopRecording(false)
            chat.transcribing = false
        }
    }
    fun receive(msg: JSONObject) {
        val turn = turns.firstOrNull() ?: return
        if (msg.str("request") != turn.id || chat.current != session || agent !== chat.call) return
        if (msg.str("type") == "error") return fail(msg.str("error"))
        if (msg.str("session") != session) return
        val text = msg.str("text").trim()
        if (!msg.optBoolean("final")) {
            if (agent?.muted != true) chat.voicePreview = text.takeLast(250)
            return
        }
        if (!turn.awaiting) return fail("Respuesta de voz fuera de orden")
        turns.removeFirst()
        chat.voicePreview = ""
        if (agent != null) agent.streamFinal(text, turn.echo, turns.any { it.finished })
        else {
            chat.transcribing = false
            if (text.isBlank()) chat.notice = "No se ha detectado voz. Vuelve a grabar."
            else chat.draft = (chat.draft + " " + text).trim()
        }
        pump()
    }
}

package dev.pimobile

import android.os.SystemClock
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import org.json.JSONObject
import java.text.Normalizer
import java.util.UUID

private val separators = Regex("[^a-z0-9]+")
private val pauseCommand = Regex("\\b(?:pi|p i|pie) (?:silencio|silenciame|mute|muteame|(?:silencia|desactiva) el microfono)\\b")
private fun words(text: String) = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"), "").replace(separators, " ").trim()

/** A short-lived local agent. Only accepted utterances become prompts on the existing RPC session. */
class VoiceCall internal constructor(private val chat: Chat, private val audio: CallAudio) {
    private val session = chat.current
    private val detector = VoiceDetector()
    private val narrator = CallNarrator()
    private val recordings = ArrayDeque<Pair<ByteArray,String>>()
    private val replies = ArrayDeque<String>()
    // Keep STT free for pause/resume commands while the server LLM is thinking.
    private val requests = ArrayDeque<Pair<String, String>>()
    private var requestId: String? = UUID.randomUUID().toString()
    private var pendingMode: String? = null
    var preparing by mutableStateOf(true)
        private set
    var filtering by mutableStateOf(false)
        private set
    private var worker: Job? = null
    private var echo = ""
    private var tailUntil = 0L
    private var recentSpeech = ""
    private var inFlightEcho: String? = null
    private var lastTool = -5000L
    private var latestAnswer = ""
    private var interruptedAnswer: String? = null
    private val unfinished = Regex("\\b(el|la|los|las|un|una|de|del|y|que|con|por|para|al|pero|the|and|to)$")
    var limitedAudio by mutableStateOf(false)
        private set
    private var voiceReady = false
    private var ducked = false
    var voiceMissing by mutableStateOf(false)
        private set
    private var paused by mutableStateOf(false)
    val muted get() = paused
    var reading by mutableStateOf(true)
        private set
    var speaking by mutableStateOf(false)
        private set
    var hearing by mutableStateOf(false)
        private set
    var processing by mutableStateOf(false)
        private set
    var level by mutableFloatStateOf(0f)
        private set

    internal fun start(scope: CoroutineScope) {
        chat.send("call_prepare", "request" to checkNotNull(requestId))
        worker = scope.launch {
            try {
                audio.prepare(::voiceStatus)
                audio.listen(::frame)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                fail("No se pudo mantener activo el micrófono")
            }
        }
    }

    private fun voiceStatus(available: Boolean) {
        voiceReady = available
        voiceMissing = !available
        if (!available) replies.clear() else play()
    }

    private fun frame(samples: ShortArray) {
        if (chat.call !== this) return
        val pipe = chat.speech
        val wasActive = detector.active
        limitedAudio = !audio.echoActive || audio.probability == null
        val pcm = detector.feed(samples, audio.probability, speaking,
            pipe != null && unfinished.containsMatchIn(words(chat.voicePreview)))
        if (detector.tooLong) chat.notice = "Un minuto sin pausas. Se descartó la frase. Haz una pausa y repite."
        level = detector.level
        if (!hearing && detector.active) {
            echo = if (speaking || SystemClock.elapsedRealtime() < tailUntil) recentSpeech else ""
        }
        hearing = detector.active
        // Silence the local narrator at onset, not after a network round trip. Never abort a tool here.
        val duck = speaking && !muted && detector.attenuate
        if (duck != ducked) {
            ducked = duck
            audio.attenuate(duck)
        }
        if (speaking && !muted && detector.interrupt) interrupt()
        if (pipe != null) {
            if (hearing) detector.drain()?.let { pipe.append(it, echo) }
            else if (pcm != null) {
                processing = true
                pipe.append(pcm, echo, final = true)
            } else if (wasActive) pipe.discardCurrent()
            if (!hearing && !speaking && replies.isNotEmpty()) play()
            return
        }
        if (pcm != null) {
            if (recordings.size >= 3) return fail("El dictado no sigue el ritmo. Se ha cerrado la llamada.")
            recordings.addLast(pcm to echo)
            pump()
        } else if (!hearing && !speaking && replies.isNotEmpty()) play()
    }

    // The bridge accepts a single binary transcription at once. Preserve capture order.
    private fun pump() {
        if (processing || chat.call !== this) return
        val (pcm, overlap) = recordings.removeFirstOrNull() ?: return play()
        processing = true
        inFlightEcho = overlap
        if (!chat.callAudio(this, pcm)) fail("No se ha podido transmitir el audio")
    }

    internal fun streamFinal(text: String, overlap: String, more: Boolean) {
        if (text.isNotBlank()) interpret(text, overlap)
        processing = more && !muted
        play()
    }

    internal fun transcript(text: String) {
        val overlap = inFlightEcho
        inFlightEcho = null
        if (overlap != null && text.isNotBlank()) interpret(text.trim(), overlap)
        processing = false
        pump()
    }

    private fun interpret(text: String, overlap: String) {
        val phrase = words(text)
        if (phrase.isEmpty()) return
        // Be liberal about pausing (even with background speech), strict about resuming.
        val command = phrase.removePrefix("oye ").removeSuffix(" por favor")
        if (command.isNotEmpty() && " $command " in " $overlap " && command !in setOf("no", "espera", "eso no")) return
        if (pauseCommand.containsMatchIn(phrase)) return setMuted(true)
        when (command) {
            "pi escucha", "pi escuchame", "pi activa el microfono", "pi reanuda", "p i escucha", "pie escucha" -> return setMuted(false)
            "pi deja de leer" -> return interrupt()
        }
        if (muted) return
        if (overlap.isNotEmpty()) {
            // Some devices leak speaker output even with acoustic echo cancellation.
            val heard = phrase.split(' ')
            val spoken = overlap.split(' ').toSet()
            val correction = heard.any { it in setOf("no", "nunca", "espera", "cancelar", "cancela", "sin", "mejor", "pero") && it !in spoken }
            if (!correction && heard.size >= 4 && heard.count { it in spoken } * 5 >= heard.size * 4) return
        }
        // Don't let dictation invoke Pi slash commands, shell shortcuts or approvals.
        if (text.startsWith('/') || text.startsWith('!') || chat.questions.isNotEmpty()) {
            chat.notice = "Usa la pantalla para comandos o autorizaciones"
            return
        }
        if (!chat.ready || chat.current != session || chat.call !== this) return
        interrupt()
        if (requests.size >= 3) return fail("El intermediario no sigue el ritmo. Se ha cerrado la llamada.")
        requests.addLast(text to chat.mode)
        filterNext()
    }

    private fun filterNext() {
        if (requestId != null || muted || chat.call !== this) return
        val (text, mode) = requests.removeFirstOrNull() ?: return
        val id = UUID.randomUUID().toString()
        requestId = id
        pendingMode = mode
        filtering = true
        chat.send("call_filter", "text" to text, "request" to id)
    }

    internal fun decision(reply: JSONObject) {
        if (reply.str("request") != requestId || chat.call !== this || chat.current != session) return
        if (reply.str("type") == "error") return fail(reply.str("error"))
        val mode = pendingMode
        pendingMode = null
        requestId = null
        preparing = false
        filtering = false
        if (mode != null && !muted && chat.ready) {
            val message = reply.str("message").trim()
            when {
                reply.str("action") == "ignore" -> chat.notice = "No he detectado una petición para Pi"
                reply.str("action") == "send" && message.isNotBlank() && !message.startsWith('/') &&
                    !message.startsWith('!') && chat.questions.isEmpty() -> {
                    chat.send("prompt", "message" to message, "mode" to mode, "request" to "call:${UUID.randomUUID()}")
                }
                else -> {
                    chat.notice = "No se ha enviado nada. ¿Puedes repetir la petición?"
                    if (reading && !voiceMissing) {
                        replies.addLast("¿Puedes repetir la petición?")
                        play()
                    }
                }
            }
        }
        filterNext()
    }

    fun setMuted(value: Boolean) {
        if (value == muted) return
        paused = value
        VoiceService.refresh(chat)
        detector.reset()
        hearing = false
        chat.speech?.let { it.close(); processing = false }
        recordings.clear()
        requests.clear()
        pendingMode = null // Late decisions cannot cross a mute/unmute cycle.
        inFlightEcho = null // Invalidate even a result already on its way from the recognizer.
    }

    internal fun update(row: JSONObject, previous: JSONObject?) {
        val text = narrator.update(row, previous)
        if (row.str("role") == "assistant") latestAnswer = row.str("id")
        if (interruptedAnswer != null && latestAnswer == interruptedAnswer) return
        if (!reading || voiceMissing || text.isBlank()) return
        if (row.str("role") == "tool") {
            val now = SystemClock.elapsedRealtime()
            if (speaking || replies.isNotEmpty() || now - lastTool < 5000) return
            lastTool = now
        }
        for (part in text.chunked(300)) {
            if (replies.size == 12) replies.removeFirst()
            replies.addLast(part)
        }
        play()
    }

    private fun play() {
        if (!voiceReady || speaking || hearing || processing || chat.call !== this) return
        val text = replies.removeFirstOrNull() ?: return
        if (SystemClock.elapsedRealtime() >= tailUntil) recentSpeech = ""
        recentSpeech = (recentSpeech + " " + words(text)).takeLast(1400)
        speaking = true
        audio.speak(text) { ok ->
            speaking = false
            tailUntil = SystemClock.elapsedRealtime() + 700
            if (ok) play() else voiceStatus(false)
        }
    }

    fun interrupt() {
        if (speaking || replies.isNotEmpty()) interruptedAnswer = latestAnswer
        replies.clear()
        if (speaking) {
            speaking = false
            tailUntil = SystemClock.elapsedRealtime() + 700
            audio.interrupt()
        }
    }

    fun toggleReading() {
        reading = !reading
        if (!reading) interrupt()
    }

    private fun fail(reason: String) {
        if (chat.call === this) {
            chat.endCall()
            chat.notice = reason
        }
    }

    internal fun close() {
        worker?.cancel()
        recordings.clear()
        requests.clear()
        replies.clear()
        audio.close()
    }
}

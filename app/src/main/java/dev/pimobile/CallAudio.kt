package dev.pimobile

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.*

internal interface CallAudio {
    suspend fun listen(frame: (ShortArray) -> Unit)
    fun prepare(ready: (Boolean) -> Unit)
    fun speak(text: String, done: (Boolean) -> Unit)
    fun interrupt()
    fun close()
}

/** Owned by one foreground call. All callbacks, including TTS binder events, run on main. */
internal class AndroidCallAudio(private val context: Context) : CallAudio {
    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var serial = 0L
    private var completion: ((Boolean) -> Unit)? = null

    @SuppressLint("MissingPermission") // Requested by Conversation before starting the call.
    override suspend fun listen(frame: (ShortArray) -> Unit) = withContext(Dispatchers.IO) {
        val mono = AudioFormat.CHANNEL_IN_MONO
        val pcm = AudioFormat.ENCODING_PCM_16BIT
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 16000, mono, pcm,
            maxOf(8192, AudioRecord.getMinBufferSize(16000, mono, pcm)))
        var echo: AcousticEchoCanceler? = null
        try {
            echo = runCatching { AcousticEchoCanceler.create(mic.audioSessionId) }.getOrNull()
            runCatching { echo?.setEnabled(true) }
            mic.startRecording()
            check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            val buf = ShortArray(VoiceDetector.SAMPLES)
            while (isActive) {
                check(mic.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING) == buf.size)
                withContext(Dispatchers.Main.immediate) { frame(buf) }
            }
        } finally {
            echo?.release()
            mic.release()
        }
    }

    override fun prepare(ready: (Boolean) -> Unit) {
        engine = TextToSpeech(context) { status -> main.post {
            val tts = engine ?: return@post
            val available = runCatching {
                check(status == TextToSpeech.SUCCESS)
                val spanish = tts.voices.orEmpty().filter {
                    it.locale.language == "es" && !it.isNetworkConnectionRequired &&
                        TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
                }.maxWithOrNull(compareBy({ it.locale.country == "ES" }, { it.quality }))
                check(spanish != null && tts.setVoice(spanish) == TextToSpeech.SUCCESS)
                tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String) = Unit
                    override fun onDone(id: String) = finish(id, true)
                    override fun onStop(id: String, interrupted: Boolean) = finish(id, false)
                    @Deprecated("Legacy TTS callback")
                    override fun onError(id: String) = finish(id, false)
                }) == TextToSpeech.SUCCESS
            }.getOrDefault(false)
            ready(available)
        } }
    }

    private fun finish(id: String, ok: Boolean) {
        main.post {
            if (id == serial.toString()) {
                val done = completion
                completion = null
                done?.invoke(ok)
            }
        }
    }

    override fun speak(text: String, done: (Boolean) -> Unit) {
        val id = (++serial).toString()
        completion = done
        val result = runCatching { engine?.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) }
        if (result.getOrNull() != TextToSpeech.SUCCESS) finish(id, false)
    }

    override fun interrupt() {
        serial++
        completion = null
        engine?.stop()
    }

    override fun close() {
        interrupt()
        engine?.shutdown()
        engine = null
    }
}

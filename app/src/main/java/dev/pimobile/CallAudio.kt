package dev.pimobile

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.system.Os
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.*

internal interface CallAudio {
    val probability: Float? get() = null
    val echoActive: Boolean get() = true
    suspend fun listen(frame: (ShortArray) -> Unit)
    fun prepare(ready: (Boolean) -> Unit)
    fun speak(text: String, done: (Boolean) -> Unit)
    fun attenuate(value: Boolean) {}
    fun interrupt()
    fun close()
}

/** Owned by one foreground call. All callbacks, including TTS binder events, run on main. */
internal class AndroidCallAudio(private val context: Context) : CallAudio {
    private val route = CallRoute(context)
    override var probability: Float? = null
        private set
    override var echoActive = false
        private set
    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var serial = 0L
    private var playback: CallPlayback? = null
    private val reference = PlaybackReference()
    private var useTrack = Build.VERSION.SDK_INT >= 30
    private var completion: ((Boolean) -> Unit)? = null

    @SuppressLint("MissingPermission") // Requested by Conversation before starting the call.
    override suspend fun listen(frame: (ShortArray) -> Unit) = withContext(Dispatchers.IO) {
        val mono = AudioFormat.CHANNEL_IN_MONO
        val pcm = AudioFormat.ENCODING_PCM_16BIT
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 16000, mono, pcm,
            maxOf(8192, AudioRecord.getMinBufferSize(16000, mono, pcm)))
        var echo: AcousticEchoCanceler? = null
        var noise: NoiseSuppressor? = null
        var vad: SpeechVad? = null
        try {
            echo = runCatching { if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(mic.audioSessionId) else null }.getOrNull()
            echoActive = runCatching {
                echo?.apply { if (hasControl()) enabled = true }?.enabled == true
            }.getOrDefault(false)
            noise = runCatching { if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(mic.audioSessionId) else null }.getOrNull()
            runCatching { noise?.apply { if (hasControl()) enabled = true } }
            vad = runCatching { SpeechVad(context) }.getOrNull()
            mic.startRecording()
            check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            val buf = ShortArray(VoiceDetector.SAMPLES)
            while (isActive) {
                check(mic.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING) == buf.size)
                val score = try { vad?.probability(buf) } catch (_: Exception) {
                    vad?.close()
                    vad = null
                    null
                }
                val likelyEcho = (score == null || score > .3f) && reference.matches(buf)
                withContext(Dispatchers.Main.immediate) {
                    probability = if (likelyEcho) 0f else score
                    frame(buf)
                }
            }
        } finally {
            runCatching { vad?.close() }
            runCatching { noise?.release() }
            runCatching { echo?.release() }
            mic.release()
        }
    }

    override fun prepare(ready: (Boolean) -> Unit) {
        runCatching { route.open() }
        engine = TextToSpeech(context) { status -> main.post {
            val tts = engine ?: return@post
            val available = runCatching {
                check(status == TextToSpeech.SUCCESS)
                tts.setAudioAttributes(route.attributes)
                val spanish = tts.voices.orEmpty().filter {
                    it.locale.language == "es" && !it.isNetworkConnectionRequired &&
                        TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
                }.maxWithOrNull(compareBy({ it.locale.country == "ES" }, { it.quality }))
                check(spanish != null && tts.setVoice(spanish) == TextToSpeech.SUCCESS)
                tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String) = Unit
                    override fun onBeginSynthesis(id: String, sampleRate: Int, audioFormat: Int, channelCount: Int) {
                        main.post { if (id == serial.toString()) playback?.begin(sampleRate, audioFormat, channelCount) }
                    }
                    override fun onAudioAvailable(id: String, audio: ByteArray) {
                        main.post { if (id == serial.toString()) playback?.data(audio) }
                    }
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
                val player = playback
                if (player != null) player.end(ok) else {
                    val done = completion
                    completion = null
                    done?.invoke(ok)
                }
            }
        }
    }

    override fun speak(text: String, done: (Boolean) -> Unit) {
        val id = (++serial).toString()
        completion = done
        if (useTrack && Build.VERSION.SDK_INT >= 30) {
            playback = CallPlayback(main, route.attributes, reference) { ok ->
                val started = playback?.started == true
                playback = null
                if (!ok) useTrack = false
                if (!ok && !started) {
                    // No PCM from this engine: retry via Android, never repeat audible speech.
                    serial++
                    engine?.stop()
                    speak(text, done)
                } else finish(id, ok)
            }
            // File synthesis delivers PCM callbacks without a second audible playback.
            // A seekable anonymous RAM descriptor avoids persisting any text or audio.
            val result = runCatching {
                val fd = Os.memfd_create("pi-tts", 0)
                try {
                    ParcelFileDescriptor.dup(fd).use { engine?.synthesizeToFile(text, Bundle(), it, id) }
                } finally { Os.close(fd) }
            }
            if (result.getOrNull() != TextToSpeech.SUCCESS) finish(id, false)
        } else {
            val result = runCatching { engine?.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) }
            if (result.getOrNull() != TextToSpeech.SUCCESS) finish(id, false)
        }
    }

    override fun attenuate(value: Boolean) { playback?.attenuate(value) }

    override fun interrupt() {
        serial++
        completion = null
        playback?.close()
        playback = null
        runCatching { engine?.stop() }
    }

    override fun close() {
        interrupt()
        try { engine?.shutdown() } finally {
            engine = null
            route.close()
        }
    }
}

package dev.pimobile

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.pow

class Recorder {
    @Volatile private var running = true
    fun stop() { running = false }

    @SuppressLint("MissingPermission") // The activity requests RECORD_AUDIO before starting this worker.
    fun record(tick: (Int, Float) -> Unit): ByteArray {
        val rate = 16000
        val mono = AudioFormat.CHANNEL_IN_MONO
        val format = AudioFormat.ENCODING_PCM_16BIT
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, mono, format,
            maxOf(8192, AudioRecord.getMinBufferSize(rate, mono, format)))
        val out = ByteArrayOutputStream()
        try {
            mic.startRecording()
            check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            val buf = ShortArray(1600)
            while (running && out.size() < rate * 2 * 120) {
                val n = mic.read(buf, 0, minOf(buf.size, rate * 120 - out.size() / 2))
                check(n > 0)
                var peak = 0
                for (i in 0 until n) {
                    val sample = buf[i].toInt()
                    peak = maxOf(peak, abs(sample))
                    out.write(sample)
                    out.write(sample shr 8)
                }
                tick(out.size() / 32000, (peak / 9000f).coerceAtMost(1f).pow(0.7f))
            }
        } finally {
            mic.release()
        }
        return out.toByteArray()
    }
}

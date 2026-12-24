package dev.pimobile

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.pow

class Recorder(private val streaming: Boolean = false) {
    var byteCount = 0
        private set
    @Volatile private var running = true
    fun stop() { running = false }

    @SuppressLint("MissingPermission") // The activity requests RECORD_AUDIO before starting this worker.
    fun record(tick: (Int, Float, ByteArray) -> Unit): ByteArray {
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
            while (running && byteCount < rate * 2 * 120) {
                val n = mic.read(buf, 0, minOf(buf.size, rate * 120 - byteCount / 2))
                check(n > 0)
                val packet = ByteArray(2 * n)
                var peak = 0
                for (i in 0 until n) {
                    val sample = buf[i].toInt()
                    peak = maxOf(peak, abs(sample))
                    packet[2*i] = sample.toByte()
                    packet[2*i+1] = (sample shr 8).toByte()
                }
                if (!streaming) out.write(packet)
                byteCount += packet.size
                tick(byteCount / 32000, (peak / 9000f).coerceAtMost(1f).pow(0.7f), packet)
            }
        } finally {
            mic.release()
        }
        return out.toByteArray()
    }
}

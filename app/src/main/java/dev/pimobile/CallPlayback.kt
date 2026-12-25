package dev.pimobile

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.SystemClock

/** Main-thread, nonblocking playback of one synthesized utterance. No system volume changes. */
internal class CallPlayback(
    private val handler: Handler,
    private val attributes: AudioAttributes,
    private val reference: PlaybackReference,
    private val done: (Boolean) -> Unit
) {
    private var track: AudioTrack? = null
    private val packets = ArrayDeque<ByteArray>()
    private var frameBytes = 0
    private var sampleRate = 0
    private var offset = 0
    private var written = 0L
    private var queued = 0
    private var ended = false
    private var closed = false
    private var deadline = SystemClock.elapsedRealtime() + 15000
    private val tick = Runnable { pump() }
    val started get() = written > 0

    fun begin(rate: Int, encoding: Int, channels: Int) {
        if (closed) return
        runCatching {
            require(track == null && channels in 1..2 && encoding == AudioFormat.ENCODING_PCM_16BIT)
            sampleRate = rate
            frameBytes = 2 * channels
            val mask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
            val minimum = AudioTrack.getMinBufferSize(rate, mask, encoding)
            require(minimum > 0)
            track = AudioTrack.Builder().setAudioAttributes(attributes)
                .setAudioFormat(AudioFormat.Builder().setEncoding(encoding).setSampleRate(rate).setChannelMask(mask).build())
                .setBufferSizeInBytes(maxOf(minimum, rate / 10 * frameBytes))
                .setTransferMode(AudioTrack.MODE_STREAM).build()
            track!!.play()
            handler.post(tick)
        }.onFailure { complete(false) }
    }

    fun data(bytes: ByteArray) {
        if (closed || bytes.isEmpty()) return
        if (track == null || bytes.size % frameBytes != 0 || queued + bytes.size > 4 * 1024 * 1024) {
            complete(false)
            return
        }
        packets.addLast(bytes)
        queued += bytes.size
    }

    fun end(ok: Boolean) {
        if (closed) return
        ended = true
        if (!ok || track == null || (!started && packets.isEmpty())) complete(false)
    }

    fun attenuate(value: Boolean) {
        runCatching { track?.setVolume(if (value) .2f else 1f) }
    }

    private fun pump() {
        val output = track ?: return
        val now = SystemClock.elapsedRealtime()
        if (now > deadline) return complete(false)
        val head = packets.firstOrNull()
        if (head != null) {
            val count = output.write(head, offset, head.size - offset, AudioTrack.WRITE_NON_BLOCKING)
            if (count < 0) return complete(false)
            if (count > 0) {
                deadline = now + 15000
                reference.written(head, offset, count, sampleRate, frameBytes)
            }
            offset += count
            written += count
            queued -= count
            if (offset == head.size) { packets.removeFirst(); offset = 0 }
        } else if (ended && output.playbackHeadPosition.toLong() * frameBytes >= written) {
            return complete(true)
        }
        handler.postDelayed(tick, 10)
    }

    private fun complete(ok: Boolean) {
        close()
        done(ok)
    }

    fun close() {
        closed = true
        handler.removeCallbacks(tick)
        reference.reset()
        packets.clear()
        val output = track ?: return
        track = null
        runCatching { output.pause() }
        runCatching { output.flush() }
        output.release()
    }
}

package dev.pimobile

import kotlin.math.sqrt

/** Secondary echo gate, not a second AEC. Compare 32 ms of mic with recently queued PCM.
 * A short 4 kHz ring covers the track buffer and acoustic delay, not the entire reply. */
internal class PlaybackReference {
    private val ring = FloatArray(1600)
    private val recent = FloatArray(ring.size)
    private val near = FloatArray(128)
    private var cursor = 0
    private var size = 0
    private var phase = 0
    private var sum = 0f
    private var count = 0

    @Synchronized fun reset() {
        cursor = 0
        size = 0
        phase = 0
        sum = 0f
        count = 0
        ring.fill(0f)
    }

    @Synchronized fun written(bytes: ByteArray, offset: Int, length: Int, rate: Int, stride: Int) {
        for (i in offset until offset + length step stride) {
            sum += ((bytes[i].toInt() and 255) or (bytes[i+1].toInt() shl 8))
            count++
            phase += 4000
            if (phase >= rate) {
                phase -= rate
                ring[cursor] = sum / count
                cursor = (cursor+1) % ring.size
                size = minOf(size+1, ring.size)
                sum = 0f
                count = 0
            }
        }
    }

    // Called only by the capture worker. Never hold the playback lock while correlating.
    fun matches(mic: ShortArray): Boolean {
        val n = synchronized(this) {
            if (size < near.size) return false
            val first = (cursor - size + ring.size) % ring.size
            val split = minOf(size, ring.size - first)
            ring.copyInto(recent, 0, first, first + split)
            ring.copyInto(recent, split, 0, size - split)
            size
        }
        var power = 0.0
        var far = 0.0
        for (i in near.indices) {
            val k = 4*i
            near[i] = (mic[k] + mic[k+1] + mic[k+2] + mic[k+3]) * .25f
            power += near[i] * near[i]
            far += recent[i] * recent[i]
        }
        if (power < near.size * 35.0 * 35) return false
        for (start in 0..n-near.size) {
            if (start > 0) {
                val last = recent[start + near.size - 1]
                val old = recent[start - 1]
                far += last * last - old * old
            }
            if (far < near.size * 100.0 * 100) continue
            var dot = 0.0
            for (i in near.indices) dot += near[i] * recent[start+i]
            if (kotlin.math.abs(dot) > .65 * sqrt(power * far)) return true
        }
        return false
    }
}

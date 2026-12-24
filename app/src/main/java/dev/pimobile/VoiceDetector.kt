package dev.pimobile

import java.io.ByteArrayOutputStream
import kotlin.math.sqrt

/** 40 ms frames, 16 kHz mono. Keep the attack of the first syllable, not the idle stream. */
internal class VoiceDetector {
    companion object { const val SAMPLES = 640 }
    private val preRoll = ArrayDeque<ShortArray>()
    private val audio = ByteArrayOutputStream()
    private var floor = 70.0
    private var minimum = Double.MAX_VALUE
    private var maximum = 0.0
    private var window = 0
    private var voiced = 0
    private var quiet = 0
    private var discard = false
    val active get() = audio.size() != 0
    var tooLong = false
        private set
    var level = 0f
        private set

    // Don't carry samples (even the pre-roll) across a mute boundary.
    fun reset() {
        discard = discard || active || voiced > 0
        preRoll.clear()
        audio.reset()
        voiced = 0
        quiet = 0
    }

    private fun append(frame: ShortArray) {
        for (sample in frame) {
            audio.write(sample.toInt())
            audio.write(sample.toInt() shr 8)
        }
    }

    fun feed(frame: ShortArray): ByteArray? {
        tooLong = false
        val rms = sqrt(frame.sumOf { it.toDouble() * it } / frame.size)
        level = (rms / 4000).coerceAtMost(1.0).toFloat()
        // A steady fan can exceed the initial threshold. Recalibrate on a second
        // of flat energy, not during the changing levels of normal speech.
        minimum = minOf(minimum, rms)
        maximum = maxOf(maximum, rms)
        if (++window == 25) {
            if (maximum < 2 * minimum) {
                floor = minOf(minimum, 1200.0)
                if (active && voiced <= 25) reset()
            }
            minimum = Double.MAX_VALUE
            maximum = 0.0
            window = 0
        }
        val loud = rms > maxOf(185.0, floor * 3)
        if (discard) {
            quiet = if (loud) 0 else quiet + 1
            if (quiet >= 8) { discard = false; quiet = 0 }
            return null
        }
        if (!active) {
            if (!loud) floor += .06 * (rms - floor)
            if (preRoll.size == 9) preRoll.removeFirst()
            preRoll.addLast(frame.copyOf())
            voiced = if (loud) voiced + 1 else maxOf(0, voiced - 1)
            if (voiced >= 3) {
                preRoll.forEach(::append)
                preRoll.clear()
            }
            return null
        }
        append(frame)
        if (loud) voiced++
        quiet = if (loud) 0 else quiet + 1
        if (quiet < 23) {
            // Fail closed rather than send a partial instruction on continuous noise.
            if (audio.size() >= 60 * 32000) {
                tooLong = true
                reset()
            }
            return null
        }
        val segment = if (voiced >= 5) audio.toByteArray() else null
        audio.reset()
        voiced = 0
        quiet = 0
        return segment
    }
}

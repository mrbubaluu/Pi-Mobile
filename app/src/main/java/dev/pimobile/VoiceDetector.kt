package dev.pimobile

import java.io.ByteArrayOutputStream
import kotlin.math.sqrt

/** 32 ms mono frames. Retain the attack; drain packets during speech, not after it. */
internal class VoiceDetector {
    companion object { const val SAMPLES = 512 }
    private val preRoll = ArrayDeque<ShortArray>()
    private val audio = ByteArrayOutputStream()
    private var floor = 70.0
    private var voiced = 0
    private var quiet = 0
    private var discard = false
    private var samples = 0
    private var strong = 0
    val active get() = samples > 0
    val attenuate get() = strong >= 3
    val interrupt get() = strong >= 6
    var tooLong = false
        private set
    var level = 0f
        private set

    fun reset() {
        discard = discard || active || voiced > 0
        preRoll.clear()
        audio.reset()
        samples = 0
        voiced = 0
        quiet = 0
        strong = 0
    }

    private fun append(frame: ShortArray) {
        samples += frame.size
        for (sample in frame) {
            audio.write(sample.toInt())
            audio.write(sample.toInt() shr 8)
        }
    }

    fun drain(): ByteArray? {
        if (audio.size() < 2 * SAMPLES * 2) return null
        return audio.toByteArray().also { audio.reset() }
    }

    fun feed(frame: ShortArray, probability: Float?, playing: Boolean, incomplete: Boolean): ByteArray? {
        tooLong = false
        val rms = sqrt(frame.sumOf { it.toDouble() * it } / frame.size)
        level = (rms / 4000).coerceAtMost(1.0).toFloat()
        val loud = if (probability == null) rms > maxOf(185.0, floor * 3)
            else probability >= (if (playing) .72f else if (active) .35f else .55f) && rms > 35
        if (discard) {
            quiet = if (loud) 0 else quiet + 1
            if (quiet >= 10) { discard = false; quiet = 0 }
            return null
        }
        strong = if (playing && probability != null && probability >= .85f && rms > maxOf(260.0, floor * 3)) strong + 1 else 0
        if (!active) {
            if (!loud && !playing) floor += .06 * (minOf(1200.0, rms) - floor)
            if (preRoll.size == 10) preRoll.removeFirst()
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
        val pause = when {
            incomplete -> 32
            probability == null -> 24
            voiced < 16 -> 15
            else -> 20
        }
        if (samples > 60 * 16000) {
            tooLong = true
            reset()
            return null
        }
        if (quiet < pause) return null
        val segment = if (voiced >= 5) audio.toByteArray() else null
        samples = 0
        voiced = 0
        audio.reset()
        quiet = 0
        strong = 0
        return segment
    }
}

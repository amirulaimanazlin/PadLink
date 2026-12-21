package com.padlink.app.audio

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Automatic gain for the phone's microphone (16-bit little-endian mono PCM, in place). The
 * phone's microphone is quiet, more so from across a desk, so speech is brought up to a steady level:
 * the gain rises slowly while you talk softly, falls quickly when you get loud, stays put
 * during silence (so background noise isn't pumped up between words), and peaks are softly
 * limited instead of clipping.
 */
class MicGain {
    var gain = START_GAIN
        private set

    fun process(pcm: ByteArray, offset: Int, length: Int) {
        val samples = length / 2
        if (samples == 0) return

        var sum = 0.0
        for (i in 0 until samples) {
            val s = sample(pcm, offset + i * 2).toDouble()
            sum += s * s
        }
        val rms = sqrt(sum / samples)

        // Only speech moves the gain; silence and room noise leave it where it is.
        if (rms > NOISE_FLOOR) {
            val wanted = (TARGET_RMS / rms).coerceIn(MIN_GAIN, MAX_GAIN)
            gain = if (wanted < gain) maxOf(wanted, gain * FALL) else minOf(wanted, gain * RISE)
        }

        for (i in 0 until samples) {
            val at = offset + i * 2
            val out = limit(sample(pcm, at) * gain)
            pcm[at] = (out and 0xFF).toByte()
            pcm[at + 1] = (out shr 8).toByte()
        }
    }

    private fun sample(pcm: ByteArray, at: Int): Int =
        ((pcm[at + 1].toInt() shl 8) or (pcm[at].toInt() and 0xFF)).toShort().toInt()

    /** Straight up to KNEE, then gently squeezed into what's left, never past full scale. */
    private fun limit(x: Double): Int {
        val a = abs(x)
        val y = if (a <= KNEE) a else KNEE + (FULL - KNEE) * (1 - 1 / (1 + (a - KNEE) / (FULL - KNEE)))
        return (if (x < 0) -y else y).toInt().coerceIn(-32768, 32767)
    }

    companion object {
        const val TARGET_RMS = 3_300.0   // about -20 dBFS: a clear voice level
        const val NOISE_FLOOR = 180.0    // below this a chunk is silence or room noise
        const val MIN_GAIN = 1.0
        const val MAX_GAIN = 12.0        // about +22 dB at most: a phone across the desk
        const val START_GAIN = 3.0
        const val RISE = 1.03            // per 20 ms chunk: about 1.5 s to double
        const val FALL = 0.8             // per chunk: quick to back off when loud
        const val KNEE = 24_000.0
        const val FULL = 32_767.0
    }
}

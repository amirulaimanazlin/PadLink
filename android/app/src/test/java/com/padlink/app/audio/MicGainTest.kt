package com.padlink.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

class MicGainTest {
    private fun tone(amplitude: Int, samples: Int = 960): ByteArray {
        val pcm = ByteArray(samples * 2)
        for (i in 0 until samples) {
            val s = (amplitude * sin(2 * PI * 300 * i / 48_000.0)).toInt()
            pcm[i * 2] = (s and 0xFF).toByte()
            pcm[i * 2 + 1] = (s shr 8).toByte()
        }
        return pcm
    }

    private fun samples(pcm: ByteArray) = (0 until pcm.size / 2).map {
        ((pcm[it * 2 + 1].toInt() shl 8) or (pcm[it * 2].toInt() and 0xFF)).toShort().toInt()
    }

    private fun rms(pcm: ByteArray) = samples(pcm).let { s -> sqrt(s.sumOf { it.toDouble() * it } / s.size) }

    @Test
    fun softSpeechIsBroughtUpToTheTarget() {
        val gain = MicGain()
        var last = ByteArray(0)
        repeat(200) { last = tone(800).also { gain.process(it, 0, it.size) } } // 4 s of quiet voice
        assertEquals(MicGain.TARGET_RMS, rms(last), MicGain.TARGET_RMS * 0.1)
    }

    @Test
    fun gainNeverGoesPastTheMaximum() {
        val gain = MicGain()
        repeat(500) { tone(300).also { gain.process(it, 0, it.size) } }
        assertTrue(gain.gain <= MicGain.MAX_GAIN)
    }

    @Test
    fun silenceLeavesTheGainAlone() {
        val gain = MicGain()
        repeat(200) { tone(800).also { gain.process(it, 0, it.size) } }
        val before = gain.gain
        repeat(200) { tone(50).also { gain.process(it, 0, it.size) } } // room noise between words
        assertEquals(before, gain.gain, 1e-9)
    }

    @Test
    fun loudPeaksAreLimitedNotWrapped() {
        val gain = MicGain()
        repeat(200) { tone(800).also { gain.process(it, 0, it.size) } } // gain is high now
        val shout = tone(30_000).also { gain.process(it, 0, it.size) }
        val s = samples(shout)
        assertTrue(s.all { it in -32768..32767 })
        // No sign flips from overflow: the peak of the first half-wave stays positive.
        assertTrue(s.take(80).max() > 20_000)
    }

    @Test
    fun loudSpeechQuicklyBacksOff() {
        val gain = MicGain()
        repeat(200) { tone(800).also { gain.process(it, 0, it.size) } }
        repeat(15) { tone(12_000).also { gain.process(it, 0, it.size) } } // 0.3 s of loud voice
        assertTrue(gain.gain < 1.0 + 0.2)
    }
}

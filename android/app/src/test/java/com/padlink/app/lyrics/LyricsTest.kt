package com.padlink.app.lyrics

import com.padlink.app.net.AudioDevice
import com.padlink.app.net.InputEvent
import com.padlink.app.net.NowPlaying
import com.padlink.app.net.PcStatus
import com.padlink.app.net.apply
import com.padlink.app.net.toJson
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class LyricsTest {

    @Test fun parsesLrcWithFractionsAndRepeats() {
        val lines = parseLrc(
            """
            [ar:Someone]
            [00:12.50] First line
            [00:05] Intro
            [01:02.345][02:10.00] Chorus
            [03:00.1]
            not a lyric
            """.trimIndent()
        )
        assertEquals(
            listOf(
                LyricLine(5_000, "Intro"),
                LyricLine(12_500, "First line"),
                LyricLine(62_345, "Chorus"),
                LyricLine(130_000, "Chorus"),
                LyricLine(180_100, ""),
            ),
            lines,
        )
    }

    @Test fun findsTheLineBeingSung() {
        val lines = listOf(LyricLine(1_000, "a"), LyricLine(5_000, "b"), LyricLine(9_000, "c"))
        assertEquals(-1, currentLine(lines, 500))
        assertEquals(0, currentLine(lines, 1_000))
        assertEquals(1, currentLine(lines, 8_999))
        assertEquals(2, currentLine(lines, 60_000))
        assertEquals(-1, currentLine(lines, -1))
    }

    @Test fun simplifiesTitlesForASecondTry() {
        assertEquals("Song", simplifyTitle("Song (feat. Someone)"))
        assertEquals("Song", simplifyTitle("Song - Remastered 2011"))
        assertEquals("Song", simplifyTitle("Song [Official Video]"))
        assertEquals("Live Forever", simplifyTitle("Live Forever"))
    }

    @Test fun nowPlayingPositionMovesWhilePlaying() {
        val s = PcStatus().apply(
            JSONObject("""{"type":"now_playing","title":"T","artist":"A","album":"Al","app":"Spotify","playing":true,"positionMs":10000,"durationMs":200000}"""),
            nowMs = 50_000,
        )!!
        val np = s.nowPlaying!!
        assertEquals("Al", np.album)
        assertEquals(10_000, np.positionAt(50_000))
        assertEquals(13_500, np.positionAt(53_500))
        assertEquals(200_000, np.positionAt(10_000_000)) // never past the end
        assertEquals(10_000, np.copy(playing = false).positionAt(99_000))
        assertEquals(-1, NowPlaying("T", "A", "X", true).positionAt(1))
    }

    @Test fun parsesAudioDevicesAndSendsTheChoice() {
        val s = PcStatus().apply(
            JSONObject(
                """{"type":"audio_devices",
                   "outputs":[{"id":"o1","name":"Speakers","default":true},{"id":"o2","name":"Headphones","default":false},{"name":"no id"}],
                   "inputs":[{"id":"i1","name":"Mic","default":true}]}"""
            )
        )!!
        assertEquals(listOf(AudioDevice("o1", "Speakers", true), AudioDevice("o2", "Headphones", false)), s.audioDevices!!.outputs)
        assertEquals(listOf(AudioDevice("i1", "Mic", true)), s.audioDevices!!.inputs)
        val sent = InputEvent.AudioDeviceSet("o2").toJson()
        assertEquals("audio_device_set", sent.getString("type"))
        assertEquals("o2", sent.getString("id"))
    }
}

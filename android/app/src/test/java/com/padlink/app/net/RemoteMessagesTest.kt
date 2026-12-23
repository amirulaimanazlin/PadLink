package com.padlink.app.net

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteMessagesTest {

    @Test fun volumeMessageUpdatesStatus() {
        val s = PcStatus().apply(JSONObject("""{"type":"volume","available":true,"level":42,"muted":true}"""))
        assertEquals(PcStatus(volume = 42, muted = true), s)
    }

    @Test fun noSpeakersMeansNoVolume() {
        val s = PcStatus(volume = 50).apply(JSONObject("""{"type":"volume","available":false,"level":0,"muted":false}"""))
        assertNull(s!!.volume)
    }

    @Test fun nowPlayingIsParsedAndEmptyMeansNothing() {
        val s = PcStatus().apply(JSONObject("""{"type":"now_playing","title":"Song","artist":"Band","app":"Spotify","playing":true}"""))
        assertEquals(NowPlaying("Song", "Band", "Spotify", true), s!!.nowPlaying)
        val empty = s.apply(JSONObject("""{"type":"now_playing","title":"","artist":"","app":"","playing":false}"""))
        assertNull(empty!!.nowPlaying)
    }

    @Test fun refusedPowerShowsANotice() {
        val s = PcStatus().apply(JSONObject("""{"type":"power_refused","action":"lock"}"""))
        assertTrue(s!!.notice!!.contains("turned off"))
    }

    @Test fun shutdownTimerIsParsedAndSent() {
        assertNull(PcStatus().shutdownTimer)
        val on = PcStatus().apply(JSONObject("""{"type":"shutdown_timer_status","secondsLeft":90}"""), nowMs = 1_000)!!
        assertEquals(ShutdownTimer(91_000), on.shutdownTimer)
        val off = on.apply(JSONObject("""{"type":"shutdown_timer_status","secondsLeft":-1}"""), nowMs = 2_000)!!
        assertEquals(ShutdownTimer(null), off.shutdownTimer)
        val json = InputEvent.ShutdownTimer(30).toJson()
        assertEquals("shutdown_timer", json.getString("type"))
        assertEquals(30, json.getInt("minutes"))
    }

    @Test fun powerMessagesHaveTheRightWireFormat() {
        assertEquals("shutdown", InputEvent.Power(PowerAction.Shutdown).toJson().getString("action"))
    }

    @Test fun activeWindowIsParsedWithItsIcon() {
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())
        val b64 = java.util.Base64.getEncoder().encodeToString(png)
        val s = PcStatus().apply(JSONObject("""{"type":"active_window","title":"Notes - Notepad","app":"Notepad","icon":"$b64"}"""))!!
        assertEquals(ActiveWindow("Notes - Notepad", "Notepad", png), s.activeWindow)
        val noIcon = PcStatus().apply(JSONObject("""{"type":"active_window","title":"Desktop","app":"Explorer","icon":"not base64!"}"""))!!
        assertNull(noIcon.activeWindow!!.iconPng)
        val none = PcStatus().apply(JSONObject("""{"type":"active_window","title":"","app":"","icon":""}"""))!!
        assertNull(none.activeWindow)
    }

    @Test fun otherMessagesAreNotStatus() {
        assertNull(PcStatus().apply(JSONObject("""{"type":"pong","id":1}""")))
    }

    @Test fun sliderDragSendsOnlyTheLatestLevelButKeepsOrder() {
        val out = coalesce(
            listOf(
                InputEvent.VolumeSet(10), InputEvent.VolumeSet(20), InputEvent.VolumeSet(30),
                InputEvent.Media(MediaAction.Mute), InputEvent.VolumeSet(40),
            )
        )
        assertEquals(
            listOf(InputEvent.VolumeSet(30), InputEvent.Media(MediaAction.Mute), InputEvent.VolumeSet(40)),
            out,
        )
    }

    @Test fun messagesHaveTheRightWireFormat() {
        val media = InputEvent.Media(MediaAction.PlayPause).toJson()
        assertEquals("media", media.getString("type"))
        assertEquals("playpause", media.getString("action"))
        assertEquals(100, InputEvent.VolumeSet(150).toJson().getInt("level"))
        assertEquals(
            """["ctrl","shift"]""",
            InputEvent.Key("f5", setOf(Modifier.Shift, Modifier.Ctrl)).toJson().getJSONArray("mods").toString(),
        )
    }
}

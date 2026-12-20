package com.padlink.app.net

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaPlayersTest {

    private val message = JSONObject(
        """{"type":"media_players","players":[
             {"id":"Spotify.exe","app":"Spotify","title":"Song","artist":"Band","album":"LP","playing":false,"current":true,
              "canPrevious":true,"canNext":true,"canSeek":true,"positionMs":1000,"durationMs":200000},
             {"id":"chrome","app":"Chrome","title":"Video","artist":"","playing":true,"current":false,
              "canPrevious":false,"canNext":false,"positionMs":-1,"durationMs":-1},
             {"title":"no id"}]}"""
    )

    @Test fun parsesEveryPlayer() {
        val players = PcStatus().apply(message, nowMs = 5_000)!!.players!!
        assertEquals(listOf("Spotify.exe", "chrome"), players.map { it.id })
        val spotify = players[0]
        assertEquals(NowPlaying("Song", "Band", "Spotify", false, "LP", 1000, 200000, 5_000), spotify.info)
        assertTrue(spotify.current && spotify.canSeek)
        assertFalse(players[1].canNext)
    }

    @Test fun showsWhatThePersonPickedElseWhatsPlaying() {
        val players = PcStatus().apply(message)!!.players!!
        assertEquals("chrome", pickPlayer(players, null)!!.id)          // playing beats current
        assertEquals("Spotify.exe", pickPlayer(players, "Spotify.exe")!!.id)
        assertEquals("chrome", pickPlayer(players, "gone")!!.id)        // picked one closed
        assertEquals("Spotify.exe", pickPlayer(players.map { it.copy(info = it.info.copy(playing = false)) }, null)!!.id)
        assertNull(pickPlayer(emptyList(), null))
    }

    @Test fun controlsOnePlayer() {
        val c = InputEvent.MediaControl("chrome", MediaAction.PlayPause).toJson()
        assertEquals("media_control", c.getString("type"))
        assertEquals("chrome", c.getString("player"))
        assertEquals("playpause", c.getString("action"))
        val s = InputEvent.MediaSeek("Spotify.exe", 61_000).toJson()
        assertEquals("media_seek", s.getString("type"))
        assertEquals(61_000, s.getLong("positionMs"))
    }
}

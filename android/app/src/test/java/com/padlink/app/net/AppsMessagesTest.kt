package com.padlink.app.net

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppsMessagesTest {

    @Test fun windowListIsParsed() {
        val s = PcStatus().apply(JSONObject("""{"type":"windows","items":[
            {"id":1234,"title":"Notes - Notepad","app":"Notepad","icon":"abc","active":true,"minimized":false},
            {"id":0,"title":"bad","app":"","icon":"","active":false,"minimized":false},
            {"id":99,"title":"Music","app":"Spotify","icon":"def","active":false,"minimized":true}]}"""))!!
        assertEquals(
            listOf(
                PcWindow(1234, "Notes - Notepad", "Notepad", "abc", active = true, minimized = false),
                PcWindow(99, "Music", "Spotify", "def", active = false, minimized = true),
            ),
            s.windows,
        )
    }

    @Test fun appIconsAreKeptByKey() {
        val png = byteArrayOf(1, 2, 3)
        val b64 = java.util.Base64.getEncoder().encodeToString(png)
        val s = PcStatus().apply(JSONObject("""{"type":"app_icon","key":"abc","icon":"$b64"}"""))!!
        assertArrayEquals(png, s.appIcons["abc"])
        val bad = s.apply(JSONObject("""{"type":"app_icon","key":"zzz","icon":"%%%"}"""))!!
        assertNull(bad.appIcons["zzz"])
    }

    @Test fun appMessagesHaveTheRightWireFormat() {
        assertEquals("windows_list", InputEvent.WindowsList.toJson().getString("type"))
        val act = InputEvent.WindowAction(42, WindowCommand.Close).toJson()
        assertEquals("window_action", act.getString("type"))
        assertEquals(42L, act.getLong("id"))
        assertEquals("close", act.getString("action"))
        assertEquals("https://a.com", InputEvent.OpenUrl("https://a.com").toJson().getString("url"))
    }

    @Test fun typedAddressesBecomeWebAddresses() {
        assertEquals("https://example.com", webAddressFor("  example.com "))
        assertEquals("http://intranet.local/x", webAddressFor("http://intranet.local/x"))
        assertEquals("https://youtube.com/watch?v=1", webAddressFor("youtube.com/watch?v=1"))
        assertTrue(webAddressFor("cheap flights")!!.startsWith("https://www.google.com/search?q=cheap+flights"))
        assertTrue(webAddressFor("javascript:alert(1)")!!.startsWith("https://www.google.com/search?q="))
        assertTrue(webAddressFor("file:///c:/x.txt")!!.startsWith("https://www.google.com/search?q="))
        assertNull(webAddressFor("   "))
    }
}

package com.padlink.app.update

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleasesTest {
    @Test fun comparesVersions() {
        assertTrue(Releases.isNewer("v1.1.0", "1.0.0"))
        assertTrue(Releases.isNewer("v1.10.0", "1.9.3"))
        assertTrue(Releases.isNewer("2", "1.9.9"))
        assertFalse(Releases.isNewer("v1.1.0", "1.1.0"))
        assertFalse(Releases.isNewer("v1.0.9", "1.1.0"))
        assertFalse(Releases.isNewer("nightly", "1.0.0"))
    }

    private fun release(tag: String, assetName: String = "PadLink.apk", url: String? = null) = JSONObject()
        .put("tag_name", tag)
        .put("assets", JSONArray().put(JSONObject()
            .put("name", assetName)
            .put("size", 123)
            .put("digest", "sha256:abc")
            .put("browser_download_url", url ?: "https://github.com/${Releases.REPO}/releases/download/$tag/$assetName")))

    @Test fun picksTheApkFromANewerRelease() {
        val r = Releases.newerRelease(release("v1.2.0"), "1.1.0")!!
        assertEquals("1.2.0", r.version)
        assertEquals("abc", r.sha256)
        assertEquals(123L, r.size)
    }

    @Test fun ignoresOldReleasesMissingApksAndForeignUrls() {
        assertNull(Releases.newerRelease(release("v1.1.0"), "1.1.0"))
        assertNull(Releases.newerRelease(release("v1.2.0", assetName = "PadLink.exe"), "1.1.0"))
        assertNull(Releases.newerRelease(release("v1.2.0", url = "https://example.com/PadLink.apk"), "1.1.0"))
    }

    @Test fun readsTheChecksumFile() {
        val a = "a".repeat(64)
        val b = "b".repeat(64)
        val sums = "$a *PadLink.exe\n$b  PadLink.apk\n"
        assertEquals(b, Releases.shaFor(sums, "PadLink.apk"))
        assertEquals(a, Releases.shaFor(sums, "PadLink.exe"))
        assertNull(Releases.shaFor("nothoughts PadLink.apk", "PadLink.apk"))
    }
}

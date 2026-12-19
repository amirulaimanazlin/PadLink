package com.padlink.app.net

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipTransferTest {

    private fun roundTrip(clip: Clip, shuffle: Boolean = false): Clip? {
        val parts = clipParts(7, clip).map { it.toJson() }.let { if (shuffle) it.reversed() else it }
        val assembler = ClipAssembler()
        var result: Clip? = null
        parts.forEachIndexed { i, p ->
            val r = assembler.add(p)
            if (i < parts.size - 1) assertNull(r) else result = r
        }
        return result
    }

    @Test fun shortTextIsOnePart() {
        val parts = clipParts(1, Clip.Text("hello"), paste = true)
        assertEquals(1, parts.size)
        assertEquals("clip_part", parts[0].toJson().getString("type"))
        assertTrue(parts[0].toJson().getBoolean("paste"))
        assertEquals(Clip.Text("hello"), roundTrip(Clip.Text("hello")))
    }

    @Test fun longTextIsSplitAndRejoined() {
        val text = buildString { repeat(30_000) { append(('a' + it % 26)) } } + " ünïcödé ✓"
        assertEquals((text.length + ClipLimits.TEXT_PART - 1) / ClipLimits.TEXT_PART, clipParts(1, Clip.Text(text)).size)
        assertEquals(Clip.Text(text), roundTrip(Clip.Text(text), shuffle = true))
    }

    @Test fun imagesSurviveTheTrip() {
        val png = ByteArray(100_000) { (it * 31).toByte() }
        val back = roundTrip(Clip.Image(png)) as Clip.Image
        assertArrayEquals(png, back.png)
    }

    @Test fun partsStayInsideAFrame() {
        val png = ByteArray(200_000) { it.toByte() }
        clipParts(1, Clip.Image(png)).forEach { assertTrue(it.toJson().toString().length < 60_000) }
        val text = "€".repeat(50_000) // 3 bytes each in UTF-8
        clipParts(1, Clip.Text(text)).forEach { assertTrue(it.toJson().toString().toByteArray().size < 60_000) }
    }

    @Test fun aNewTransferReplacesAnUnfinishedOne() {
        val a = ClipAssembler()
        val first = clipParts(1, Clip.Text("x".repeat(30_000)))
        assertNull(a.add(first[0].toJson()))
        val second = clipParts(2, Clip.Text("done")).single()
        assertEquals(Clip.Text("done"), a.add(second.toJson()))
    }

    @Test fun badPartsAreIgnored() {
        val a = ClipAssembler()
        val ok = clipParts(1, Clip.Text("hi")).single().toJson()
        assertNull(a.add(org.json.JSONObject(ok.toString()).put("index", 5)))
        assertNull(a.add(org.json.JSONObject(ok.toString()).put("count", 0)))
        assertNull(a.add(org.json.JSONObject(ok.toString()).put("kind", "file")))
        assertEquals(Clip.Text("hi"), a.add(ok))
    }
}

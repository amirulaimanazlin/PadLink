package com.padlink.app.input

import com.padlink.app.input.TrackpadGestures.Pointer
import com.padlink.app.net.InputEvent
import com.padlink.app.net.MouseButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackpadGesturesTest {
    private val events = mutableListOf<InputEvent>()
    private val g = TrackpadGestures(emit = { events += it })
    private var t = 1_000L

    private fun frame(vararg p: Pointer, dt: Long = 16) {
        t += dt
        g.onFrame(t, p.toList())
    }

    private fun up(dt: Long = 16) = frame(dt = dt)

    /** One finger from (x0,y0) sliding by (dx,dy) over [steps] frames, then lifting. */
    private fun slide(x0: Float, y0: Float, dx: Float, dy: Float, steps: Int = 10, id: Long = 1) {
        frame(Pointer(id, x0, y0))
        for (i in 1..steps) frame(Pointer(id, x0 + dx * i / steps, y0 + dy * i / steps))
        up()
    }

    private fun moves() = events.filterIsInstance<InputEvent.Move>()
    private fun scrolls() = events.filterIsInstance<InputEvent.Scroll>()

    @Test fun tapIsLeftClick() {
        frame(Pointer(1, 100f, 100f))
        frame(Pointer(1, 101f, 100f))
        up()
        assertEquals(listOf(InputEvent.Click(MouseButton.Left)), events)
    }

    @Test fun holdingStillIsRightClickOnce() {
        frame(Pointer(1, 100f, 100f))
        g.onHold(t + 300)
        assertEquals(emptyList<InputEvent>(), events) // not yet
        g.onHold(t + 520)
        g.onHold(t + 700)
        up(dt = 800)
        assertEquals(listOf(InputEvent.Click(MouseButton.Right)), events)
    }

    @Test fun holdingAfterMovingDoesNothing() {
        frame(Pointer(1, 100f, 100f))
        frame(Pointer(1, 130f, 100f))
        g.onHold(t + 600)
        assertTrue(events.none { it is InputEvent.Click })
    }

    @Test fun holdingRightAfterATapKeepsTheDragReady() {
        frame(Pointer(1, 100f, 100f))
        up()
        events.clear()
        frame(Pointer(1, 100f, 100f), dt = 100)
        g.onHold(t + 600)
        assertTrue(events.none { it is InputEvent.Click })
    }

    @Test fun slideMovesPointerInTheSameDirection() {
        slide(100f, 100f, dx = 80f, dy = -40f)
        assertTrue(events.none { it is InputEvent.Click })
        assertTrue(moves().sumOf { it.dx } >= 80)
        assertTrue(moves().sumOf { it.dy } <= -40)
    }

    @Test fun fastSlideGoesFurtherThanSlowSlide() {
        slide(0f, 0f, dx = 100f, dy = 0f, steps = 5)
        val fast = moves().sumOf { it.dx }
        events.clear()
        t += 1_000
        slide(0f, 0f, dx = 100f, dy = 0f, steps = 100)
        val slow = moves().sumOf { it.dx }
        assertTrue("fast=$fast slow=$slow", fast > slow * 1.5)
    }

    @Test fun slowMovementIsNotLostToRounding() {
        frame(Pointer(1, 0f, 0f))
        for (i in 1..200) frame(Pointer(1, i * 0.25f, 0f), dt = 40) // 50 dp total, very slowly
        up()
        assertTrue(moves().sumOf { it.dx } >= 60)
    }

    @Test fun twoFingerTapIsRightClick() {
        frame(Pointer(1, 100f, 100f))
        frame(Pointer(1, 100f, 100f), Pointer(2, 160f, 100f))
        frame(Pointer(2, 160f, 100f))
        up()
        assertEquals(listOf(InputEvent.Click(MouseButton.Right)), events)
    }

    @Test fun twoFingersUpScrollsDownNaturally() {
        frame(Pointer(1, 100f, 300f), Pointer(2, 160f, 300f))
        for (i in 1..10) frame(Pointer(1, 100f, 300f - i * 10), Pointer(2, 160f, 300f - i * 10))
        up()
        assertTrue(events.none { it is InputEvent.Move || it is InputEvent.Click })
        val total = scrolls().sumOf { it.dy }
        assertTrue("total=$total", total <= -240) // ≥ 2 notches down for 100 dp
        assertEquals(0, scrolls().sumOf { it.dx })
    }

    /** Total vertical scroll for two fingers moving up 100 dp with the given settings. */
    private fun scrollUp100(scrollSpeed: Float, natural: Boolean): Int {
        val out = mutableListOf<InputEvent>()
        val gg = TrackpadGestures(emit = { out += it }, scrollSpeed = scrollSpeed, naturalScroll = natural)
        var time = 1_000L
        gg.onFrame(time, listOf(Pointer(1, 100f, 300f), Pointer(2, 160f, 300f)))
        for (i in 1..10) {
            time += 16
            gg.onFrame(time, listOf(Pointer(1, 100f, 300f - i * 10), Pointer(2, 160f, 300f - i * 10)))
        }
        gg.onFrame(time + 16, emptyList())
        return out.filterIsInstance<InputEvent.Scroll>().sumOf { it.dy }
    }

    @Test fun classicScrollingGoesTheOtherWay() {
        val natural = scrollUp100(1f, natural = true)
        val classic = scrollUp100(1f, natural = false)
        assertTrue("natural=$natural classic=$classic", natural < 0 && classic > 0)
        assertTrue(kotlin.math.abs(natural + classic) <= 2)
    }

    @Test fun scrollSpeedScalesScrolling() {
        val normal = scrollUp100(1f, natural = true)
        val double = scrollUp100(2f, natural = true)
        assertTrue("normal=$normal double=$double", kotlin.math.abs(double - 2 * normal) <= 4)
    }

    @Test fun pointerSpeedScalesMovement() {
        fun total(sensitivity: Float): Int {
            val out = mutableListOf<InputEvent>()
            val gg = TrackpadGestures(emit = { out += it }, sensitivity = sensitivity)
            var time = 1_000L
            gg.onFrame(time, listOf(Pointer(1, 0f, 0f)))
            for (i in 1..20) {
                time += 16
                gg.onFrame(time, listOf(Pointer(1, i * 5f, 0f)))
            }
            gg.onFrame(time + 16, emptyList())
            return out.filterIsInstance<InputEvent.Move>().sumOf { it.dx }
        }
        val normal = total(TrackpadGestures.DEFAULT_SENSITIVITY)
        val slow = total(TrackpadGestures.DEFAULT_SENSITIVITY * 0.5f)
        assertTrue("normal=$normal slow=$slow", slow < normal * 0.6 && slow > normal * 0.4)
    }

    @Test fun twoFingersLeftScrollsRight() {
        frame(Pointer(1, 300f, 100f), Pointer(2, 300f, 160f))
        for (i in 1..10) frame(Pointer(1, 300f - i * 10, 100f), Pointer(2, 300f - i * 10, 160f))
        up()
        assertTrue(scrolls().sumOf { it.dx } > 0)
        assertEquals(0, scrolls().sumOf { it.dy })
    }

    @Test fun tapThenSlideDrags() {
        frame(Pointer(1, 100f, 100f))
        up()
        frame(Pointer(2, 102f, 101f), dt = 120)
        for (i in 1..10) frame(Pointer(2, 102f + i * 8, 101f))
        up()
        assertEquals(InputEvent.Click(MouseButton.Left), events.first())
        assertEquals(InputEvent.Button(MouseButton.Left, down = true), events[1])
        assertEquals(InputEvent.Button(MouseButton.Left, down = false), events.last())
        assertTrue(moves().sumOf { it.dx } > 80)
    }

    @Test fun doubleTapIsTwoClicksAndNoDrag() {
        frame(Pointer(1, 100f, 100f)); up()
        frame(Pointer(2, 100f, 100f), dt = 120); up()
        // A third touch right after shouldn't start a drag either.
        frame(Pointer(3, 100f, 100f), dt = 120)
        for (i in 1..10) frame(Pointer(3, 100f + i * 8, 100f))
        up()
        assertEquals(2, events.count { it == InputEvent.Click(MouseButton.Left) })
        assertTrue(events.none { it is InputEvent.Button })
    }

    @Test fun slideLongAfterATapIsJustAMove() {
        frame(Pointer(1, 100f, 100f)); up()
        t += 1_000
        slide(100f, 100f, dx = 50f, dy = 0f, id = 2)
        assertTrue(events.none { it is InputEvent.Button })
    }

    @Test fun resetReleasesAHeldDrag() {
        frame(Pointer(1, 100f, 100f)); up()
        frame(Pointer(2, 100f, 100f), dt = 100)
        for (i in 1..5) frame(Pointer(2, 100f + i * 8, 100f))
        g.reset()
        assertEquals(InputEvent.Button(MouseButton.Left, down = false), events.last())
    }
}

package com.padlink.app.input

import com.padlink.app.net.InputEvent
import com.padlink.app.net.MouseButton
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Laptop-style trackpad gestures, independent of Android so it can be unit-tested.
 *
 * - One finger: move the pointer (faster swipes go further).
 * - Tap: left click. Double tap: double click.
 * - Tap, then touch again and slide: drag (left button held until you lift).
 * - Two-finger tap, or touch and hold still for half a second: right click.
 * - Two-finger slide: scroll, both directions ("natural": content follows your fingers).
 *
 * Feed it every touch frame with [onFrame]; coordinates are in dp.
 */
class TrackpadGestures(
    private val emit: (InputEvent) -> Unit,
    private val sensitivity: Float = DEFAULT_SENSITIVITY,
    /** Multiplies two-finger scrolling (1 = default). */
    private val scrollSpeed: Float = 1f,
    /** True: content follows your fingers (like a phone). False: like a mouse wheel / classic trackpad. */
    private val naturalScroll: Boolean = true,
) {
    data class Pointer(val id: Long, val x: Float, val y: Float)

    private var active = false
    private var startTime = 0L
    private var lastTime = 0L
    private var prev: Map<Long, Pointer> = emptyMap()
    private var maxPointers = 0
    private var travel = 0f
    private var moved = false
    private var tapDrag = false
    private var dragging = false
    private var held = false // this touch already right-clicked by holding still
    private var pendingX = 0f // movement before the slop was crossed, sent once it is
    private var pendingY = 0f

    private var lastTapUp = Long.MIN_VALUE / 2
    private var lastTapX = 0f
    private var lastTapY = 0f

    // Sub-pixel leftovers, so slow movement isn't lost to rounding.
    private var remX = 0f
    private var remY = 0f
    private var remScrollX = 0f
    private var remScrollY = 0f

    /** [pointers] are the fingers currently touching the pad (empty when the last one lifts). */
    fun onFrame(timeMs: Long, pointers: List<Pointer>) {
        if (!active) {
            if (pointers.isEmpty()) return
            start(timeMs, pointers)
            return
        }
        if (pointers.isEmpty()) {
            end(timeMs)
            return
        }

        maxPointers = maxOf(maxPointers, pointers.size)
        val common = pointers.filter { it.id in prev }
        if (common.isNotEmpty()) {
            val dx = common.sumOf { (it.x - prev.getValue(it.id).x).toDouble() }.toFloat() / common.size
            val dy = common.sumOf { (it.y - prev.getValue(it.id).y).toDouble() }.toFloat() / common.size
            val dt = (timeMs - lastTime).coerceAtLeast(1)
            travel += hypot(dx, dy)

            if (maxPointers >= 2) {
                // Two-finger mode for the rest of this gesture, even if one finger lifts early.
                if (pointers.size >= 2 && (moved || travel > SLOP_DP)) {
                    moved = true
                    scroll(dx, dy)
                }
            } else if (moved) {
                move(dx, dy, dt)
            } else {
                pendingX += dx
                pendingY += dy
                if (travel > SLOP_DP) {
                    moved = true
                    if (tapDrag) {
                        dragging = true
                        emit(InputEvent.Button(MouseButton.Left, down = true))
                    }
                    move(pendingX, pendingY, dt)
                }
            }
        }
        prev = pointers.associateBy { it.id }
        lastTime = timeMs
    }

    /**
     * Call now and then while a finger is down (touch frames stop when it's still): one finger
     * held still for [HOLD_MS] right-clicks. Not after a tap (that finger may be about to drag).
     */
    fun onHold(timeMs: Long) {
        if (!active || held || moved || tapDrag || maxPointers != 1) return
        if (timeMs - startTime < HOLD_MS) return
        held = true
        emit(InputEvent.Click(MouseButton.Right))
    }

    /** Ends any gesture, releasing a held drag button. Call when the pad goes away. */
    fun reset() {
        if (dragging) emit(InputEvent.Button(MouseButton.Left, down = false))
        active = false
        dragging = false
        prev = emptyMap()
    }

    private fun start(timeMs: Long, pointers: List<Pointer>) {
        active = true
        startTime = timeMs
        lastTime = timeMs
        prev = pointers.associateBy { it.id }
        maxPointers = pointers.size
        travel = 0f
        moved = false
        dragging = false
        held = false
        pendingX = 0f
        pendingY = 0f
        val p = pointers.first()
        tapDrag = pointers.size == 1 &&
            timeMs - lastTapUp <= TAP_DRAG_WINDOW_MS &&
            hypot(p.x - lastTapX, p.y - lastTapY) <= TAP_DRAG_RADIUS_DP
    }

    private fun end(timeMs: Long) {
        active = false
        val duration = timeMs - startTime
        when {
            dragging -> {
                dragging = false
                emit(InputEvent.Button(MouseButton.Left, down = false))
            }
            moved || held -> Unit
            maxPointers >= 2 && duration <= TWO_FINGER_TAP_MS -> emit(InputEvent.Click(MouseButton.Right))
            maxPointers == 1 && duration <= TAP_MS -> {
                emit(InputEvent.Click(MouseButton.Left))
                // A tap that was itself the 2nd of a double tap doesn't arm another drag.
                lastTapUp = if (tapDrag) Long.MIN_VALUE / 2 else timeMs
                val p = prev.values.firstOrNull()
                if (p != null) {
                    lastTapX = p.x
                    lastTapY = p.y
                }
            }
        }
        prev = emptyMap()
        remScrollX = 0f
        remScrollY = 0f
    }

    private fun move(dxDp: Float, dyDp: Float, dtMs: Long) {
        val speed = hypot(dxDp, dyDp) / dtMs // dp per ms
        val gain = sensitivity * (1f + ACCELERATION * min(speed, MAX_ACCEL_SPEED))
        val fx = dxDp * gain + remX
        val fy = dyDp * gain + remY
        val ix = fx.toInt()
        val iy = fy.toInt()
        remX = fx - ix
        remY = fy - iy
        if (ix != 0 || iy != 0) emit(InputEvent.Move(ix, iy))
    }

    private fun scroll(dxDp: Float, dyDp: Float) {
        // Natural scrolling: fingers up => wheel down (negative); fingers left => wheel right (positive).
        val dir = if (naturalScroll) 1f else -1f
        val fy = dir * dyDp * WHEEL_PER_DP * scrollSpeed + remScrollY
        val fx = -dir * dxDp * WHEEL_PER_DP * scrollSpeed + remScrollX
        // Mostly-vertical swipes shouldn't drift sideways, and vice versa.
        val (sx, sy) = when {
            abs(fy) > abs(fx) * 2 -> 0f to fy
            abs(fx) > abs(fy) * 2 -> fx to 0f
            else -> fx to fy
        }
        val ix = sx.roundToInt()
        val iy = sy.roundToInt()
        remScrollX = sx - ix
        remScrollY = sy - iy
        if (ix != 0 || iy != 0) emit(InputEvent.Scroll(ix, iy))
    }

    companion object {
        const val SLOP_DP = 6f
        const val TAP_MS = 250L
        const val HOLD_MS = 500L
        const val TWO_FINGER_TAP_MS = 350L
        const val TAP_DRAG_WINDOW_MS = 300L
        const val TAP_DRAG_RADIUS_DP = 40f
        const val ACCELERATION = 1.2f
        const val MAX_ACCEL_SPEED = 2.5f // dp/ms
        const val DEFAULT_SENSITIVITY = 1.4f
        const val WHEEL_PER_DP = 3f // 120 = one notch ≈ 40 dp of finger travel
    }
}

package com.padlink.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TabLayoutTest {
    @Test
    fun defaultShowsEverythingInOrder() {
        assertEquals(NavItem.entries, TabLayout().shown)
    }

    @Test
    fun savedLayoutRoundTrips() {
        val layout = TabLayout().move(NavItem.Power, -7).setShown(NavItem.Slides, false)
        val back = TabLayout.parse(layout.orderString(), layout.hiddenString())
        assertEquals(layout, back)
        assertEquals(NavItem.Power, back.shown.first())
        assertFalse(NavItem.Slides in back.shown)
    }

    @Test
    fun unknownIdsAreDroppedAndNewItemsAddedAtTheEnd() {
        val layout = TabLayout.parse("power,old-tab,mouse", "gone")
        assertEquals(listOf(NavItem.Power, NavItem.Mouse), layout.order.take(2))
        assertEquals(NavItem.entries.size, layout.order.size)
        assertTrue(layout.hidden.isEmpty())
    }

    @Test
    fun mouseCanNeverBeHidden() {
        assertTrue(NavItem.Mouse in TabLayout().setShown(NavItem.Mouse, false).shown)
        assertTrue(NavItem.Mouse in TabLayout.parse(null, "mouse,media").shown)
        // Settings neither: it's the way back to this setting.
        assertTrue(NavItem.Settings in TabLayout().setShown(NavItem.Settings, false).shown)
        assertTrue(NavItem.Settings in TabLayout.parse(null, "settings").shown)
    }

    @Test
    fun movingPastTheEndsStaysPut() {
        val layout = TabLayout()
        assertEquals(layout, layout.move(NavItem.Mouse, -1))
        assertEquals(layout, layout.move(NavItem.Settings, 1))
    }
}

package com.padlink.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/** The items of the bottom bar, in their default order. Keys, Clipboard and Settings aren't pages: they open the keyboard or a sheet. */
enum class NavItem(val id: String, val label: String, val icon: ImageVector) {
    Mouse("mouse", "Mouse", PadIcons.Mouse),
    Keys("keys", "Keys", PadIcons.Keyboard),
    Media("media", "Media", PadIcons.MusicNote),
    Discord("discord", "Discord", PadIcons.DiscordLogo),
    Slides("slides", "Slides", PadIcons.Slideshow),
    Screen("screen", "Screen", PadIcons.Monitor),
    Apps("apps", "Apps", PadIcons.Apps),
    Power("power", "Power", PadIcons.Power),
    Clipboard("clipboard", "Clipboard", PadIcons.Clipboard),
    Settings("settings", "Settings", PadIcons.Settings),
}

/** Which bottom-bar items show, and in what order (Settings → Bottom bar). */
data class TabLayout(
    val order: List<NavItem> = NavItem.entries,
    val hidden: Set<NavItem> = emptySet(),
) {
    val shown: List<NavItem> get() = order.filter { it !in hidden }

    fun move(item: NavItem, by: Int): TabLayout {
        val i = order.indexOf(item)
        val j = (i + by).coerceIn(0, order.lastIndex)
        if (i < 0 || i == j) return this
        return copy(order = order.toMutableList().apply { add(j, removeAt(i)) })
    }

    /** Mouse always stays (it's the home page: Back returns to it, the keyboard opens over it), and so does Settings (the way back to this). */
    fun setShown(item: NavItem, show: Boolean): TabLayout =
        if (item in ALWAYS) this else copy(hidden = if (show) hidden - item else hidden + item)

    fun orderString(): String = order.joinToString(",") { it.id }
    fun hiddenString(): String = hidden.joinToString(",") { it.id }

    companion object {
        val ALWAYS = setOf(NavItem.Mouse, NavItem.Settings)

        /** Reads the saved strings; unknown ids are dropped and new items go at the end. */
        fun parse(order: String?, hidden: String?): TabLayout {
            val byId = NavItem.entries.associateBy { it.id }
            val saved = order.orEmpty().split(',').mapNotNull { byId[it.trim()] }.distinct()
            val full = saved + NavItem.entries.filter { it !in saved }
            val off = hidden.orEmpty().split(',').mapNotNull { byId[it.trim()] }.toSet() - ALWAYS
            return TabLayout(full, off)
        }
    }
}

/** Settings section: turn bottom-bar items on and off, and move them up (left) or down (right). */
@Composable
fun TabLayoutSection(layout: TabLayout, onChange: (TabLayout) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("Bottom bar", style = MaterialTheme.typography.titleSmall)
        Text(
            "Choose what's in the bar at the bottom. Up and down move an item left and right. Discord and Slides show only while Discord or a presentation (PowerPoint, Google Slides, Canva…) is open on the PC.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        layout.order.forEachIndexed { i, item ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(item.icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(12.dp))
                Text(item.label, Modifier.weight(1f))
                IconButton(onClick = { onChange(layout.move(item, -1)) }, enabled = i > 0) {
                    Icon(PadIcons.ExpandLess, "Move ${item.label} up")
                }
                IconButton(onClick = { onChange(layout.move(item, 1)) }, enabled = i < layout.order.lastIndex) {
                    Icon(PadIcons.ExpandMore, "Move ${item.label} down")
                }
                if (item in TabLayout.ALWAYS) {
                    Text("Always", Modifier.width(52.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Switch(checked = item !in layout.hidden, onCheckedChange = { onChange(layout.setShown(item, it)) })
                }
            }
        }
        TextButton(onClick = { onChange(TabLayout()) }) { Text("Reset the bottom bar") }
    }
}

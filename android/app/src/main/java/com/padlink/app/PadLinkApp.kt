package com.padlink.app

import android.app.Application
import android.content.Context
import com.padlink.app.companion.ConnectionService
import com.padlink.app.companion.Ringer
import com.padlink.app.companion.Transfers
import com.padlink.app.discovery.DiscoveryClient
import com.padlink.app.net.ConnectionState
import com.padlink.app.net.InputEvent
import com.padlink.app.net.PairingStore
import com.padlink.app.net.PcConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/** "Companion" settings: staying connected in the background, and what the PC does when you leave. */
data class CompanionSettings(
    /** Keeps the connection (with a notification) while PadLink isn't on screen. */
    val stayConnected: Boolean = true,
    /** What the PC does when this phone leaves: none, lock, sleep or shutdown. */
    val awayAction: String = "none",
) {
    companion object {
        val AwayActions = listOf("none", "lock", "sleep", "shutdown")
    }
}

/**
 * The connection lives here rather than in a screen, so it can carry on in the background
 * (Ring my phone, files from the PC, the PC noticing you left) while [ConnectionService] runs.
 */
class PadLinkApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val store by lazy { PairingStore(this) }
    val discovery by lazy { DiscoveryClient(this) }
    /** Only one screen listens for PCs at a time (the socket can't be opened twice). */
    val discoveryLock = Mutex()
    val connection by lazy { PcConnection(store, scope).also { it.extraHandler = ::handle } }
    val transfers by lazy { Transfers(this, connection, scope) }
    val screen by lazy { com.padlink.app.companion.ScreenPeek(connection) }

    private val prefs by lazy { getSharedPreferences("padlink_settings", Context.MODE_PRIVATE) }
    private val _companion by lazy {
        MutableStateFlow(
            CompanionSettings(
                stayConnected = prefs.getBoolean(KEY_STAY, true),
                awayAction = prefs.getString(KEY_AWAY, "none")!!.takeIf { it in CompanionSettings.AwayActions } ?: "none",
            )
        )
    }
    val companion: StateFlow<CompanionSettings> get() = _companion.asStateFlow()

    fun setCompanion(value: CompanionSettings) {
        // Walking away only works if the phone stays connected in the background.
        val v = if (!value.stayConnected) value.copy(awayAction = "none") else value
        _companion.value = v
        prefs.edit().putBoolean(KEY_STAY, v.stayConnected).putString(KEY_AWAY, v.awayAction).apply()
    }

    /** Screens of PadLink on screen now, and view models alive (see [MainViewModel]). */
    @Volatile var visibleScreens = 0
    var liveViewModels = 0

    override fun onCreate() {
        super.onCreate()
        scope.launch {
            combine(connection.state, companion) { state, c -> state to c }.collect { (state, c) ->
                val connected = state is ConnectionState.Connected
                if (c.stayConnected && connected) ConnectionService.start(this@PadLinkApp)
                if (!c.stayConnected) ConnectionService.stop(this@PadLinkApp)
                transfers.onConnection(connected)
            }
        }
        // Tell the PC what to do when this phone leaves: on every connection, and when it changes.
        scope.launch {
            combine(connection.state, companion) { state, c -> (state as? ConnectionState.Connected)?.pc?.id to c.awayAction }
                .distinctUntilChanged()
                .collect { (pcId, action) -> if (pcId != null) connection.send(InputEvent.AwayAction(action)) }
        }
    }

    /** PC → phone messages that aren't status: runs on the connection's thread. */
    private fun handle(message: org.json.JSONObject): Boolean = when (message.optString("type")) {
        "ring" -> {
            Ringer.start(this)
            true
        }
        else -> screen.handle(message) || transfers.handle(message)
    }

    private companion object {
        const val KEY_STAY = "stay_connected"
        const val KEY_AWAY = "away_action"
    }
}

val Context.padLink: PadLinkApp get() = applicationContext as PadLinkApp

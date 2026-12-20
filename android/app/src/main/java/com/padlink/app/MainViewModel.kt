package com.padlink.app

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.padlink.app.discovery.DiscoveryClient
import com.padlink.app.discovery.PcDevice
import com.padlink.app.net.ConnectionState
import com.padlink.app.net.InputEvent
import com.padlink.app.net.MediaAction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.padlink.app.net.PairingStore
import com.padlink.app.net.PcConnection
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainViewModel(app: Application) : AndroidViewModel(app) {

    val store = PairingStore(app)
    val discovery = DiscoveryClient(app)
    val connection = PcConnection(store, viewModelScope)
    val updater = com.padlink.app.update.AppUpdater(app)

    fun checkForUpdates() { viewModelScope.launch { updater.check(manual = true) } }
    fun installUpdate(release: com.padlink.app.update.Release) { viewModelScope.launch { updater.install(release) } }

    /** Off after the user taps Disconnect, so we don't reconnect behind their back. */
    @Volatile private var autoConnect = true
    private var failedRetries = 0

    init {
        // 0. Look for a newer PadLink on GitHub at launch and every 6 hours while the app is open.
        viewModelScope.launch {
            while (true) {
                updater.check()
                delay(6 * 60 * 60 * 1000L)
            }
        }

        // 1. When the PC we last used comes online (or is first seen), connect to it.
        viewModelScope.launch {
            var previouslyOnline = emptySet<String>()
            discovery.devices.collect { devices ->
                val online = devices.filter { it.online }
                val newlyOnline = online.filter { it.id !in previouslyOnline }
                previouslyOnline = online.mapTo(HashSet()) { it.id }

                val pc = newlyOnline.firstOrNull { it.id == store.lastPcId } ?: return@collect
                val state = connection.state.value
                if (state is ConnectionState.Idle || state is ConnectionState.Failed) {
                    failedRetries = 0
                    tryAutoConnect(pc)
                }
            }
        }

        // 2. If a session drops while the PC still looks online (e.g. PadLink restarted quickly),
        //    retry a few times, 3 s apart.
        viewModelScope.launch {
            connection.state.collectLatest { state ->
                when (state) {
                    is ConnectionState.Connected -> failedRetries = 0
                    is ConnectionState.Failed -> {
                        if (failedRetries >= MAX_RETRIES || state.pc.id != store.lastPcId) return@collectLatest
                        delay(3_000)
                        val pc = discovery.devices.value.firstOrNull { it.id == state.pc.id && it.online }
                            ?: return@collectLatest
                        failedRetries++
                        tryAutoConnect(pc)
                    }
                    else -> Unit
                }
            }
        }
    }

    // ------------------------------------------------------------ phone volume buttons

    private val settings = app.getSharedPreferences("padlink_settings", Context.MODE_PRIVATE)
    private val _volumeKeysControlPc = MutableStateFlow(settings.getBoolean(KEY_VOLUME_KEYS, true))
    /** When on (and connected), the phone's volume buttons change the PC's volume instead. */
    val volumeKeysControlPc: StateFlow<Boolean> = _volumeKeysControlPc.asStateFlow()

    private val _trackpad = MutableStateFlow(
        TrackpadSettings(
            pointerSpeed = settings.getFloat(KEY_POINTER_SPEED, 1f),
            scrollSpeed = settings.getFloat(KEY_SCROLL_SPEED, 1f),
            naturalScroll = settings.getBoolean(KEY_NATURAL_SCROLL, true),
            leftHanded = settings.getBoolean(KEY_LEFT_HANDED, false),
        )
    )
    /** Pointer speed, scrolling and left-handed layout (step 10). */
    val trackpad: StateFlow<TrackpadSettings> = _trackpad.asStateFlow()

    fun setTrackpad(value: TrackpadSettings) {
        val v = value.copy(
            pointerSpeed = value.pointerSpeed.coerceIn(TrackpadSettings.MIN_SPEED, TrackpadSettings.MAX_SPEED),
            scrollSpeed = value.scrollSpeed.coerceIn(TrackpadSettings.MIN_SPEED, TrackpadSettings.MAX_SPEED),
        )
        _trackpad.value = v
        settings.edit()
            .putFloat(KEY_POINTER_SPEED, v.pointerSpeed)
            .putFloat(KEY_SCROLL_SPEED, v.scrollSpeed)
            .putBoolean(KEY_NATURAL_SCROLL, v.naturalScroll)
            .putBoolean(KEY_LEFT_HANDED, v.leftHanded)
            .apply()
    }

    fun setVolumeKeysControlPc(on: Boolean) {
        _volumeKeysControlPc.value = on
        settings.edit().putBoolean(KEY_VOLUME_KEYS, on).apply()
    }

    /** The connected screen's tab, remembered across reconnects. */
    var selectedTab = 0

    /** Set by the UI while the Slides panel is showing: volume buttons then change slides. */
    @Volatile var slidesVisible = false

    /** Called for every volume-button event. Returns true if it was used (so the phone ignores it). */
    fun onVolumeKey(up: Boolean, pressed: Boolean, repeatCount: Int): Boolean {
        if (connection.state.value !is ConnectionState.Connected) return false
        val event = when {
            // Clickers send Page Down / Page Up: PowerPoint, Google Slides, PDFs all understand them.
            slidesVisible -> if (repeatCount > 0) null else InputEvent.Key(if (up) "pagedown" else "pageup")
            _volumeKeysControlPc.value -> InputEvent.Media(if (up) MediaAction.VolumeUp else MediaAction.VolumeDown)
            else -> return false
        }
        if (pressed && event != null) connection.send(event)
        return true
    }

    private fun tryAutoConnect(pc: PcDevice) {
        if (autoConnect && store.isPaired(pc.id)) connection.connect(pc)
    }

    /** Works for offline PCs too: tries the last known address. */
    fun onPcTapped(pc: PcDevice) {
        autoConnect = true
        failedRetries = 0
        connection.connect(pc)
    }

    fun disconnect() {
        autoConnect = false
        connection.disconnect()
        com.padlink.app.audio.AudioLink.stop(getApplication())
    }

    /** Phone as the PC's microphone and/or speaker (both off = stop). */
    fun setAudio(pc: PcDevice, mic: Boolean, speaker: Boolean) {
        val key = store.keyFor(pc.id) ?: return
        com.padlink.app.audio.AudioLink.set(getApplication(), pc, key, store.phoneId, mic, speaker)
    }

    fun forget(pc: PcDevice) {
        val state = connection.state.value
        val busyWithIt = (state as? ConnectionState.Connected)?.pc?.id == pc.id ||
            (state as? ConnectionState.Connecting)?.pc?.id == pc.id
        if (busyWithIt) connection.disconnect()
        store.remove(pc.id)
    }

    override fun onCleared() {
        connection.disconnect()
    }

    private companion object {
        const val MAX_RETRIES = 5
        const val KEY_VOLUME_KEYS = "volume_keys_control_pc"
        const val KEY_POINTER_SPEED = "pointer_speed"
        const val KEY_SCROLL_SPEED = "scroll_speed"
        const val KEY_NATURAL_SCROLL = "natural_scroll"
        const val KEY_LEFT_HANDED = "left_handed"
    }
}

/** Trackpad preferences. Speeds are multipliers of the defaults. */
data class TrackpadSettings(
    val pointerSpeed: Float = 1f,
    val scrollSpeed: Float = 1f,
    val naturalScroll: Boolean = true,
    val leftHanded: Boolean = false,
) {
    companion object {
        const val MIN_SPEED = 0.4f
        const val MAX_SPEED = 2.5f
    }
}

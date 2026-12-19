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

    /** Off after the user taps Disconnect, so we don't reconnect behind their back. */
    @Volatile private var autoConnect = true
    private var failedRetries = 0

    init {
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
    }
}

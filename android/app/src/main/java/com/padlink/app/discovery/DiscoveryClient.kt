package com.padlink.app.discovery

import android.content.Context
import android.net.wifi.WifiManager
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketException
import java.net.SocketTimeoutException

data class PcDevice(
    val id: String,
    val name: String,
    /** IP the beacon came from — the address we'll connect to in step 2. */
    val address: String,
    val controlPort: Int,
    /** [SystemClock.elapsedRealtime] of the last beacon. */
    val lastSeenMs: Long,
    val online: Boolean,
)

/**
 * Listens for PC beacons on UDP [Protocol.BEACON_PORT] and keeps a live list of PCs with
 * an online/offline flag. Call [run] from a coroutine; it works until that coroutine is cancelled.
 */
class DiscoveryClient(context: Context) {

    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

    // Only touched from the single coroutine running [run].
    private val known = LinkedHashMap<String, PcDevice>()

    private val _devices = MutableStateFlow<List<PcDevice>>(emptyList())
    val devices: StateFlow<List<PcDevice>> = _devices.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    /** Non-null when discovery can't run (e.g. the port is taken). */
    val error: StateFlow<String?> = _error.asStateFlow()

    suspend fun run(): Unit = withContext(Dispatchers.IO) {
        val lock = wifi.createMulticastLock("padlink-discovery").apply {
            setReferenceCounted(false)
            acquire()
        }
        val socket = try {
            DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                soTimeout = 500
                bind(InetSocketAddress(Protocol.BEACON_PORT))
            }
        } catch (e: SocketException) {
            lock.release()
            _error.value = "Can't listen on UDP ${Protocol.BEACON_PORT}: ${e.message}"
            return@withContext
        }
        _error.value = null

        try {
            val buffer = ByteArray(2048)
            var lastProbe = 0L
            while (isActive) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastProbe >= Protocol.PROBE_INTERVAL_MS) {
                    sendProbe(socket)
                    lastProbe = now
                }
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    socket.receive(packet)
                    handlePacket(packet)
                } catch (_: SocketTimeoutException) {
                    // Normal: lets us re-check timeouts and cancellation twice a second.
                }
                refreshOnline()
            }
        } finally {
            socket.close()
            if (lock.isHeld) lock.release()
            // We stop listening when the screen isn't visible, so we can't vouch for anyone.
            markAllOffline()
        }
    }

    private fun handlePacket(packet: DatagramPacket) {
        val json = try {
            JSONObject(String(packet.data, packet.offset, packet.length, Charsets.UTF_8))
        } catch (_: JSONException) {
            return
        }
        if (json.optString("app") != Protocol.APP) return
        if (json.optInt("v", 0) != Protocol.VERSION) return
        if (json.optString("type") != "beacon") return

        val id = json.optString("id").takeIf { it.isNotBlank() } ?: return
        val device = PcDevice(
            id = id,
            name = json.optString("name").ifBlank { "PC" },
            address = packet.address.hostAddress ?: return,
            controlPort = json.optInt("port", Protocol.CONTROL_PORT),
            lastSeenMs = SystemClock.elapsedRealtime(),
            online = true,
        )
        known[id] = device
        publish()
    }

    private fun refreshOnline() {
        val now = SystemClock.elapsedRealtime()
        var changed = false
        for ((id, device) in known) {
            val online = now - device.lastSeenMs < Protocol.OFFLINE_AFTER_MS
            if (online != device.online) {
                known[id] = device.copy(online = online)
                changed = true
            }
        }
        if (changed) publish()
    }

    private fun markAllOffline() {
        for ((id, device) in known) known[id] = device.copy(online = false)
        publish()
    }

    private fun publish() {
        _devices.value = known.values.sortedWith(
            compareByDescending<PcDevice> { it.online }.thenBy { it.name.lowercase() }
        )
    }

    /** Asks PCs to answer right away instead of waiting for their next 1 s beacon. */
    private fun sendProbe(socket: DatagramSocket) {
        val payload = JSONObject()
            .put("app", Protocol.APP)
            .put("v", Protocol.VERSION)
            .put("type", "probe")
            .toString()
            .toByteArray(Charsets.UTF_8)

        for (target in broadcastAddresses()) {
            try {
                socket.send(DatagramPacket(payload, payload.size, target, Protocol.PROBE_PORT))
            } catch (_: IOException) {
                // Not connected to Wi-Fi, etc. Beacons will still be picked up when it is.
            }
        }
    }

    private fun broadcastAddresses(): Set<InetAddress> {
        val result = linkedSetOf<InetAddress>(InetAddress.getByName("255.255.255.255"))
        try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.interfaceAddresses }
                .mapNotNullTo(result) { it.broadcast }
        } catch (_: SocketException) {
        }
        return result
    }
}

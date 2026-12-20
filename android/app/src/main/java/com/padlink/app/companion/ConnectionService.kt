package com.padlink.app.companion

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.padlink.app.MainActivity
import com.padlink.app.R
import com.padlink.app.net.ConnectionState
import com.padlink.app.padLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Keeps PadLink connected to the PC while it's not on screen (Settings › Stay connected in the
 * background), with a notification saying so. While it runs, the PC can ring this phone and send
 * it files, and it notices when the phone leaves. If the connection drops it tries again for two
 * minutes, then stops.
 */
class ConnectionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var watcher: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("WakelockTimeout") // held exactly as long as the background connection is on
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT) {
            padLink.connection.disconnect()
            stopSelf()
            return START_NOT_STICKY
        }
        val state = padLink.connection.state.value
        try {
            val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(state), type)
        } catch (e: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PadLink:connection").apply { acquire() }
            val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            else @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = applicationContext.getSystemService(WifiManager::class.java)
                .createWifiLock(mode, "PadLink:connection").apply { acquire() }
        }
        if (watcher == null) watcher = scope.launch { watch() }
        return START_NOT_STICKY
    }

    /** Keeps the notification current; reconnects in the background; stops when the user disconnects. */
    private suspend fun watch() {
        val app = padLink
        var failingSince = 0L
        app.connection.state.collectLatest { state ->
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(state))
            when (state) {
                is ConnectionState.Idle -> stopSelf() // the user tapped Disconnect
                is ConnectionState.Connected -> failingSince = 0
                is ConnectionState.Failed -> {
                    if (failingSince == 0L) failingSince = SystemClock.elapsedRealtime()
                    if (SystemClock.elapsedRealtime() - failingSince > GIVE_UP_MS) {
                        stopSelf()
                        return@collectLatest
                    }
                    delay(10_000)
                    // On screen, PadLink reconnects by itself; in the background, this does it.
                    if (app.visibleScreens == 0 && app.store.isPaired(state.pc.id)) app.connection.connect(state.pc)
                }
                else -> Unit
            }
        }
    }

    private fun notification(state: ConnectionState): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Connected to the PC", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "Shown while PadLink stays connected in the background"
                }
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val disconnect = PendingIntent.getService(
            this, 1, Intent(this, ConnectionService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = when (state) {
            is ConnectionState.Connected -> "Connected to ${state.pc.name}"
            is ConnectionState.Connecting -> "Connecting to ${state.pc.name}…"
            is ConnectionState.Failed -> "Lost ${state.pc.name}. Trying again…"
            else -> "Not connected"
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("PadLink")
            .setContentText(text)
            .setContentIntent(open)
            .addAction(0, "Disconnect", disconnect)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
    }

    override fun onDestroy() {
        stopped()
        scope.cancel()
        runCatching { wakeLock?.release() }
        runCatching { wifiLock?.release() }
        wakeLock = null
        wifiLock = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "connection"
        private const val NOTIFICATION_ID = 11
        private const val GIVE_UP_MS = 2 * 60_000L
        private const val ACTION_DISCONNECT = "com.padlink.app.DISCONNECT"
        @Volatile private var running = false

        fun start(context: Context) {
            if (running) return
            running = true
            // Android only lets an app start this while it's on screen; if it refuses, carry on without.
            runCatching { ContextCompat.startForegroundService(context, Intent(context, ConnectionService::class.java)) }
                .onFailure { running = false }
        }

        fun stop(context: Context) {
            if (!running) return
            running = false
            context.stopService(Intent(context, ConnectionService::class.java))
        }

        internal fun stopped() { running = false }
    }
}

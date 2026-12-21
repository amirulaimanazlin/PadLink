package com.padlink.app.audio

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
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.padlink.app.MainActivity
import com.padlink.app.R

/**
 * Keeps [AudioLink] running while the phone is the PC's mic or speaker, also with the screen
 * off: Android only lets apps use the microphone in the background from a foreground service,
 * which shows a notification (with a Stop button).
 */
class AudioService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var highPerfLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("WakelockTimeout") // held exactly as long as the audio is on
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            AudioLink.stop(this)
            stopSelf()
            return START_NOT_STICKY
        }
        val mic = intent?.getBooleanExtra(EXTRA_MIC, false) == true
        val speaker = intent?.getBooleanExtra(EXTRA_SPEAKER, false) == true

        var types = 0
        if (Build.VERSION.SDK_INT >= 29) {
            if (mic) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            if (speaker || types == 0) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(mic, speaker), types)
        } catch (e: Exception) {
            // Android refused (e.g. started from the background): give up quietly.
            AudioLink.stop(this)
            stopSelf()
            return START_NOT_STICKY
        }

        // Keep the CPU and Wi-Fi awake with the screen off, or the sound breaks up.
        if (wakeLock == null) {
            wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PadLink:audio").apply { acquire() }
        }
        if (wifiLock == null) {
            val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            else @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = (applicationContext.getSystemService(WIFI_SERVICE) as WifiManager)
                .createWifiLock(mode, "PadLink:audio").apply { acquire() }
        }
        // The low-latency lock only counts while PadLink is on screen; this one also asks the
        // Wi-Fi to stay out of power saving with the screen off (phones that still honour it).
        if (Build.VERSION.SDK_INT >= 29 && highPerfLock == null) {
            highPerfLock = (applicationContext.getSystemService(WIFI_SERVICE) as WifiManager)
                .createWifiLock(@Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL_HIGH_PERF, "PadLink:audio-hp")
                .apply { acquire() }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wifiLock?.let { if (it.isHeld) it.release() }
        highPerfLock?.let { if (it.isHeld) it.release() }
        highPerfLock = null
        wakeLock = null
        wifiLock = null
        super.onDestroy()
    }

    private fun notification(mic: Boolean, speaker: Boolean): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Phone as mic / speaker", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, AudioService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val what = when {
            mic && speaker -> "This phone is the PC's microphone and speaker"
            mic -> "This phone is the PC's microphone"
            else -> "Playing the PC's sound on this phone"
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("PadLink")
            .setContentText(what)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "audio"
        private const val NOTIFICATION_ID = 47
        private const val ACTION_STOP = "com.padlink.app.audio.STOP"
        private const val EXTRA_MIC = "mic"
        private const val EXTRA_SPEAKER = "speaker"

        fun start(context: Context, mic: Boolean, speaker: Boolean) {
            val intent = Intent(context, AudioService::class.java)
                .putExtra(EXTRA_MIC, mic)
                .putExtra(EXTRA_SPEAKER, speaker)
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }
    }
}

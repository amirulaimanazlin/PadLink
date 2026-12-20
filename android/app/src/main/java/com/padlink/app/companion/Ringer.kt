package com.padlink.app.companion

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.padlink.app.MainActivity
import com.padlink.app.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * "Ring my phone" from the PC's tray menu: plays the alarm sound loudly (also on silent) and
 * vibrates for up to 30 s, until stopped from PadLink or its notification.
 */
object Ringer {
    private const val CHANNEL = "ring"
    private const val NOTIFICATION_ID = 7
    private const val MAX_MS = 30_000L

    private val _ringing = MutableStateFlow(false)
    val ringing: StateFlow<Boolean> = _ringing.asStateFlow()

    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var savedVolume = -1
    private val timeout = Runnable { stopNow() }
    private lateinit var appContext: Context

    fun start(context: Context) = main.post {
        appContext = context.applicationContext
        if (player != null) return@post
        val audio = appContext.getSystemService(AudioManager::class.java)
        savedVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0) }

        val uri = RingtoneManager.getActualDefaultRingtoneUri(appContext, RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getActualDefaultRingtoneUri(appContext, RingtoneManager.TYPE_RINGTONE)
            ?: Settings.System.DEFAULT_RINGTONE_URI
        player = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setDataSource(appContext, uri)
                isLooping = true
                prepare()
                start()
            }
        }.getOrNull()
        vibrator().let { v ->
            runCatching { v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 600, 400), 0)) }
        }
        showNotification()
        _ringing.value = true
        main.postDelayed(timeout, MAX_MS)
    }

    fun stop() = main.post { stopNow() }

    private fun stopNow() {
        if (!_ringing.value && player == null) return
        main.removeCallbacks(timeout)
        player?.runCatching { stop(); release() }
        player = null
        runCatching { vibrator().cancel() }
        if (savedVolume >= 0) {
            runCatching { appContext.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, savedVolume, 0) }
            savedVolume = -1
        }
        appContext.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        _ringing.value = false
    }

    private fun vibrator(): Vibrator =
        if (Build.VERSION.SDK_INT >= 31) appContext.getSystemService(VibratorManager::class.java).defaultVibrator
        else @Suppress("DEPRECATION") appContext.getSystemService(Vibrator::class.java)

    private fun showNotification() {
        val manager = appContext.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Ring my phone", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null) }
            )
        }
        val stop = PendingIntent.getBroadcast(
            appContext, 0, Intent(appContext, StopRingReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = PendingIntent.getActivity(
            appContext, 3, Intent(appContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(appContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Your PC is ringing this phone")
            .setContentText("Tap Stop when you've found it.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(open)
            .setDeleteIntent(stop)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) } // no notification permission: the sound still plays
    }
}

/** The notification's Stop button. */
class StopRingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Ringer.stop().let { }
}

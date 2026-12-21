package com.padlink.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.padlink.app.net.ConnectionState
import com.padlink.app.ui.MainScreen
import com.padlink.app.ui.PadLinkTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge() // so Compose sees the on-screen keyboard's size (safeDrawingPadding)
        super.onCreate(savedInstanceState)

        // Look for a newer PadLink each time the app comes on screen (unless it looked in the last
        // 10 minutes), and every 30 minutes while it stays open.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.updater.check(maxAgeMs = 10 * 60 * 1000L)
                while (true) {
                    kotlinx.coroutines.delay(30 * 60 * 1000L)
                    vm.updater.check()
                }
            }
        }

        // Listen for PCs only while the app is on screen (releases the Wi-Fi lock otherwise).
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                padLink.visibleScreens++
                try {
                    padLink.discoveryLock.withLock { vm.discovery.run() }
                } finally {
                    padLink.visibleScreens--
                }
            }
        }

        if (savedInstanceState == null && handleShare(intent)) return

        setContent {
            PadLinkTheme {
                MainScreen(vm)
                val ringing by com.padlink.app.companion.Ringer.ringing.collectAsStateWithLifecycle()
                if (ringing) com.padlink.app.ui.RingDialog { com.padlink.app.companion.Ringer.stop() }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    /**
     * Android's share menu → Send to PC. Returns true if this screen was only for that and has
     * closed (already connected: it sends in the background).
     */
    private fun handleShare(intent: Intent?): Boolean {
        if (intent == null || (intent.action != Intent.ACTION_SEND && intent.action != Intent.ACTION_SEND_MULTIPLE)) return false
        val uris = ArrayList<Uri>()
        if (intent.action == Intent.ACTION_SEND) {
            streamExtra(intent)?.let { uris += it }
        } else {
            uris += streamListExtra(intent)
        }
        val texts = if (uris.isEmpty()) listOfNotNull(intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()) else emptyList()
        if (uris.isEmpty() && texts.isEmpty()) return false
        // Keep access to the shared files after this screen closes.
        uris.forEach { runCatching { grantUriPermission(packageName, it, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
        vm.transfers.share(texts, uris)

        val state = vm.connection.state.value
        val what = if (uris.size > 1) "${uris.size} files" else if (uris.size == 1) "the file" else "it"
        return if (state is ConnectionState.Connected) {
            Toast.makeText(this, "Sending $what to ${state.pc.name}", Toast.LENGTH_SHORT).show()
            finish()
            true
        } else {
            Toast.makeText(this, "Connect to your PC and PadLink sends $what", Toast.LENGTH_LONG).show()
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun streamExtra(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri

    @Suppress("DEPRECATION")
    private fun streamListExtra(intent: Intent): List<Uri> =
        (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)).orEmpty().take(100)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) {
            val used = vm.onVolumeKey(
                up = code == KeyEvent.KEYCODE_VOLUME_UP,
                pressed = event.action == KeyEvent.ACTION_DOWN,
                repeatCount = event.repeatCount,
            )
            if (used) return true
        }
        return super.dispatchKeyEvent(event)
    }
}

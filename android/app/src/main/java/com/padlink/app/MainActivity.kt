package com.padlink.app

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.padlink.app.ui.MainScreen
import com.padlink.app.ui.PadLinkTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge() // so Compose sees the on-screen keyboard's size (safeDrawingPadding)
        super.onCreate(savedInstanceState)

        // Listen for PCs only while the app is on screen (releases the Wi-Fi lock otherwise).
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.discovery.run()
            }
        }

        setContent {
            PadLinkTheme {
                MainScreen(vm)
            }
        }
    }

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

package io.github.oluengo.mimamori

import android.app.KeyguardManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.oluengo.mimamori.ui.CameraRoot
import io.github.oluengo.mimamori.ui.MimamoriTheme
import io.github.oluengo.mimamori.ui.ModeScreen
import io.github.oluengo.mimamori.ui.ViewerPairingScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.getBooleanExtra(FROM_BOOT, false) && !getSystemService(KeyguardManager::class.java).isDeviceSecure && Build.VERSION.SDK_INT >= 27) {
            // Without a screen lock, this is how the camera gets to start after a restart.
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        val bars = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        setContent {
            MimamoriTheme {
                val context = LocalContext.current
                val store = remember { Store(context.applicationContext) }
                var mode by remember { mutableStateOf(store.mode) }
                fun choose(next: Mode?) {
                    if (next == null) CameraService.stop(context)
                    store.mode = next
                    mode = next
                }
                when (mode) {
                    null -> ModeScreen(::choose)
                    Mode.CAMERA -> CameraRoot(onChangeMode = { choose(null) })
                    Mode.VIEWER -> ViewerPairingScreen(onChangeMode = { choose(null) })
                }
            }
        }
    }

    companion object {
        const val FROM_BOOT = "from_boot"
    }
}

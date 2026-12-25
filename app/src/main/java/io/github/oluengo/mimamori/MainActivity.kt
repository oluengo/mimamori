package io.github.oluengo.mimamori

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.oluengo.mimamori.ui.Appearance
import io.github.oluengo.mimamori.ui.CameraRoot
import io.github.oluengo.mimamori.ui.MimamoriTheme
import io.github.oluengo.mimamori.ui.ModeScreen
import io.github.oluengo.mimamori.ui.UpdateQuestion
import io.github.oluengo.mimamori.ui.ViewerPairingScreen
import io.github.oluengo.mimamori.ui.isDark
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.getBooleanExtra(FROM_BOOT, false) && !getSystemService(KeyguardManager::class.java).isDeviceSecure && Build.VERSION.SDK_INT >= 27) {
            // Without a screen lock, this is how the camera gets to start after a restart.
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        if (savedInstanceState == null) show(intent)
        Store(this).settleUpdates()
        Appearance.load(Store(this))
        setContent {
            val dark = isDark()
            SideEffect {
                val clear = android.graphics.Color.TRANSPARENT
                val bars = SystemBarStyle.auto(clear, clear) { dark }
                enableEdgeToEdge(bars, bars)
            }
            MimamoriTheme {
                val context = LocalContext.current
                val store = remember { Store(context.applicationContext) }
                var mode by remember { mutableStateOf(store.mode) }
                fun choose(next: Mode?) {
                    if (next == null) CameraService.stop(context)
                    store.mode = next
                    mode = next
                    ViewerService.update(context)
                }
                mode?.let { UpdateQuestion(it) }
                when (mode) {
                    null -> ModeScreen(::choose)
                    Mode.CAMERA -> CameraRoot(onChangeMode = { choose(null) })
                    Mode.VIEWER -> ViewerPairingScreen(onChangeMode = { choose(null) })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        show(intent)
    }

    /** From a notification: straight to that camera. */
    private fun show(intent: Intent) {
        intent.getStringExtra(CAMERA)?.let { toShow.value = it }
    }

    override fun attachBaseContext(context: Context) = super.attachBaseContext(Appearance.wrap(context))

    companion object {
        const val FROM_BOOT = "from_boot"
        const val CAMERA = "camera"

        /** Camera whose notification was tapped, until its live view is on screen. */
        val toShow = MutableStateFlow<String?>(null)
    }
}

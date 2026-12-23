package io.github.oluengo.mimamori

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
import io.github.oluengo.mimamori.ui.CameraPairingScreen
import io.github.oluengo.mimamori.ui.MimamoriTheme
import io.github.oluengo.mimamori.ui.ModeScreen
import io.github.oluengo.mimamori.ui.ViewerPairingScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        setContent {
            MimamoriTheme {
                val context = LocalContext.current
                val store = remember { Store(context.applicationContext) }
                var mode by remember { mutableStateOf(store.mode) }
                fun choose(next: Mode?) {
                    store.mode = next
                    mode = next
                }
                when (mode) {
                    null -> ModeScreen(::choose)
                    Mode.CAMERA -> CameraPairingScreen(onChangeMode = { choose(null) })
                    Mode.VIEWER -> ViewerPairingScreen(onChangeMode = { choose(null) })
                }
            }
        }
    }
}

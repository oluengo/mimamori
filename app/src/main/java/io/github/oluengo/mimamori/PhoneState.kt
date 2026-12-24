package io.github.oluengo.mimamori

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.Settings

/** Battery and permissions of this phone. */
class PhoneState(val level: Int, val charging: Boolean, val temperature: Float, val unrestricted: Boolean, val canAutostart: Boolean) {
    companion object {
        fun read(context: Context): PhoneState {
            val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            fun value(key: String) = battery?.getIntExtra(key, 0) ?: 0
            return PhoneState(
                level = value(BatteryManager.EXTRA_LEVEL) * 100 / value(BatteryManager.EXTRA_SCALE).coerceAtLeast(1),
                charging = value(BatteryManager.EXTRA_PLUGGED) != 0,
                temperature = value(BatteryManager.EXTRA_TEMPERATURE) / 10f,
                unrestricted = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName),
                canAutostart = Settings.canDrawOverlays(context),
            )
        }
    }
}

package io.github.oluengo.mimamori.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.oluengo.mimamori.CameraService
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.ServiceState
import io.github.oluengo.mimamori.Store
import kotlinx.coroutines.delay

private fun canUseCamera(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

/** Camera mode: keeps the service running and shows its state, or the linking screen. */
@Composable
fun CameraRoot(onChangeMode: () -> Unit) {
    val context = LocalContext.current
    val store = remember { Store(context.applicationContext) }
    val service by CameraService.state.collectAsStateWithLifecycle()
    var linking by rememberSaveable { mutableStateOf(store.viewers.isEmpty()) }
    var asked by rememberSaveable { mutableStateOf(false) }

    fun startIfPossible() {
        if (store.cameraOn && canUseCamera(context)) CameraService.start(context)
    }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { startIfPossible() }
    fun askPermissions() {
        val permissions = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33) permissions += Manifest.permission.POST_NOTIFICATIONS
        ask.launch(permissions.toTypedArray())
    }
    // Resumed, and not before: Android only lets a visible app start using the camera.
    LifecycleResumeEffect(Unit) {
        if (!canUseCamera(context) && !asked) {
            asked = true
            askPermissions()
        } else {
            startIfPossible()
        }
        onPauseOrDispose { }
    }

    if (linking) {
        BackHandler { linking = false }
        CameraPairingScreen(onBack = { linking = false })
    } else {
        CameraHome(
            service = service,
            viewers = store.viewers.size,
            onViewers = { linking = true },
            onToggle = {
                store.cameraOn = !service.running
                when {
                    service.running -> CameraService.stop(context)
                    canUseCamera(context) -> CameraService.start(context)
                    // After two refusals Android no longer shows the question.
                    else -> openSettings(context, Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                }
            },
            onChangeMode = onChangeMode,
        )
    }
}

private class Look(dark: Boolean) {
    val background = if (dark) Color.Black else Palette.background
    val card = if (dark) Color.Black else Color.White
    val text = if (dark) Color(0xFFD4D4D0) else Palette.text
    val muted = if (dark) Color(0xFFA3A39E) else Palette.muted
    val line = if (dark) Color(0xFF2A2A2C) else Palette.line
}

@Composable
private fun CameraHome(service: ServiceState, viewers: Int, onViewers: () -> Unit, onToggle: () -> Unit, onChangeMode: () -> Unit) {
    val context = LocalContext.current
    var dark by rememberSaveable { mutableStateOf(false) }
    val look = Look(dark)
    var phone by remember { mutableStateOf(PhoneState.read(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(5000)
            phone = PhoneState.read(context)
        }
    }
    LifecycleResumeEffect(Unit) {
        phone = PhoneState.read(context)
        onPauseOrDispose { }
    }

    Column(
        Modifier.fillMaxSize().background(look.background).safeDrawingPadding().padding(horizontal = 22.dp, vertical = 16.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.mode_camera) + " · " + Build.MODEL,
                Modifier.weight(1f).semantics { heading() },
                color = look.text, fontSize = 20.sp, fontWeight = FontWeight.Bold,
            )
            IconButton({ dark = !dark }) { Icon(painterResource(R.drawable.ic_moon), stringResource(R.string.dark_mode), tint = look.text) }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
            val status = when {
                !service.running -> R.string.state_off
                service.cameraError -> R.string.state_camera_error
                service.watching > 0 -> R.string.state_live
                else -> R.string.state_ready
            }
            Fact(look, stringResource(R.string.state), stringResource(status))
            if (service.running) {
                Fact(look, stringResource(R.string.watching_now), service.watching.toString())
                Fact(look, stringResource(R.string.citrine_relay), stringResource(if (service.relayUp) R.string.relay_on else R.string.relay_off))
            }
            val battery = if (phone.charging) R.string.battery_charging else R.string.battery_not_charging
            Fact(look, stringResource(R.string.battery), stringResource(battery, phone.level))
            Fact(look, stringResource(R.string.temperature), "%.0f °C".format(phone.temperature))
            if (!phone.unrestricted) {
                PlainButton(stringResource(R.string.battery_optimization), Modifier.fillMaxWidth()) {
                    @SuppressLint("BatteryLife")
                    val action = Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
                    openSettings(context, action)
                }
            }
            if (!phone.canAutostart) {
                PlainButton(stringResource(R.string.autostart), Modifier.fillMaxWidth()) {
                    Toast.makeText(context, R.string.autostart_hint, Toast.LENGTH_LONG).show()
                    openSettings(context, Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                }
            }
        }
        Text(stringResource(R.string.camera_home_note), color = look.muted, fontSize = 12.sp, lineHeight = 17.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PlainButton(stringResource(R.string.viewers_button, viewers), Modifier.weight(1f), onViewers)
            MainButton(stringResource(if (service.running) R.string.stop_camera else R.string.start_camera), Modifier.weight(1f), onToggle)
        }
        LinkButton(stringResource(R.string.change_mode), Modifier.align(Alignment.CenterHorizontally), look.muted, onChangeMode)
    }
}

@Composable
private fun Fact(look: Look, name: String, value: String) = Surface(
    Modifier.fillMaxWidth(), RoundedCornerShape(12.dp), look.card, border = BorderStroke(1.dp, look.line),
) {
    Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp)) {
        Text(name, color = look.muted, fontSize = 14.sp)
        Text(value, Modifier.weight(1f), color = look.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
    }
}

private class PhoneState(val level: Int, val charging: Boolean, val temperature: Float, val unrestricted: Boolean, val canAutostart: Boolean) {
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

private fun openSettings(context: Context, action: String) {
    runCatching { context.startActivity(Intent(action, Uri.fromParts("package", context.packageName, null))) }
}

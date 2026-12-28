package io.github.oluengo.mimamori.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.oluengo.mimamori.CameraService
import io.github.oluengo.mimamori.PhoneState
import io.github.oluengo.mimamori.Mode
import io.github.oluengo.mimamori.Permission
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.ServiceState
import io.github.oluengo.mimamori.Store
import io.github.oluengo.mimamori.Tailscale
import io.github.oluengo.mimamori.allows
import io.github.oluengo.mimamori.live.CameraStatus
import io.github.oluengo.mimamori.nostr.Keys
import io.github.oluengo.mimamori.nostr.Nip19
import io.github.oluengo.mimamori.tor.Tor
import io.github.oluengo.mimamori.tor.Onion as CameraOnion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private fun canUseCamera(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

/** Camera mode: keeps the service running and shows its state, or the linking screen. */
@Composable
fun CameraRoot(onChangeMode: () -> Unit) {
    val context = LocalContext.current
    val store = remember { Store(context.applicationContext) }
    val service by CameraService.state.collectAsStateWithLifecycle()
    // Until somebody is linked, the code is what is needed.
    var page by rememberSaveable { mutableStateOf(if (store.viewers.isEmpty()) Page.PEOPLE else Page.HOME) }
    var cameFromIndex by rememberSaveable { mutableStateOf(false) }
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

    fun toggle() {
        store.cameraOn = !service.running
        when {
            service.running -> CameraService.stop(context)
            canUseCamera(context) -> CameraService.start(context)
            // After two refusals Android no longer shows the question.
            else -> openSettings(context, Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        }
    }

    if (service.proposed.isNotEmpty() && page != Page.PEOPLE) AlertDialog(
        onDismissRequest = {},
        title = { Title(stringResource(R.string.add_people), 18) },
        text = { Note(stringResource(R.string.add_people_note) + "\n\n" + service.proposed.joinToString("\n") { "· " + it.name }, color = Palette.text) },
        confirmButton = { LinkButton(stringResource(R.string.add), color = Palette.accent) { CameraService.current?.answerProposed(true) } },
        dismissButton = { LinkButton(stringResource(R.string.cancel)) { CameraService.current?.answerProposed(false) } },
    )

    when (page) {
        Page.PEOPLE -> {
            val back = { page = if (cameFromIndex) Page.INDEX else Page.HOME }
            BackHandler(onBack = back)
            CameraPairingScreen(onBack = back)
        }
        Page.HOME -> CameraHome(service, store, onSettings = { page = Page.INDEX }, onToggle = ::toggle)
        else -> CameraSettingsPages(
            page, service, store,
            onOpen = {
                cameFromIndex = true
                page = it
            },
            onToggle = ::toggle,
            onChangeMode = onChangeMode,
        )
    }
}

private enum class Page(val title: Int = R.string.tab_settings) {
    HOME, INDEX,
    CAMERA(R.string.mode_camera), ALERTS(R.string.alerts), RECORDINGS(R.string.recordings), PEOPLE(R.string.people), WEB(R.string.web_viewer),
    GENERAL(R.string.general), NOSTR(R.string.nostr), UPDATES(R.string.updates), PRIVACY(R.string.privacy), ABOUT(R.string.about),
}

@Composable
private fun rememberPhone(): PhoneState {
    val context = LocalContext.current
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
    return phone
}

@Composable
private fun CameraHome(service: ServiceState, store: Store, onSettings: () -> Unit, onToggle: () -> Unit) = Screen {
    val phone = rememberPhone()
    val hasTailscale by produceState<Boolean?>(null) {
        while (true) {
            value = withContext(Dispatchers.IO) { Tailscale.address() != null }
            delay(5000)
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { Title(store.cameraName, 24) }
        IconButton(onSettings) { Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.tab_settings), tint = Palette.text) }
    }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(14.dp)) {
        UpdateNotice()
        ClipWarnings(null, service.lowSpace, service.waiting)
        val status = when {
            !service.running -> R.string.state_off
            service.cameraError -> R.string.state_camera_error
            service.recording -> R.string.state_recording
            service.armed -> R.string.state_armed
            else -> R.string.state_paused
        }
        Column(
            Modifier.fillMaxWidth().background(Palette.soft, RoundedCornerShape(20.dp)).padding(horizontal = 18.dp, vertical = 26.dp),
            Arrangement.spacedBy(10.dp),
            Alignment.CenterHorizontally,
        ) {
            Icon(painterResource(R.drawable.ic_shield), null, Modifier.size(44.dp), tint = Palette.accent)
            Title(stringResource(status), 22, TextAlign.Center)
            val detail = when {
                !service.running -> stringResource(R.string.off_note)
                !service.armed && !service.recording -> stringResource(R.string.paused_note)
                service.lastMotion != 0L -> stringResource(R.string.last_motion, whenText(service.lastMotion))
                else -> stringResource(R.string.watch_note)
            }
            Note(detail, align = TextAlign.Center)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Fact(stringResource(R.string.watching_now), if (service.watching == 0) stringResource(R.string.nobody) else service.watching.toString())
            Fact(stringResource(R.string.clips), "${service.clips} · ${sizeText(service.clipBytes)}")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Fact(stringResource(R.string.battery), "${phone.level} %" + if (phone.charging) " ⚡" else "")
            Fact(stringResource(R.string.temperature), "%.0f °C".format(phone.temperature))
        }
        // Citrine and Tailscale only matter to those who do not come through Tor.
        val direct = store.viewers.any { !it.tor }
        if (service.running && (service.relayUp || direct)) Health(service.relayUp, stringResource(if (service.relayUp) R.string.citrine_ok else R.string.citrine_down))
        // Only if somebody comes that way.
        if (service.running && remember(service) { store.viewers.any { it.tor } }) {
            val onion by CameraOnion.address.collectAsStateWithLifecycle()
            var console by remember { mutableStateOf(false) }
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { console = !console },
                Arrangement.spacedBy(8.dp),
                Alignment.CenterVertically,
            ) {
                Onion(onion != null, 18.dp, dark = false)
                val ready by Tor.ready.collectAsStateWithLifecycle()
                Text(if (ready && onion == null) stringResource(R.string.tor_publishing) else torText(), color = Palette.muted, fontSize = 13.sp)
            }
            // While it starts, without asking.
            if (console || onion == null) TorConsole()
        }
        hasTailscale?.takeIf { it || direct }?.let { up -> Health(up, stringResource(if (up) R.string.tailscale_up else R.string.tailscale_down)) }
    }
    if (service.running) {
        MainButton(stringResource(if (service.armed) R.string.pause else R.string.watch), Modifier.fillMaxWidth()) {
            CameraService.current?.setArmed(!service.armed)
        }
    } else {
        MainButton(stringResource(R.string.start_camera), Modifier.fillMaxWidth(), onToggle)
    }
}

@Composable
private fun RowScope.Fact(name: String, value: String) = Surface(
    Modifier.weight(1f), RoundedCornerShape(12.dp), Palette.card, border = BorderStroke(1.dp, Palette.line),
) {
    Column(Modifier.padding(12.dp), Arrangement.spacedBy(4.dp)) {
        Text(name, color = Palette.muted, fontSize = 12.sp)
        Text(value, color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Health(good: Boolean, text: String) = Row(Modifier, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    Box(Modifier.size(8.dp).background(if (good) Color(0xFF16A34A) else Color(0xFFDC2626), CircleShape))
    Text(text, color = if (good) Palette.muted else Palette.danger, fontSize = 13.sp)
}

@Composable
private fun CameraSettingsPages(page: Page, service: ServiceState, store: Store, onOpen: (Page) -> Unit, onToggle: () -> Unit, onChangeMode: () -> Unit) {
    val back = { onOpen(if (page == Page.INDEX) Page.HOME else Page.INDEX) }
    BackHandler(onBack = back)
    // Asked again now and then: a viewer may be changing it too.
    var status by remember { mutableStateOf(CameraService.current?.ownStatus()) }
    LaunchedEffect(service) {
        while (true) {
            status = CameraService.current?.ownStatus()
            delay(1000)
        }
    }
    // Each page begins at its top, and the index stays where it was.
    val indexScroll = rememberScrollState()
    val set: SetCamera = { key, value -> CameraService.current?.setOwn(key, value) }
    Column(Modifier.fillMaxSize().background(Palette.background).safeDrawingPadding()) {
        PageHeader(stringResource(page.title), back)
        Column(Modifier.weight(1f).verticalScroll(if (page == Page.INDEX) indexScroll else key(page) { rememberScrollState() }).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp)) {
            val current = status
            when (page) {
                Page.CAMERA -> ThisCamera(current, set, service, onToggle, onChangeMode)
                Page.ALERTS -> Section {
                    Note(stringResource(R.string.alerts_camera_note))
                    val told = store.viewers.filter { (it.notify || it.alerts.isNotEmpty()) && it.permissions.allows(Permission.CLIPS) }
                    Note(if (told.isEmpty()) stringResource(R.string.alerts_nobody) else told.joinToString("\n") { "· " + it.name }, color = Palette.text)
                }
                Page.RECORDINGS -> if (current == null) Note(stringResource(R.string.start_first)) else WatchSettings(current, set, null)
                Page.WEB -> if (current == null) Note(stringResource(R.string.start_first)) else WebPage(listOf(Triple(current.name, current, set)))
                Page.GENERAL -> GeneralPage()
                Page.NOSTR -> CameraNostrPage(remember { Nip19.npub(Keys.publicKey(store.privateKey(Mode.CAMERA))) }, service.relayUp)
                Page.UPDATES -> UpdatesPage(Mode.CAMERA)
                Page.PRIVACY -> PrivacyPage(Mode.CAMERA)
                Page.ABOUT -> AboutPage()
                else -> SettingsIndex(
                    listOf(
                        Entry(R.drawable.ic_camera, stringResource(R.string.mode_camera), current?.let { "${it.name} · ${it.lines}p" } ?: stringResource(R.string.state_off)) { onOpen(Page.CAMERA) },
                        Entry(R.drawable.ic_bell, stringResource(R.string.alerts), stringResource(R.string.alerts_count, store.viewers.count { it.notify || it.alerts.isNotEmpty() })) { onOpen(Page.ALERTS) },
                        Entry(R.drawable.ic_clips, stringResource(R.string.recordings), stringResource(R.string.sensitivity, store.sensitivity)) { onOpen(Page.RECORDINGS) },
                        Entry(R.drawable.ic_people, stringResource(R.string.people), stringResource(R.string.people_count, store.viewers.size)) { onOpen(Page.PEOPLE) },
                        Entry(R.drawable.ic_web, stringResource(R.string.web_viewer), stringResource(if (store.web) R.string.on else R.string.off)) { onOpen(Page.WEB) },
                    ),
                    commonEntries(Mode.CAMERA) { onOpen(Page.valueOf(it.name)) },
                )
            }
        }
    }
}

/** What is only about this phone as a camera. */
@Composable
private fun ThisCamera(status: CameraStatus?, set: SetCamera, service: ServiceState, onToggle: () -> Unit, onChangeMode: () -> Unit) {
    val context = LocalContext.current
    val phone = rememberPhone()
    if (status == null) {
        Note(stringResource(R.string.start_first))
    } else {
        Section { NameSetting(status, set) }
        PictureSettings(status, set)
    }
    if (!phone.unrestricted || !phone.canAutostart) Section(stringResource(R.string.this_phone)) {
        if (!phone.unrestricted) PlainButton(stringResource(R.string.battery_optimization), Modifier.fillMaxWidth()) {
            @SuppressLint("BatteryLife")
            val action = Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
            openSettings(context, action)
        }
        if (!phone.canAutostart) PlainButton(stringResource(R.string.autostart), Modifier.fillMaxWidth()) {
            Toast.makeText(context, R.string.autostart_hint, Toast.LENGTH_LONG).show()
            openSettings(context, Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
        }
    }
    Section {
        PlainButton(stringResource(if (service.running) R.string.stop_camera else R.string.start_camera), Modifier.fillMaxWidth(), onToggle)
        PlainButton(stringResource(R.string.change_mode), Modifier.fillMaxWidth(), onChangeMode)
    }
    Note(stringResource(R.string.camera_home_note))
}

internal fun openSettings(context: Context, action: String) {
    runCatching { context.startActivity(Intent(action, Uri.fromParts("package", context.packageName, null))) }
}

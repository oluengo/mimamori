package io.github.oluengo.mimamori.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.oluengo.mimamori.Dates
import io.github.oluengo.mimamori.NoticeTest
import io.github.oluengo.mimamori.PhoneState
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.Store
import io.github.oluengo.mimamori.ViewerService
import io.github.oluengo.mimamori.account.AccountModel
import io.github.oluengo.mimamori.account.Profile
import io.github.oluengo.mimamori.nostr.Net
import io.github.oluengo.mimamori.nostr.Nip19
import io.github.oluengo.mimamori.nostr.unhex

/** A camera in the list of alerts. */
class AlertSource(
    val pubkey: String,
    val name: String,
    /** Account that gets this camera's alerts; empty for none, null if it cannot be asked now. */
    val account: String?,
    /** How the last test went. */
    val tested: Boolean?,
    /** Message relays of the account that did not take it. */
    val refused: String,
    val onSet: (String) -> Unit,
    val onTest: () -> Unit,
)

/** Opens Amber, or the bunker's page, when the account needs the user. */
@Composable
fun SignerCalls(model: AccountModel) {
    val context = LocalContext.current
    val call by model.signer.call.collectAsStateWithLifecycle()
    val approval by model.signer.approval.collectAsStateWithLifecycle()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { model.signer.call.value?.finish(it.data) }
    LaunchedEffect(call) { call?.let { next -> runCatching { launcher.launch(next.intent) }.onFailure { next.finish(null) } } }
    LaunchedEffect(approval) {
        approval?.let {
            open(context, it)
            model.signer.approvalShown()
        }
    }
}

/** Account, relays and backup. [relays] are those of the cameras, by name. */
@Composable
fun NostrPage(model: AccountModel, relays: List<Pair<String, String>>, onLeave: (String) -> Unit, onRestored: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val account = state.account
    if (account == null) {
        Section(stringResource(R.string.account)) {
            Note(stringResource(R.string.account_note))
            if (remember { model.signer.hasAmber() }) {
                MainButton(stringResource(if (state.busy) R.string.wait else R.string.enter_amber), Modifier.fillMaxWidth(), model::enterWithAmber)
            }
            var address by remember { mutableStateOf("") }
            OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), label = { Text("bunker://…") }, singleLine = true)
            if (address.isNotBlank()) {
                PlainButton(stringResource(if (state.busy) R.string.wait else R.string.enter_bunker), Modifier.fillMaxWidth()) { model.enterWithBunker(address) }
            }
            state.error?.let { Note(stringResource(it), color = Palette.danger) }
        }
        if (relays.isNotEmpty()) Section(stringResource(R.string.relays)) {
            relays.forEach { (camera, address) -> RelayLine("Citrine · $camera", address) }
        }
        return
    }

    Section(stringResource(R.string.account)) {
        val npub = remember(account) { Nip19.npub(account.pubkey.unhex()) }
        val short = npub.take(12) + "…" + npub.takeLast(5)
        val name = state.profile?.name.orEmpty()
        LaunchedEffect(account.pubkey) { model.lookProfile() }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Avatar(state.profile)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(name.ifEmpty { short }, color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val signer = if (account.bunker != null) "Bunker" else "Amber"
                Text(if (name.isEmpty()) signer else "$short · $signer", color = Palette.muted, fontSize = 12.sp)
            }
        }
        PlainButton(stringResource(R.string.leave), Modifier.fillMaxWidth()) {
            onLeave(account.pubkey)
            model.leave()
        }
    }

    var own by remember { mutableStateOf<Pair<List<String>?, List<String>?>?>(null) }
    LaunchedEffect(account.pubkey) { own = Net.outbox(account.pubkey) to Net.inbox(account.pubkey) }
    Section(stringResource(R.string.relays)) {
        relays.forEach { (camera, address) -> RelayLine("Citrine · $camera", address) }
        val none = stringResource(if (own == null) R.string.wait else R.string.no_relays)
        RelayLine(stringResource(R.string.relays_backup), own?.first?.joinToString("\n") ?: none)
        RelayLine(stringResource(R.string.relays_alerts), own?.second?.joinToString("\n") ?: none)
    }

    var choosingPassword by remember { mutableStateOf(false) }
    Section(stringResource(R.string.backup)) {
        Note(stringResource(R.string.backup_note))
        val found = state.found
        if (found != null) {
            Note(stringResource(R.string.backup_found, dateText(found)), color = Palette.text)
            MainButton(stringResource(if (state.busy) R.string.wait else R.string.restore), Modifier.fillMaxWidth()) { model.restore(onRestored) }
            PlainButton(stringResource(R.string.keep_this_phone), Modifier.fillMaxWidth(), model::replace)
        } else {
            Note(
                when {
                    state.pending -> stringResource(R.string.backup_pending)
                    state.savedAt == 0L -> stringResource(R.string.backup_none)
                    else -> stringResource(R.string.backup_saved, dateText(state.savedAt))
                },
                color = Palette.text,
            )
            PlainButton(stringResource(if (state.busy) R.string.wait else R.string.save_now), Modifier.fillMaxWidth(), model::saveNow)
            SwitchRow(stringResource(R.string.backup_password), stringResource(R.string.backup_password_note), state.hasPassword, enabled = !state.busy) {
                if (it) choosingPassword = true else model.setPassword(null)
            }
        }
        if (!state.asksPassword) state.error?.let { Note(stringResource(it), color = Palette.danger) }
    }

    if (choosingPassword) PasswordDialog(new = true, error = null, busy = false, onCancel = { choosingPassword = false }) {
        choosingPassword = false
        model.setPassword(it)
    }
    if (state.asksPassword) PasswordDialog(new = false, state.error?.let { stringResource(it) }, state.busy, model::cancelPassword) { model.unlock(it, onRestored) }
}

/** The picture, or the first letter of the name meanwhile. */
@Composable
private fun Avatar(profile: Profile?) {
    val context = LocalContext.current
    var image by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(profile?.picture) { image = profile?.image(context.applicationContext) }
    Box(Modifier.size(48.dp).clip(CircleShape).background(Palette.soft), Alignment.Center) {
        val picture = image
        if (picture != null) {
            Image(picture.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else if (!profile?.name.isNullOrEmpty()) {
            Text(profile!!.name.take(1).uppercase(), color = Palette.accent, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        } else {
            Icon(painterResource(R.drawable.ic_user), null, Modifier.size(22.dp), tint = Palette.accent)
        }
    }
}

/** Which cameras tell this account when something moves. */
@Composable
fun AlertsPage(model: AccountModel, cameras: List<AlertSource>, onEnter: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val account = state.account
    PhoneNotices(cameras)
    Section(stringResource(R.string.nostr_message)) {
        Note(stringResource(R.string.alerts_note))
        if (account == null) {
            Note(stringResource(R.string.alerts_need_account), color = Palette.text)
            MainButton(stringResource(R.string.enter), Modifier.fillMaxWidth(), onEnter)
            return@Section
        }
        cameras.forEach { camera ->
            val on = camera.account == account.pubkey
            SwitchRow(
                camera.name,
                if (camera.account == null) stringResource(R.string.not_connected) else null,
                on,
                enabled = camera.account != null,
            ) { camera.onSet(if (it) account.pubkey else "") }
            if (on) {
                LinkButton(stringResource(R.string.test_alert), color = Palette.accent, onClick = camera.onTest)
                camera.tested?.let {
                    Note(stringResource(if (it) R.string.test_sent else R.string.test_failed), color = if (it) Palette.muted else Palette.danger)
                    if (camera.refused.isNotEmpty()) Note(stringResource(R.string.inbox_refused, camera.refused), color = Palette.danger)
                }
            }
        }
    }
}

/** Turns the notifications of this phone on or off, asking Android first if needed. */
@Composable
private fun rememberNoticesSwitch(onDone: (Boolean) -> Unit): (Boolean) -> Unit {
    val context = LocalContext.current
    fun turn(to: Boolean) {
        Store(context.applicationContext).run {
            notify = to
            offerNotify = false
        }
        ViewerService.update(context)
        onDone(to)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { turn(true) }
    return {
        if (it && Build.VERSION.SDK_INT >= 33 && !NotificationManagerCompat.from(context).areNotificationsEnabled()) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        else turn(it)
    }
}

/** Once a camera is linked, so that nobody has to find it in the settings. */
@Composable
fun OfferNotices(onAccepted: () -> Unit) {
    val context = LocalContext.current
    val store = remember { Store(context.applicationContext) }
    // One question at a time.
    var asking by remember { mutableStateOf(store.offerNotify && !store.notify && store.updateAsked) }
    val turn = rememberNoticesSwitch {
        asking = false
        if (it) onAccepted()
    }
    if (asking) AlertDialog(
        onDismissRequest = {},
        title = { Title(stringResource(R.string.offer_notify), 18) },
        text = { Note(stringResource(R.string.offer_notify_note), color = Palette.text) },
        confirmButton = { LinkButton(stringResource(R.string.yes), color = Palette.accent) { turn(true) } },
        dismissButton = { LinkButton(stringResource(R.string.not_now)) { turn(false) } },
    )
}

/** Notifications on this phone, without any account. */
@Composable
private fun PhoneNotices(cameras: List<AlertSource>) {
    val context = LocalContext.current
    val store = remember { Store(context.applicationContext) }
    val manager = remember { NotificationManagerCompat.from(context) }
    var on by remember { mutableStateOf(store.notify) }
    var allowed by remember { mutableStateOf(true) }
    var unrestricted by remember { mutableStateOf(true) }
    val connected by ViewerService.connected.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        // They may have been changed in Android's settings.
        allowed = manager.areNotificationsEnabled()
        unrestricted = PhoneState.read(context).unrestricted
        onPauseOrDispose { }
    }
    val turn = rememberNoticesSwitch {
        on = it
        allowed = manager.areNotificationsEnabled()
    }
    Section(stringResource(R.string.notify_title)) {
        Segments(listOf(false to stringResource(R.string.no), true to stringResource(R.string.yes)), on, turn)
        Note(stringResource(if (on) R.string.notify_on_note else R.string.notify_off_note))
        if (!on) return@Section
        if (!allowed) {
            Note(stringResource(R.string.notify_blocked), color = Palette.danger)
            PlainButton(stringResource(R.string.android_settings), Modifier.fillMaxWidth()) {
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                runCatching { context.startActivity(intent) }
            }
        }
        if (!unrestricted) {
            Note(stringResource(R.string.notify_sleep))
            PlainButton(stringResource(R.string.battery_optimization), Modifier.fillMaxWidth()) {
                @SuppressLint("BatteryLife")
                val action = Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
                openSettings(context, action)
            }
        }
        val away = cameras.filter { it.pubkey !in connected }
        if (away.isNotEmpty()) Note(stringResource(R.string.notify_away, away.joinToString { it.name }))
        if (connected.isNotEmpty()) {
            val test by ViewerService.test.collectAsStateWithLifecycle()
            PlainButton(stringResource(R.string.notify_test), Modifier.fillMaxWidth()) { if (test != NoticeTest.WAITING) ViewerService.tryIt() }
            when (test) {
                NoticeTest.WAITING -> Note(stringResource(R.string.notify_test_wait))
                NoticeTest.ARRIVED -> Note(stringResource(if (allowed) R.string.notify_test_arrived else R.string.notify_blocked), color = if (allowed) Palette.text else Palette.danger)
                NoticeTest.FAILED -> Note(stringResource(R.string.notify_test_failed), color = Palette.danger)
                null -> Unit
            }
        }
    }
    if (on && cameras.isNotEmpty()) Section {
        Note(stringResource(R.string.notify_example))
        Row(
            Modifier.fillMaxWidth().background(Palette.background, RoundedCornerShape(18.dp)).padding(12.dp),
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
        ) {
            Box(Modifier.size(36.dp).background(Palette.accent, CircleShape), Alignment.Center) {
                Icon(painterResource(R.drawable.ic_viewer), null, Modifier.size(20.dp), tint = Palette.onAccent)
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val now = remember { System.currentTimeMillis() }
                Text(stringResource(R.string.motion_in, cameras.first().name), color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(Dates.shortDay(context, now) + " · " + Dates.time(context, now), color = Palette.muted, fontSize = 13.sp)
            }
        }
        Note(stringResource(R.string.notify_tap))
    }
}

@Composable
private fun PasswordDialog(new: Boolean, error: String?, busy: Boolean, onCancel: () -> Unit, onDone: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val ready = !busy && if (new) password.length >= 8 && password == again else password.isNotEmpty()
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Title(stringResource(R.string.backup_password), 18) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PasswordField(stringResource(R.string.password), password) { password = it }
                if (new) {
                    PasswordField(stringResource(R.string.password_again), again) { again = it }
                    Note(stringResource(R.string.password_note))
                }
                if (error != null) Note(error, color = Palette.danger)
            }
        },
        confirmButton = {
            LinkButton(stringResource(if (busy) R.string.wait else if (new) R.string.save else R.string.restore), color = if (ready) Palette.accent else Palette.muted) {
                if (ready) onDone(password)
            }
        },
        dismissButton = { LinkButton(stringResource(R.string.cancel), onClick = onCancel) },
    )
}

@Composable
private fun PasswordField(label: String, value: String, onChange: (String) -> Unit) = OutlinedTextField(
    value, onChange, Modifier.fillMaxWidth(),
    label = { Text(label) },
    singleLine = true,
    visualTransformation = PasswordVisualTransformation(),
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
)

@Composable
private fun dateText(seconds: Long): String = DateUtils.formatDateTime(
    LocalContext.current, seconds * 1000, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
)

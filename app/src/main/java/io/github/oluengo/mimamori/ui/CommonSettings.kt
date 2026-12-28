package io.github.oluengo.mimamori.ui

import android.app.Activity
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.oluengo.mimamori.BuildConfig
import io.github.oluengo.mimamori.CITRINE_PORT
import io.github.oluengo.mimamori.CameraService
import io.github.oluengo.mimamori.Mode
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.Store
import io.github.oluengo.mimamori.Tailscale
import io.github.oluengo.mimamori.account.Profile
import io.github.oluengo.mimamori.nostr.Net
import io.github.oluengo.mimamori.nostr.Nip19
import io.github.oluengo.mimamori.nostr.unhex
import io.github.oluengo.mimamori.tor.Tor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The part of the settings that Usus, Wavestr, Tansu and Mimamori share, in the same order. */
enum class Common(@StringRes val title: Int, @DrawableRes val icon: Int) {
    GENERAL(R.string.general, R.drawable.ic_brush),
    NOSTR(R.string.nostr, R.drawable.ic_user),
    UPDATES(R.string.updates, R.drawable.ic_update),
    PRIVACY(R.string.privacy, R.drawable.ic_lock),
    ABOUT(R.string.about, R.drawable.ic_info),
}

private val languages = listOf("ca" to "Català", "es" to "Español", "en" to "English")

val installedVersion = "${BuildConfig.VERSION_NAME} · beta"

@Composable
fun commonEntries(mode: Mode, onOpen: (Common) -> Unit): List<Entry> {
    val context = LocalContext.current
    val store = remember { Store(context.applicationContext) }
    val theme by Appearance.theme.collectAsState()
    return Common.entries.map { block ->
        val summary = when (block) {
            Common.GENERAL -> {
                val code = Appearance.language(context, store)
                val language = languages.find { it.first == code }?.second ?: stringResource(R.string.language_device)
                "$language · ${stringResource(theme.label)}"
            }
            Common.NOSTR -> when {
                mode == Mode.CAMERA -> stringResource(R.string.nostr_camera_summary)
                else -> store.account?.let { account -> Profile.known(store)?.name?.ifEmpty { null } ?: shortNpub(account.pubkey) } ?: stringResource(R.string.no_account)
            }
            Common.UPDATES -> installedVersion
            Common.PRIVACY -> stringResource(R.string.connects_to)
            Common.ABOUT -> stringResource(R.string.about_summary)
        }
        Entry(block.icon, stringResource(block.title), summary) { onOpen(block) }
    }
}

private fun shortNpub(pubkey: String) = Nip19.npub(pubkey.unhex()).let { it.take(12) + "…" + it.takeLast(6) }

@Composable
fun GeneralPage() {
    val context = LocalContext.current
    val store = remember { Store(context.applicationContext) }
    val theme by Appearance.theme.collectAsState()
    val accent by Appearance.accent.collectAsState()
    var language by remember { mutableStateOf(Appearance.language(context, store)) }
    Section(stringResource(R.string.language)) {
        Column {
            (listOf(null to stringResource(R.string.language_device)) + languages).forEach { (code, name) ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(language == code, role = Role.RadioButton) {
                        language = code
                        Appearance.setLanguage(context, store, code)
                        if (Build.VERSION.SDK_INT < 33) (context as? Activity)?.recreate()
                    },
                    Arrangement.spacedBy(12.dp),
                    Alignment.CenterVertically,
                ) {
                    RadioButton(language == code, null)
                    Text(name, color = Palette.text, fontSize = 14.sp)
                }
            }
        }
    }
    Section(stringResource(R.string.theme)) {
        Segments(listOf(Theme.LIGHT, Theme.DARK, Theme.AUTO).map { it to stringResource(it.label) }, theme) {
            store.theme = it
            Appearance.theme.value = it
        }
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Accent.entries.forEach { option ->
                val name = stringResource(option.label)
                val chosen = option == accent
                Box(
                    Modifier.size(44.dp)
                        .selectable(chosen, role = Role.RadioButton) {
                            store.accent = option
                            Appearance.accent.value = option
                        }
                        .border(3.dp, if (chosen) Palette.text else Color.Transparent, CircleShape)
                        .padding(6.dp)
                        .background(option.light, CircleShape)
                        .semantics { contentDescription = name },
                )
            }
        }
    }
}

/** Every address the app talks to, and whether it does so now. */
@Composable
fun PrivacyPage(mode: Mode) {
    val context = LocalContext.current
    val store = remember { Store(context.applicationContext) }
    var tailscale by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { tailscale = withContext(Dispatchers.IO) { Tailscale.address() != null } }
    val relays = when (mode) {
        Mode.CAMERA -> store.web || store.viewers.any { it.alerts.isNotEmpty() }
        Mode.VIEWER -> store.account != null
    }
    val service by CameraService.state.collectAsStateWithLifecycle()
    Section(stringResource(R.string.connects_to)) {
        Destination("Tailscale", tailscale, stringResource(R.string.uses_tailscale))
        val citrine = when (mode) {
            Mode.CAMERA -> service.relayUp || store.viewers.any { !it.tor }
            Mode.VIEWER -> store.cameras.any { !Tor.isOnion(it.relay) }
        }
        Destination("Citrine", citrine, stringResource(R.string.uses_citrine))
        val tor = when (mode) {
            Mode.CAMERA -> store.viewers.any { it.tor }
            Mode.VIEWER -> store.cameras.any { Tor.isOnion(it.relay) }
        }
        Destination("Tor", tor, stringResource(R.string.uses_tor))
        Destination(
            stringResource(R.string.public_relays), relays,
            stringResource(if (mode == Mode.CAMERA) R.string.uses_relays_camera else R.string.uses_relays_viewer),
        )
        Destination("GitHub", store.autoUpdate, stringResource(R.string.uses_github))
        Destination("rizful.com", false, stringResource(R.string.uses_lightning))
    }
    Note(stringResource(R.string.privacy_videos), color = Palette.text)
    Note(stringResource(R.string.privacy_tracking))
}

@Composable
private fun Destination(name: String, on: Boolean, text: String) = Column(Modifier.padding(vertical = 4.dp), Arrangement.spacedBy(3.dp)) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f), color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text(stringResource(if (on) R.string.in_use else R.string.not_in_use), color = if (on) Palette.accent else Palette.muted, fontSize = 12.sp)
    }
    Note(text)
}

/** The camera has a key of its own and needs no account. */
@Composable
fun CameraNostrPage(npub: String, relayUp: Boolean) {
    val context = LocalContext.current
    val store = remember { Store(context.applicationContext) }
    Section(stringResource(R.string.account)) {
        Note(stringResource(R.string.camera_account_note))
        Text(npub, color = Palette.muted, fontSize = 12.sp)
        PlainButton(stringResource(R.string.copy_npub), Modifier.fillMaxWidth()) { copy(context, npub) }
    }
    Section(stringResource(R.string.relays)) {
        RelayLine("Citrine", "ws://127.0.0.1:$CITRINE_PORT · " + stringResource(if (relayUp) R.string.in_use else R.string.not_connected))
        RelayLine(stringResource(R.string.public_relays), if (store.web) Net.defaults.joinToString("\n") else stringResource(R.string.relays_only_web))
    }
    Section(stringResource(R.string.backup)) { Note(stringResource(R.string.camera_backup_note)) }
}

@Composable
fun RelayLine(name: String, text: String) = Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(name, color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    Note(text)
}

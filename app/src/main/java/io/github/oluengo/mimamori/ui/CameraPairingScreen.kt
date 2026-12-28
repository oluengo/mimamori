package io.github.oluengo.mimamori.ui

import android.content.Intent
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import io.github.oluengo.mimamori.CameraModel
import io.github.oluengo.mimamori.PairRequest
import io.github.oluengo.mimamori.Peer
import io.github.oluengo.mimamori.Permission
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.expired
import io.github.oluengo.mimamori.nostr.Nip19
import io.github.oluengo.mimamori.nostr.unhex

@Composable
fun CameraPairingScreen(onBack: () -> Unit, model: CameraModel = viewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    LifecycleStartEffect(model) {
        model.start()
        onStopOrDispose { model.stop() }
    }
    var adding by rememberSaveable { mutableStateOf(false) }
    // Once accepted or rejected, back to the list.
    var asked by remember { mutableStateOf(false) }
    val request = state.request
    LaunchedEffect(request) {
        if (request == null && asked) adding = false
        asked = request != null
    }
    BackHandler(adding) { adding = false }
    Screen {
        Title(stringResource(if (adding) R.string.add_somebody else R.string.people))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (request != null) {
                Ask(request, isFirst = state.viewers.isEmpty(), model::reject, model::approve)
            } else if (adding || state.viewers.isEmpty()) {
                Code(state.qr, state.tor, model::choose) { if (state.tor) TorConsole() else Note(stringResource(R.string.no_tailscale), color = Palette.danger) }
                // Through Tor, Citrine is not needed.
                if (state.relayDown && !state.tor) Note(stringResource(R.string.camera_relay_down), color = Palette.danger)
                if (state.notAllowed && !state.tor) AllowInCitrine(model.npub)
                state.refused?.takeIf { !state.tor }?.let { Note(stringResource(R.string.relay_refused, it), color = Palette.danger) }
                if (state.viewers.isEmpty()) Note(stringResource(R.string.no_viewers))
            } else {
                PeopleList(state.viewers, onAdd = { adding = true }, model::change, model::remove) { master, onEdit ->
                    if (master != null) MasterHere(master, onEdit) { model.remove(master) }
                    else ChooseMaster(state.viewers.filter { !it.web }, model::chooseMaster)
                }
            }
        }
        PlainButton(stringResource(R.string.back), Modifier.fillMaxWidth()) { if (adding) adding = false else onBack() }
    }
}

/** The master on top, and below everybody else, who can be changed. */
@Composable
internal fun PeopleList(
    people: List<Peer>,
    onAdd: () -> Unit,
    onChange: (Peer) -> Unit,
    onRemove: (Peer) -> Unit,
    top: @Composable (master: Peer?, onEdit: () -> Unit) -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    people.find { it.pubkey == editing }?.let { person ->
        ViewerDialog(
            person,
            onSave = {
                onChange(it)
                editing = null
            },
            onRemove = {
                onRemove(person)
                editing = null
            },
            onClose = { editing = null },
        )
    }
    val master = people.find { it.master }
    top(master) { editing = master?.pubkey }
    val (browsers, phones) = people.filter { !it.master }.partition { it.web }
    phones.forEach { ViewerRow(it) { editing = it.pubkey } }
    if (browsers.isNotEmpty()) {
        Text(stringResource(R.string.browsers), Modifier.padding(start = 4.dp, top = 4.dp), color = Palette.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        browsers.forEach { ViewerRow(it) { editing = it.pubkey } }
        Note(stringResource(R.string.browsers_note))
    }
    MainButton(stringResource(R.string.add_somebody), Modifier.fillMaxWidth(), onClick = onAdd)
}

@Composable
internal fun MasterCard(name: String, note: String, more: @Composable ColumnScope.() -> Unit = {}) = Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    color = Palette.card,
    border = BorderStroke(1.5.dp, Palette.accent),
) {
    Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(2.dp)) {
        Text(name + " · " + stringResource(R.string.master), color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text(note, color = Palette.muted, fontSize = 12.sp, lineHeight = 17.sp)
        more()
    }
}

/** On the camera's phone, the only place where the master can be removed. */
@Composable
private fun MasterHere(master: Peer, onEdit: () -> Unit, onRemove: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Title(stringResource(R.string.remove_master), 18) },
        text = { Note(stringResource(R.string.remove_master_note, master.name), color = Palette.text) },
        confirmButton = {
            LinkButton(stringResource(R.string.remove), color = Palette.danger) {
                asking = false
                onRemove()
            }
        },
        dismissButton = { LinkButton(stringResource(R.string.cancel)) { asking = false } },
    )
    MasterCard(master.name, (if (master.tor) "Tor · " else "") + stringResource(R.string.master_note)) {
        if (master.move != 0L) Text(stringResource(R.string.will_change, wayName(master.tor)), color = Palette.accent, fontSize = 12.sp)
        Row(Modifier.fillMaxWidth(), Arrangement.End) {
            LinkButton(stringResource(R.string.remove), color = Palette.danger) { asking = true }
            LinkButton(stringResource(R.string.change), color = Palette.accent, onClick = onEdit)
        }
    }
}

@Composable
private fun ChooseMaster(people: List<Peer>, onChoose: (Peer) -> Unit) = Card {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp)) {
        Title(stringResource(R.string.no_master), 16)
        Note(stringResource(if (people.isEmpty()) R.string.no_master_browsers else R.string.no_master_note))
        people.forEach { PlainButton(stringResource(R.string.choose_master, it.name), Modifier.fillMaxWidth()) { onChoose(it) } }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) = Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    color = Palette.card,
    border = BorderStroke(1.dp, Palette.line),
    content = content,
)

/** Shown only while the relay's allow list keeps viewers out. */
@Composable
private fun AllowInCitrine(npub: String) = Card {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    Column(Modifier.padding(18.dp), Arrangement.spacedBy(12.dp)) {
        Title(stringResource(R.string.citrine_title), 16)
        Note(stringResource(R.string.citrine_steps), color = Palette.text)
        Text(npub, color = Palette.muted, fontSize = 12.sp)
        PlainButton(stringResource(R.string.copy_npub), Modifier.fillMaxWidth()) {
            clipboard.setText(AnnotatedString(npub))
            android.widget.Toast.makeText(context, R.string.npub_copied, android.widget.Toast.LENGTH_SHORT).show()
        }
        Note(stringResource(R.string.citrine_warning))
    }
}

@Composable
internal fun Code(qr: String?, tor: Boolean, onTor: (Boolean) -> Unit, missing: @Composable () -> Unit) = Card {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    Column(Modifier.padding(18.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        Text(stringResource(R.string.how_connect), Modifier.fillMaxWidth(), color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Segments(listOf(false, true).map { it to wayName(it) }, tor, onTor)
        Note(stringResource(if (tor) R.string.with_tor_note else R.string.with_tailscale_note), Modifier.fillMaxWidth())
        if (qr == null) {
            missing()
        } else {
            if (tor) Row(Modifier, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Onion(true, 20.dp, dark = false)
                Text(stringResource(R.string.tor_on), color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            Qr(qr)
            Note(stringResource(R.string.pair_scan_hint), align = TextAlign.Center)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PlainButton(stringResource(R.string.copy_code), Modifier.weight(1f)) {
                    clipboard.setText(AnnotatedString(qr))
                    android.widget.Toast.makeText(context, R.string.copied, android.widget.Toast.LENGTH_SHORT).show()
                }
                PlainButton(stringResource(R.string.send_code), Modifier.weight(1f)) {
                    val message = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, qr)
                    context.startActivity(Intent.createChooser(message, null))
                }
            }
            Note(stringResource(if (tor) R.string.share_tor_note else R.string.share_note), align = TextAlign.Center)
        }
    }
}

@Composable
private fun Qr(text: String) {
    val matrix = remember(text) { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 2)) }
    val label = stringResource(R.string.pair_qr)
    Canvas(Modifier.size(248.dp).background(Color.White).semantics { contentDescription = label }) {
        // Whole pixels per module, so no gaps show between them.
        val module = (size.width / matrix.width).toInt().coerceAtLeast(1).toFloat()
        val start = (size.width - module * matrix.width) / 2
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            if (matrix[x, y]) drawRect(Color.Black, Offset(start + x * module, start + y * module), Size(module, module))
        }
    }
}

@Composable
internal fun Ask(request: PairRequest, isFirst: Boolean, onReject: () -> Unit, onApprove: (Set<Permission>) -> Unit) = Card {
    // The first viewer is the owner's; from then on, others only see unless told otherwise.
    var permissions by remember(request.nonce) { mutableStateOf(if (isFirst) setOf(Permission.FULL) else emptySet()) }
    Column(Modifier.padding(20.dp), Arrangement.spacedBy(14.dp)) {
        Title(stringResource(R.string.ask_title), 18)
        Column {
            Text(request.name, color = Palette.text, fontSize = 14.sp)
            Note(shortNpub(request.pubkey))
        }
        Column(
            Modifier.fillMaxWidth().background(Palette.background, RoundedCornerShape(12.dp)).padding(14.dp),
            Arrangement.spacedBy(4.dp),
            Alignment.CenterHorizontally,
        ) {
            Text(request.code, color = Palette.text, fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = 6.sp)
            Note(stringResource(R.string.ask_check), align = TextAlign.Center)
        }
        Permissions(permissions) { permissions = it }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PlainButton(stringResource(R.string.reject), Modifier.weight(1f), onReject)
            MainButton(stringResource(R.string.approve), Modifier.weight(1f)) { onApprove(permissions) }
        }
    }
}

@Composable
private fun ViewerRow(viewer: Peer, onClick: () -> Unit) = Surface(
    onClick = onClick,
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    color = Palette.card,
    border = BorderStroke(1.dp, Palette.line),
) {
    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(viewer.name, color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (viewer.move != 0L) Text(stringResource(R.string.will_change, wayName(viewer.tor)), color = Palette.accent, fontSize = 12.sp)
            Text((if (viewer.tor) "Tor · " else "") + permissionsText(viewer.permissions), color = Palette.muted, fontSize = 12.sp)
            if (viewer.web && viewer.seen != 0L) {
                val expired = viewer.expired()
                val day = DateUtils.getRelativeTimeSpanString(viewer.seen, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS, DateUtils.FORMAT_SHOW_DATE).toString()
                Text(
                    if (expired) stringResource(R.string.browser_expired, day) else stringResource(R.string.browser_seen, day.replaceFirstChar { it.lowercase() }),
                    color = if (expired) Palette.danger else Palette.text, fontSize = 12.sp,
                )
            }
        }
        Text(stringResource(R.string.change), color = Palette.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

private val labels = listOf(
    Permission.WATCH to R.string.can_watch,
    Permission.NIGHT to R.string.can_night,
    Permission.CLIPS to R.string.can_clips,
)

@Composable
fun permissionsText(permissions: Set<Permission>): String {
    if (Permission.FULL in permissions) return stringResource(R.string.can_everything)
    val given = labels.filter { it.first in permissions }.map { stringResource(it.second) }
    return if (given.isEmpty()) stringResource(R.string.can_only_see) else (listOf(stringResource(R.string.can_see)) + given).joinToString(" · ")
}

@Composable
private fun Permissions(given: Set<Permission>, onChange: (Set<Permission>) -> Unit) = Column {
    Text(stringResource(R.string.can_title), color = Palette.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    Choice(stringResource(R.string.can_see), true, null)
    val full = Permission.FULL in given
    labels.forEach { (permission, label) ->
        val toggle: ((Boolean) -> Unit)? = if (full) null else { on -> onChange(if (on) given + permission else given - permission) }
        Choice(stringResource(label), full || permission in given, toggle)
    }
    Choice(stringResource(R.string.can_full), full) { on -> onChange(if (on) given + Permission.FULL else given - Permission.FULL) }
}

@Composable
private fun Choice(text: String, on: Boolean, onChange: ((Boolean) -> Unit)?) = Row(
    Modifier.fillMaxWidth().toggleable(on, enabled = onChange != null, role = Role.Switch) { onChange?.invoke(it) }.padding(vertical = 2.dp),
    Arrangement.spacedBy(12.dp),
    Alignment.CenterVertically,
) {
    Text(text, Modifier.weight(1f), color = Palette.text, fontSize = 14.sp, lineHeight = 19.sp)
    Switch(on, null, enabled = onChange != null)
}

@Composable
private fun ViewerDialog(viewer: Peer, onSave: (Peer) -> Unit, onRemove: () -> Unit, onClose: () -> Unit) {
    var name by remember { mutableStateOf(viewer.name) }
    var permissions by remember { mutableStateOf(viewer.permissions) }
    var tor by remember { mutableStateOf(viewer.tor) }
    AlertDialog(
        onDismissRequest = onClose,
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it.take(40) }, label = { Text(stringResource(R.string.viewer_name)) }, singleLine = true)
                Note(shortNpub(viewer.pubkey))
                Text(stringResource(R.string.how_connects), color = Palette.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Segments(listOf(false, true).map { it to wayName(it) }, tor) { tor = it }
                Note(stringResource(if (tor) R.string.with_tor_note else R.string.with_tailscale_note))
                if (tor != viewer.tor) Note(stringResource(R.string.change_note), color = Palette.text)
                // The master can do everything, and is removed in its own place.
                if (!viewer.master) {
                    Permissions(permissions) { permissions = it }
                    LinkButton(stringResource(R.string.remove_viewer), color = Palette.danger, onClick = onRemove)
                }
            }
        },
        confirmButton = {
            LinkButton(stringResource(R.string.save), color = Palette.accent) {
                onSave(viewer.copy(name = name.trim().ifEmpty { viewer.name }, permissions = permissions, tor = tor))
            }
        },
        dismissButton = { LinkButton(stringResource(R.string.cancel), onClick = onClose) },
    )
}

private fun wayName(tor: Boolean) = if (tor) "Tor" else "Tailscale"

private fun shortNpub(pubkey: String) = Nip19.npub(pubkey.unhex()).let { it.take(12) + "…" + it.takeLast(5) }

package io.github.oluengo.mimamori.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.oluengo.mimamori.MainActivity
import io.github.oluengo.mimamori.Mode
import io.github.oluengo.mimamori.Peer
import io.github.oluengo.mimamori.Permission
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.Store
import io.github.oluengo.mimamori.ViewerModel
import io.github.oluengo.mimamori.account.AccountModel
import io.github.oluengo.mimamori.account.CameraInfo
import io.github.oluengo.mimamori.allows
import io.github.oluengo.mimamori.clips.ClipBatch
import io.github.oluengo.mimamori.live.CameraStatus
import io.github.oluengo.mimamori.live.LiveModel
import io.github.oluengo.mimamori.live.LiveState
import io.github.oluengo.mimamori.live.RemoteState
import kotlinx.coroutines.delay

private enum class Tab(val label: Int, @DrawableRes val icon: Int) {
    LIVE(R.string.tab_live, R.drawable.ic_viewer),
    CLIPS(R.string.clips, R.drawable.ic_clips),
    SETTINGS(R.string.tab_settings, R.drawable.ic_settings),
}

private const val CAMERAS = "cameras"
private const val ALERTS = "alerts"
private const val PEOPLE = "people"
private const val WEB = "web"

/** A linked camera, with its connection. */
private class Linked(val peer: Peer, val model: LiveModel, val live: LiveState, val remote: RemoteState) {
    /** Only while it can be trusted. */
    val status: CameraStatus? = remote.status?.takeIf { remote.connected && live.live }
    val name = remote.status?.name ?: peer.name
    val seesClips = remote.status?.can?.allows(Permission.CLIPS) != false
}

@Composable
private fun rememberLinked(peer: Peer, visible: Boolean, viewer: ViewerModel, account: AccountModel): Linked {
    val model: LiveModel = viewModel(key = "live-" + peer.pubkey)
    val live by model.state.collectAsStateWithLifecycle()
    val remote by model.remote.state.collectAsStateWithLifecycle()
    LifecycleStartEffect(peer.pubkey, peer.relay) {
        model.start(peer)
        onStopOrDispose { model.stop() }
    }
    LaunchedEffect(visible) { model.show(visible) }
    remote.status?.name?.let { name -> LaunchedEffect(name) { viewer.renamed(peer, name) } }
    remote.status?.takeIf { it.move != 0L && it.move != peer.move }?.let { status ->
        LaunchedEffect(status.move) { viewer.moved(peer, status.move, status.address) }
    }
    if (peer.other.isNotEmpty()) LaunchedEffect(peer.relay, live.live, live.slow) {
        if (live.live) viewer.arrived(peer) else if (live.slow) {
            delay(15_000)
            viewer.goBack(peer)
        }
    }
    val people = remote.people
    remote.status?.takeIf { people != null && it.can.allows(Permission.FULL) }?.let { status ->
        val info = CameraInfo.of(status, people!!)
        LaunchedEffect(info) { account.remember(peer.pubkey, info) }
    }
    return Linked(peer, model, live, remote)
}

/** The linked cameras: live view, clips and settings. All stay connected while the app is open. */
@Composable
fun ViewerRoot(peers: List<Peer>, viewer: ViewerModel, account: AccountModel, onChangeMode: () -> Unit) {
    LaunchedEffect(Unit) {
        while (true) {
            delay(10_000)
            account.tick()
        }
    }
    var tab by rememberSaveable { mutableStateOf(Tab.LIVE) }
    /** The public key of one camera, or null for all. */
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var page by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val batch = remember { ClipBatch(context, scope) }
    // Each page begins at its top, and the index stays where it was.
    val indexScroll = rememberScrollState()
    var choosingZone by rememberSaveable { mutableStateOf(false) }

    // A notification was tapped.
    val toShow by MainActivity.toShow.collectAsStateWithLifecycle()
    LaunchedEffect(toShow) {
        val camera = toShow ?: return@LaunchedEffect
        if (peers.any { it.pubkey == camera }) {
            chosen = camera
            page = null
            choosingZone = false
            tab = Tab.LIVE
        }
        MainActivity.toShow.value = null
    }

    val selected = if (peers.size == 1) peers.single().pubkey else chosen?.takeIf { key -> peers.any { it.pubkey == key } }
    val cameras = peers.map { peer ->
        key(peer.pubkey) { rememberLinked(peer, visible = tab == Tab.LIVE && (selected == null || selected == peer.pubkey), viewer, account) }
    }
    val shown = cameras.filter { selected == null || it.peer.pubkey == selected }
    val seesClips = cameras.any { it.seesClips }
    if (tab == Tab.CLIPS && !seesClips) tab = Tab.LIVE

    val alerts = cameras.filter { it.seesClips }.map {
        AlertSource(it.peer.pubkey, it.name, it.status?.alerts, it.remote.alertSent, it.remote.alertRefused, it.model.remote::alerts, it.model.remote::testAlert)
    }

    if (cameras.any { it.status?.can?.allows(Permission.CLIPS) == true }) OfferNotices {
        // There, the battery and the test.
        tab = Tab.SETTINGS
        page = ALERTS
    }

    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    Column(Modifier.fillMaxSize().background(Palette.background).safeDrawingPadding()) {
        if (tab == Tab.SETTINGS && page != null) {
            val common = Common.entries.find { it.name == page }
            val camera = cameras.find { it.peer.pubkey == page }
            val back = { page = if (camera != null) CAMERAS else null }
            BackHandler(onBack = back)
            val title = when {
                common != null -> stringResource(common.title)
                page == CAMERAS -> stringResource(R.string.cameras)
                page == ALERTS -> stringResource(R.string.alerts)
                page == PEOPLE -> stringResource(R.string.people)
                page == WEB -> stringResource(R.string.web_viewer)
                else -> camera?.name.orEmpty()
            }
            PageHeader(title, back)
        } else {
            val one = shown.singleOrNull()
            // One camera fills the screen, and has its name over the picture.
            if (tab == Tab.LIVE && cameras.size == 1) {
                // Nothing here.
            } else if (tab == Tab.SETTINGS || cameras.size == 1) {
                Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 10.dp).heightIn(min = 34.dp), verticalAlignment = Alignment.CenterVertically) {
                    Title(stringResource(tab.label), 22)
                }
            } else {
                // With several, their names are enough of a title.
                Row(Modifier.padding(top = 12.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp), Arrangement.spacedBy(8.dp)) {
                        Chip(stringResource(R.string.all_cameras), selected == null) { chosen = null }
                        cameras.forEach { Chip(it.name, selected == it.peer.pubkey) { chosen = it.peer.pubkey } }
                    }
                    // Without the shield, this is what tells.
                    one?.status?.takeIf { !it.can.allows(Permission.WATCH) }?.let { Box(Modifier.padding(end = 20.dp)) { StateDot(it) } }
                }
            }
            UpdateNotice(Modifier.padding(start = 16.dp, end = 16.dp, top = if (tab == Tab.LIVE && cameras.size == 1) 12.dp else 0.dp, bottom = 12.dp))
        }
        val fills = tab == Tab.LIVE && selected != null
        Box(Modifier.weight(1f).padding(horizontal = if (fills) 0.dp else 16.dp)) {
            when (tab) {
                Tab.LIVE -> shown.singleOrNull()?.let {
                    key(it.peer.pubkey) { LiveTab(it.model, it.live, it.remote, it.name.takeIf { cameras.size == 1 }, choosingZone) { choosingZone = false } }
                } ?: Mosaic(shown) { chosen = it.peer.pubkey }
                Tab.CLIPS -> ClipsTab(shown.filter { it.seesClips }.map { ClipSource(it.model.remote, it.name, it.remote) }, batch)
                Tab.SETTINGS -> Column(Modifier.fillMaxSize().verticalScroll(if (page == null) indexScroll else key(page) { rememberScrollState() }), Arrangement.spacedBy(12.dp)) {
                    when (page) {
                        null -> Index(cameras, account) { page = it }
                        CAMERAS -> CameraList(cameras, viewer::add, onChangeMode) { page = it }
                        ALERTS -> AlertsPage(account, alerts, onEnter = { page = Common.NOSTR.name })
                        PEOPLE -> PeoplePage(cameras)
                        WEB -> WebPage(cameras.map { Triple(it.name, it.status, it.model.remote::set) })
                        Common.GENERAL.name -> GeneralPage()
                        Common.NOSTR.name -> NostrPage(
                            account,
                            relays = cameras.map { it.name to it.peer.relay },
                            onLeave = { pubkey -> alerts.forEach { if (it.account == pubkey) it.onSet("") } },
                            onRestored = viewer::back,
                        )
                        Common.UPDATES.name -> UpdatesPage(Mode.VIEWER)
                        Common.PRIVACY.name -> PrivacyPage(Mode.VIEWER)
                        Common.ABOUT.name -> AboutPage()
                        else -> cameras.find { it.peer.pubkey == page }?.let { camera ->
                            CameraPage(
                                camera,
                                others = cameras.filter { it !== camera }.mapNotNull { other -> account.info(other.peer.pubkey)?.let { other.name to it } },
                                onAskAgain = { viewer.askAgain(camera.peer) },
                                onChooseZone = {
                                    chosen = camera.peer.pubkey
                                    choosingZone = true
                                    tab = Tab.LIVE
                                },
                                onUnlink = {
                                    page = CAMERAS
                                    viewer.unlink(camera.peer)
                                },
                            )
                        }
                    }
                }
            }
        }
        HorizontalDivider(Modifier.padding(top = if (fills) 0.dp else 12.dp), color = Palette.line)
        Row(Modifier.background(Palette.card)) {
            Tab.entries.filter { it != Tab.CLIPS || seesClips }.forEach {
                val current = it == tab
                val color = if (current) Palette.accent else Palette.muted
                val label = stringResource(it.label)
                Box(
                    Modifier.weight(1f).heightIn(min = 50.dp).selectable(current, role = Role.Tab) {
                        // A second touch goes back to the index.
                        page = null
                        tab = it
                        choosingZone = false
                    }.semantics { contentDescription = label },
                    Alignment.Center,
                ) { Icon(painterResource(it.icon), null, Modifier.size(22.dp), tint = color) }
            }
        }
    }
}

@Composable
private fun Index(cameras: List<Linked>, account: AccountModel, onOpen: (String) -> Unit) {
    val state by account.state.collectAsStateWithLifecycle()
    val pubkey = state.account?.pubkey
    val context = LocalContext.current
    val notify = remember { Store(context).notify }
    val people = cameras.mapNotNull { it.remote.people }.flatten().distinctBy { it.pubkey }.size
    SettingsIndex(
        listOf(
            Entry(R.drawable.ic_camera, stringResource(R.string.cameras), cameras.joinToString(" · ") { it.name }) { onOpen(CAMERAS) },
            Entry(
                R.drawable.ic_bell, stringResource(R.string.alerts),
                listOfNotNull(
                    stringResource(R.string.this_phone).takeIf { notify },
                    "Nostr".takeIf { pubkey != null && cameras.any { it.status?.alerts == pubkey } },
                ).joinToString(" · ").ifEmpty { stringResource(R.string.off) },
            ) { onOpen(ALERTS) },
            Entry(R.drawable.ic_people, stringResource(R.string.people), stringResource(R.string.people_count, people)) { onOpen(PEOPLE) },
            Entry(R.drawable.ic_web, stringResource(R.string.web_viewer), stringResource(if (cameras.any { it.status?.web == true }) R.string.on else R.string.off)) { onOpen(WEB) },
        ),
        commonEntries(Mode.VIEWER) { onOpen(it.name) },
    )
}

@Composable
private fun CameraList(cameras: List<Linked>, onAdd: () -> Unit, onChangeMode: () -> Unit, onOpen: (String) -> Unit) {
    EntryList(
        cameras.map {
            val status = it.status
            val summary = if (status == null) stringResource(R.string.not_connected) else statusText(status) + " · ${status.lines}p"
            Entry(R.drawable.ic_camera, it.name, summary) { onOpen(it.peer.pubkey) }
        } + Entry(R.drawable.ic_plus, stringResource(R.string.add_camera), onClick = onAdd),
    )
    PlainButton(stringResource(R.string.change_mode), Modifier.fillMaxWidth(), onChangeMode)
}

/** Only to look at: they are managed on the camera's phone. */
@Composable
private fun PeoplePage(cameras: List<Linked>) {
    // Asked every time this page opens, if there is something to manage from here.
    var open by remember { mutableStateOf(false) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    if (!open && cameras.any { it.status?.master == true }) {
        OwnerLock { open = true }
        return
    }
    val camera = cameras.find { it.peer.pubkey == chosen } ?: cameras.firstOrNull { it.status?.master == true } ?: cameras.firstOrNull() ?: return
    if (cameras.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        cameras.forEach { Chip(it.name, it === camera) { chosen = it.peer.pubkey } }
    }
    val people = camera.remote.people
    if (camera.status?.master == true) {
        key(camera.peer.pubkey) { RemotePeople(camera.remote, camera.model.remote) }
        return
    }
    Note(stringResource(R.string.people_viewer_note))
    Section(camera.name) {
        when {
            camera.status == null -> Note(stringResource(R.string.not_connected))
            people == null || !camera.status.can.allows(Permission.FULL) -> Note(stringResource(R.string.not_allowed_here))
            else -> people.forEach { RelayLine(it.name, if (it.master) stringResource(R.string.master) else permissionsText(it.permissions)) }
        }
    }
}

@Composable
private fun CameraPage(camera: Linked, others: List<Pair<String, CameraInfo>>, onAskAgain: () -> Unit, onChooseZone: () -> Unit, onUnlink: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    var copying by remember { mutableStateOf<Pair<String, CameraInfo>?>(null) }
    val status = camera.status
    val set: SetCamera = camera.model.remote::set
    if (status == null) {
        Note(stringResource(if (camera.live.denied) R.string.ask_again_note else R.string.settings_offline))
        if (camera.live.denied) MainButton(stringResource(R.string.ask_again), Modifier.fillMaxWidth(), onAskAgain)
    } else {
        WatchSettings(status, set, onChooseZone)
        PictureSettings(status, set)
        if (!status.can.allows(Permission.FULL)) Note(stringResource(R.string.limited_note))
    }
    Section(stringResource(R.string.mode_camera)) {
        if (status != null) {
            if (status.can.allows(Permission.FULL)) NameSetting(status, set)
            val battery = if (status.charging) R.string.battery_charging else R.string.battery_not_charging
            Note(stringResource(R.string.battery) + ": " + stringResource(battery, status.battery))
            Note(stringResource(R.string.temperature) + ": " + "%.0f °C".format(status.temperature))
            if (status.can.allows(Permission.FULL)) others.forEach { other ->
                PlainButton(stringResource(R.string.copy_from, other.first), Modifier.fillMaxWidth()) { copying = other }
            }
        }
        PlainButton(stringResource(R.string.unlink), Modifier.fillMaxWidth()) { asking = true }
    }
    copying?.let { (name, info) ->
        // The master's people are added at once, so it has to be the master.
        val isMaster = status?.master == true
        fun copy() {
            camera.model.remote.copyFrom(info)
            copying = null
        }
        val check = rememberOwnerCheck(::copy)
        AlertDialog(
            onDismissRequest = { copying = null },
            title = { Title(stringResource(R.string.copy_from, name), 18) },
            text = { Note(stringResource(if (isMaster) R.string.copy_from_note_master else R.string.copy_from_note), color = Palette.text) },
            confirmButton = {
                LinkButton(stringResource(R.string.copy), color = Palette.accent) {
                    if (isMaster && info.people.isNotEmpty() && check != null) check() else copy()
                }
            },
            dismissButton = { LinkButton(stringResource(R.string.cancel)) { copying = null } },
        )
    }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        text = { Note(stringResource(R.string.unlink_question), color = Palette.text) },
        confirmButton = { LinkButton(stringResource(R.string.unlink), color = Palette.danger, onClick = onUnlink) },
        dismissButton = { LinkButton(stringResource(R.string.cancel)) { asking = false } },
    )
}

/** All the cameras at once. */
@Composable
private fun Mosaic(cameras: List<Linked>, onChoose: (Linked) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    val columns = if (cameras.size <= 2) 1 else 2
    cameras.chunked(columns).forEach { row ->
        Row(Modifier.weight(1f), Arrangement.spacedBy(10.dp)) {
            row.forEach { camera ->
                key(camera.peer.pubkey) {
                    Box(Modifier.weight(1f).fillMaxHeight().background(Palette.dark), Alignment.Center) {
                        Tile(camera.model, camera.live, camera.remote, camera.name)
                        Box(Modifier.fillMaxSize().clickable(onClickLabel = camera.name) { onChoose(camera) })
                        Flash(camera.model, camera.live, camera.remote, camera.name, Modifier.align(Alignment.TopEnd))
                    }
                }
            }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun Chip(text: String, selected: Boolean, onClick: () -> Unit) = Text(
    text,
    Modifier.background(if (selected) Palette.soft else Palette.card, CircleShape)
        .selectable(selected, role = Role.Tab, onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 12.dp),
    color = if (selected) Palette.accent else Palette.muted,
    fontSize = 13.sp,
    fontWeight = FontWeight.SemiBold,
    maxLines = 1,
)

/** Watching, recording or paused, as a color. */
@Composable
internal fun StateDot(status: CameraStatus) {
    val text = statusText(status)
    val color = when {
        status.recording != io.github.oluengo.mimamori.clips.Recording.NONE -> Color(0xFFDC2626)
        status.armed -> Color(0xFF16A34A)
        else -> Color(0xFF8A8A84)
    }
    Box(Modifier.size(12.dp).background(color, CircleShape).semantics { contentDescription = text })
}

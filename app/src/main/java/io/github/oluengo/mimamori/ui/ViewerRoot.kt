package io.github.oluengo.mimamori.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.oluengo.mimamori.Peer
import io.github.oluengo.mimamori.Permission
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.allows
import io.github.oluengo.mimamori.clips.Recording
import io.github.oluengo.mimamori.live.CameraStatus
import io.github.oluengo.mimamori.live.LiveModel

private enum class Tab(val label: Int) { LIVE(R.string.tab_live), CLIPS(R.string.clips), SETTINGS(R.string.tab_settings) }

/** A linked viewer: live view, clips and settings. Stays connected in all three. */
@Composable
fun ViewerRoot(camera: Peer, onUnlink: () -> Unit, onChangeMode: () -> Unit, model: LiveModel = viewModel()) {
    val live by model.state.collectAsStateWithLifecycle()
    val remote by model.remote.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.LIVE) }
    var choosingZone by rememberSaveable { mutableStateOf(false) }
    LifecycleStartEffect(camera) {
        model.start(camera)
        onStopOrDispose { model.stop() }
    }
    val seesClips = remote.status?.can?.allows(Permission.CLIPS) != false
    if (tab == Tab.CLIPS && !seesClips) tab = Tab.LIVE
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    Column(Modifier.fillMaxSize().background(Palette.background).safeDrawingPadding()) {
        Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Title(remote.status?.name ?: camera.name, 22)
                Text(stringResource(R.string.live_subtitle), color = Palette.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            remote.status?.takeIf { remote.connected }?.let { StatusPill(it) }
        }
        UpdateNotice(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
        Box(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            when (tab) {
                Tab.LIVE -> LiveTab(model, live, remote, choosingZone) { choosingZone = false }
                Tab.CLIPS -> ClipsTab(model.remote, remote)
                Tab.SETTINGS -> SettingsTab(
                    model.remote, remote,
                    onChooseZone = {
                        choosingZone = true
                        tab = Tab.LIVE
                    },
                    onUnlink, onChangeMode,
                )
            }
        }
        HorizontalDivider(Modifier.padding(top = 12.dp), color = Palette.line)
        Row(Modifier.background(Color.White)) {
            Tab.entries.filter { it != Tab.CLIPS || seesClips }.forEach {
                val selected = it == tab
                Column(
                    Modifier.weight(1f).heightIn(min = 60.dp).selectable(selected, role = Role.Tab) {
                        tab = it
                        choosingZone = false
                    },
                    Arrangement.Top, Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.fillMaxWidth().height(2.dp).background(if (selected) Palette.accent else Color.Transparent))
                    Text(
                        stringResource(it.label), Modifier.padding(top = 18.dp),
                        color = if (selected) Palette.accent else Palette.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusPill(status: CameraStatus) {
    val (text, background, color) = when {
        status.recording != Recording.NONE -> Triple(R.string.state_recording, Color(0xFFFEE2E2), Color(0xFF991B1B))
        status.armed -> Triple(R.string.state_armed, Color(0xFFDCFCE7), Palette.success)
        else -> Triple(R.string.state_paused, Color(0xFFE7E5E4), Color(0xFF44403C))
    }
    Text(
        stringResource(text), Modifier.background(background, CircleShape).padding(horizontal = 10.dp, vertical = 6.dp),
        color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
    )
}

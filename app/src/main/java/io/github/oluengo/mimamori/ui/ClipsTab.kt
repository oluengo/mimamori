package io.github.oluengo.mimamori.ui

import android.text.format.DateUtils
import android.widget.MediaController
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.oluengo.mimamori.Dates
import io.github.oluengo.mimamori.Permission
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.allows
import io.github.oluengo.mimamori.clips.Clip
import io.github.oluengo.mimamori.clips.ClipBatch
import io.github.oluengo.mimamori.live.Download
import io.github.oluengo.mimamori.live.RemoteCamera
import io.github.oluengo.mimamori.live.RemoteState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A camera whose clips are shown, and what it last said. */
class ClipSource(val camera: RemoteCamera, val name: String, val state: RemoteState) {
    val canDelete = state.connected && state.status?.can?.allows(Permission.FULL) == true
}

private class Item(val source: ClipSource, val clip: Clip) {
    /** Two cameras may have begun a clip at the same moment. */
    val key = "${source.camera.id} ${clip.id}"
}

@Composable
fun ClipsTab(sources: List<ClipSource>, batch: ClipBatch) {
    val context = LocalContext.current
    val playing = sources.firstOrNull { it.state.download?.shown == true }
    if (playing != null) {
        Player(playing.camera, playing.state.download!!, playing.canDelete)
        return
    }
    Column {
        val warned = sources.filter { source -> source.state.status?.let { it.lowSpace != null || it.waiting > 0 } == true }
        if (warned.isNotEmpty()) Column(Modifier.padding(bottom = 10.dp), Arrangement.spacedBy(10.dp)) {
            warned.forEach { ClipWarnings(it.name, it.state.status?.lowSpace, it.state.status?.waiting ?: 0) }
        }
        Box(Modifier.weight(1f)) { ClipList(sources, batch) }
    }
}

@Composable
private fun ClipList(sources: List<ClipSource>, batch: ClipBatch) {
    val context = LocalContext.current
    val items = sources.flatMap { source -> source.state.clips.orEmpty().map { Item(source, it) } }.sortedByDescending { it.clip.start }
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
            Note(stringResource(if (sources.all { it.state.clips == null }) R.string.loading_clips else R.string.no_clips), align = TextAlign.Center)
        }
        return
    }
    val progress by batch.progress.collectAsStateWithLifecycle()
    var selecting by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf(emptySet<String>()) }
    var deleting by remember { mutableStateOf(false) }
    // Some may have been deleted meanwhile.
    val selected = items.filter { it.key in chosen }
    fun leave() {
        selecting = false
        chosen = emptySet()
    }
    BackHandler(selecting, ::leave)

    Column {
        if (selecting) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(::leave) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.cancel), Modifier.size(22.dp), tint = Palette.text) }
                Text(
                    pluralStringResource(R.plurals.selected, selected.size, selected.size), Modifier.weight(1f),
                    color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                )
                val all = selected.size == items.size
                LinkButton(stringResource(if (all) R.string.select_none else R.string.select_all), color = Palette.accent) {
                    chosen = if (all) emptySet() else items.map { it.key }.toSet()
                }
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).padding(start = 4.dp)) { Note(stringResource(R.string.clips_summary, items.size, sizeText(items.sumOf { it.clip.size }))) }
                if (progress == null) LinkButton(stringResource(R.string.select), color = Palette.accent) { selecting = true }
            }
        }
        progress?.let { Saving(it, batch::close) }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items.groupBy { Dates.day(context, it.clip.start) }.forEach { (day, ofDay) ->
                item(key = day) { Text(day, Modifier.padding(start = 4.dp, top = 8.dp, bottom = 2.dp), color = Palette.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                items(ofDay, key = { it.key }) { item ->
                    ClipRow(
                        item.clip, item.source,
                        severalCameras = sources.size > 1,
                        chosen = if (selecting) item.key in chosen else null,
                        // While others arrive, opening one would cut them.
                        enabled = selecting || (item.source.state.connected && progress?.finished != false),
                        onClick = {
                            when {
                                !selecting -> item.source.camera.open(item.clip)
                                item.key in chosen -> chosen -= item.key
                                else -> chosen += item.key
                            }
                        },
                        onLongClick = {
                            if (progress == null) {
                                selecting = true
                                chosen += item.key
                            }
                        },
                    )
                }
            }
        }
        if (selecting) Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(10.dp)) {
            val ready = selected.isNotEmpty() && selected.all { it.source.state.connected }
            PlainButton(stringResource(R.string.save), Modifier.weight(1f).alpha(if (ready) 1f else .45f)) {
                if (ready) {
                    // The oldest first, so that they end up in order.
                    batch.save(selected.reversed().map { it.source.camera to it.clip })
                    leave()
                }
            }
            val canDelete = ready && selected.all { it.source.canDelete }
            if (sources.any { it.canDelete }) PlainButton(stringResource(R.string.delete), Modifier.weight(1f).alpha(if (canDelete) 1f else .45f)) {
                if (canDelete) deleting = true
            }
        }
    }
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        text = { Text(pluralStringResource(R.plurals.delete_several, selected.size, selected.size)) },
        confirmButton = {
            LinkButton(stringResource(R.string.delete), color = Palette.danger) {
                selected.groupBy({ it.source.camera }, { it.clip }).forEach { (camera, clips) -> camera.delete(clips) }
                deleting = false
                leave()
            }
        },
        dismissButton = { LinkButton(stringResource(R.string.cancel)) { deleting = false } },
    )
}

/** How saving several goes. */
@Composable
private fun Saving(progress: ClipBatch.Progress, onClose: () -> Unit) {
    LaunchedEffect(progress) {
        if (progress.finished && progress.failed == 0) {
            delay(4000)
            onClose()
        }
    }
    Surface(Modifier.fillMaxWidth().padding(vertical = 6.dp), RoundedCornerShape(12.dp), Palette.soft) {
        Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            val text = when {
                !progress.finished -> stringResource(R.string.saving_several, progress.done + progress.failed + 1, progress.total)
                progress.failed > 0 -> stringResource(R.string.saved_some, progress.done, progress.total)
                else -> stringResource(R.string.saved_video)
            }
            Text(text, Modifier.weight(1f).padding(vertical = 14.dp), color = Palette.text, fontSize = 13.sp)
            if (!progress.finished || progress.failed > 0) LinkButton(stringResource(if (progress.finished) R.string.close else R.string.cancel), onClick = onClose)
        }
    }
}

/** [chosen] is null while not selecting. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ClipRow(clip: Clip, source: ClipSource, severalCameras: Boolean, chosen: Boolean?, enabled: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(clip.id, source.state.connected) { if (source.state.connected) source.camera.picture(clip.id) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (chosen == true) Palette.soft else Color.Transparent)
            .combinedClickable(enabled = enabled, onLongClickLabel = stringResource(R.string.select), onLongClick = onLongClick, onClick = onClick)
            .semantics { if (chosen != null) selected = chosen }
            .padding(4.dp),
        Arrangement.spacedBy(14.dp),
        Alignment.CenterVertically,
    ) {
        Box(Modifier.size(112.dp, 72.dp).clip(RoundedCornerShape(10.dp)).background(Palette.dark)) {
            source.state.pictures[clip.id]?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            Text(Dates.time(context, clip.start), color = Palette.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(
                listOfNotNull(source.name.takeIf { severalCameras }, durationText(clip.durationMs), stringResource(if (clip.byHand) R.string.by_hand else R.string.motion)).joinToString(" · "),
                color = Palette.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (chosen != null) Box(
            Modifier.padding(end = 8.dp).size(24.dp).background(if (chosen) Palette.accent else Color.Transparent, CircleShape)
                .border(1.5.dp, if (chosen) Palette.accent else Palette.muted, CircleShape),
            Alignment.Center,
        ) { if (chosen) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(16.dp), tint = Palette.onAccent) }
    }
}

/** "Today 17:42", in the phone's language. */
@Composable
fun whenText(time: Long): String {
    val context = LocalContext.current
    val hour = DateUtils.formatDateTime(context, time, DateUtils.FORMAT_SHOW_TIME)
    val day = DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS, DateUtils.FORMAT_SHOW_WEEKDAY)
    return "$day $hour"
}

@Composable
private fun Player(camera: RemoteCamera, download: Download, canDelete: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var deleting by remember { mutableStateOf(false) }
    val file = download.file
    BackHandler(onBack = camera::close)

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            Dates.day(context, download.clip.start) + "\n" + Dates.time(context, download.clip.start),
            color = Palette.text, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold,
        )
        Box(Modifier.fillMaxWidth().weight(1f).background(Palette.dark), Alignment.Center) {
            when {
                file != null -> AndroidView(
                    factory = {
                        VideoView(it).apply {
                            setMediaController(MediaController(it).also { controls -> controls.setAnchorView(this) })
                            setVideoPath(file.path)
                            start()
                        }
                    },
                    onRelease = VideoView::stopPlayback,
                )
                download.failed -> Text(stringResource(R.string.download_failed), color = Color.White, fontSize = 15.sp)
                else -> Text(
                    stringResource(R.string.downloading, (download.received * 100 / download.clip.size.coerceAtLeast(1)).toInt()),
                    color = Color.White, fontSize = 15.sp,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PlainButton(stringResource(R.string.back), Modifier.weight(1f), camera::close)
            if (file != null) PlainButton(stringResource(R.string.save), Modifier.weight(1f)) {
                scope.launch {
                    val saved = ClipBatch.save(context, file, download.clip)
                    Toast.makeText(context, if (saved) R.string.saved_video else R.string.not_saved, Toast.LENGTH_SHORT).show()
                }
            }
        }
        if (canDelete) LinkButton(stringResource(R.string.delete), Modifier.align(Alignment.CenterHorizontally), Palette.danger) { deleting = true }
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            text = { Text(stringResource(R.string.delete_question)) },
            confirmButton = { LinkButton(stringResource(R.string.delete), color = Palette.danger) { camera.delete(listOf(download.clip)) } },
            dismissButton = { LinkButton(stringResource(R.string.cancel)) { deleting = false } },
        )
    }
}

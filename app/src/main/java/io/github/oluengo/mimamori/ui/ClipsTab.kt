package io.github.oluengo.mimamori.ui

import android.text.format.DateUtils
import android.widget.MediaController
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.oluengo.mimamori.Permission
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.allows
import io.github.oluengo.mimamori.clips.Clip
import io.github.oluengo.mimamori.clips.Gallery
import io.github.oluengo.mimamori.live.Download
import io.github.oluengo.mimamori.live.RemoteCamera
import io.github.oluengo.mimamori.live.RemoteState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A camera whose clips are shown, and what it last said. */
class ClipSource(val camera: RemoteCamera, val name: String, val state: RemoteState)

@Composable
fun ClipsTab(sources: List<ClipSource>) {
    sources.firstOrNull { it.state.download != null }?.let {
        Player(it.camera, it.state.download!!, it.state.connected && it.state.status?.can?.allows(Permission.FULL) == true)
        return
    }
    val clips = sources.flatMap { source -> source.state.clips.orEmpty().map { source to it } }.sortedByDescending { it.second.start }
    if (clips.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
            Note(stringResource(if (sources.all { it.state.clips == null }) R.string.loading_clips else R.string.no_clips), align = TextAlign.Center)
        }
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Note(stringResource(R.string.clips_summary, clips.size, sizeText(clips.sumOf { it.second.size }))) }
        items(clips, key = { (source, clip) -> source.name + System.identityHashCode(source.camera) + clip.id }) { (source, clip) ->
            val camera = source.camera
            val state = source.state
            LaunchedEffect(clip.id, state.connected) { if (state.connected) camera.picture(clip.id) }
            Surface(
                onClick = { camera.open(clip) },
                modifier = Modifier.fillMaxWidth(),
                enabled = state.connected,
                shape = RoundedCornerShape(12.dp),
                color = Palette.card,
                border = BorderStroke(1.dp, Palette.line),
            ) {
                Row(Modifier.padding(10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Box(Modifier.size(88.dp, 64.dp).clip(RoundedCornerShape(8.dp)).background(Palette.dark)) {
                        state.pictures[clip.id]?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                        Text(
                            durationText(clip.durationMs),
                            Modifier.align(Alignment.BottomEnd).padding(6.dp).background(Color.Black.copy(alpha = .6f), RoundedCornerShape(3.dp))
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                            color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(timeText(clip), color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            listOfNotNull(source.name.takeIf { sources.size > 1 }, stringResource(if (clip.byHand) R.string.by_hand else R.string.motion)).joinToString(" · "),
                            color = Palette.muted, fontSize = 12.sp,
                        )
                        Text(sizeText(clip.size), color = Palette.muted, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun timeText(clip: Clip) = whenText(clip.start)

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
            timeText(download.clip) + " · " + stringResource(if (download.clip.byHand) R.string.by_hand else R.string.motion),
            color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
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
                    val saved = save(context, file, download.clip)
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
            confirmButton = { LinkButton(stringResource(R.string.delete), color = Palette.danger) { camera.delete(download.clip) } },
            dismissButton = { LinkButton(stringResource(R.string.cancel)) { deleting = false } },
        )
    }
}

private suspend fun save(context: android.content.Context, file: File, clip: Clip) = withContext(Dispatchers.IO) {
    val name = SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.ROOT).format(Date(clip.start)) + ".mp4"
    runCatching { Gallery.save(context, name, video = true) { out -> file.inputStream().use { it.copyTo(out) } } }.isSuccess
}

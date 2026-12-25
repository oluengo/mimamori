package io.github.oluengo.mimamori.ui

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.oluengo.mimamori.Permission
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.allows
import io.github.oluengo.mimamori.clips.Box
import io.github.oluengo.mimamori.clips.Gallery
import io.github.oluengo.mimamori.clips.Recording
import io.github.oluengo.mimamori.live.LiveModel
import io.github.oluengo.mimamori.live.LiveState
import io.github.oluengo.mimamori.live.RemoteState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LiveTab(model: LiveModel, live: LiveState, remote: RemoteState, choosingZone: Boolean, onZoneDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var renderer by remember { mutableStateOf<SurfaceViewRenderer?>(null) }
    val status = remote.status?.takeIf { remote.connected && live.live }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.fillMaxWidth().weight(1f).background(Palette.dark), Alignment.Center) {
            Box {
                Picture(model) { renderer = it }
                if (live.live && status != null) {
                    if (choosingZone) {
                        Zone(status.ignoredZone) { model.remote.set("zone", it.toULong().toString(16)) }
                    } else {
                        remote.motion?.let { Moving(it) }
                    }
                }
            }
            if (live.live) Tags(live, status?.takeIf { it.recording != Recording.NONE }?.recordingSince, status?.nightNow == true) else Problem(live)
        }
        if (choosingZone && status != null) {
            Note(stringResource(R.string.zone_help))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PlainButton(stringResource(R.string.zone_clear), Modifier.weight(1f)) { model.remote.set("zone", "0") }
                MainButton(stringResource(R.string.done), Modifier.weight(1f), onZoneDone)
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val armed = status?.armed == true
                val byHand = status?.byHand == true
                val can = status?.can.orEmpty()
                if (status == null || can.allows(Permission.WATCH)) Action(R.drawable.ic_shield, stringResource(if (armed) R.string.pause else R.string.watch), status != null) {
                    model.remote.set("armed", !armed)
                }
                if (status == null || can.allows(Permission.FULL)) Action(R.drawable.ic_record, stringResource(if (byHand) R.string.stop_recording else R.string.record), status != null) {
                    model.remote.record(!byHand)
                }
                if (status?.hasTorch == true && can.allows(Permission.NIGHT)) {
                    Action(R.drawable.ic_torch, stringResource(R.string.torch), true, active = status.torch) {
                        model.remote.torch(!status.torch)
                    }
                }
                Action(R.drawable.ic_photo, stringResource(R.string.capture), live.live) {
                    renderer?.addFrameListener({ picture -> scope.launch { capture(context, picture) } }, 1f)
                }
            }
            Note(stringResource(R.string.local_note))
        }
    }
}

private suspend fun capture(context: Context, picture: Bitmap) {
    val name = SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.ROOT).format(Date()) + ".jpg"
    val saved = withContext(Dispatchers.IO) {
        runCatching { Gallery.save(context, name, video = false) { picture.compress(Bitmap.CompressFormat.JPEG, 92, it) } }.isSuccess
    }
    Toast.makeText(context, if (saved) R.string.captured else R.string.not_saved, Toast.LENGTH_SHORT).show()
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Action(@DrawableRes icon: Int, text: String, enabled: Boolean, active: Boolean = false, onClick: () -> Unit) = Surface(
    onClick = onClick,
    modifier = Modifier.weight(1f).alpha(if (enabled) 1f else .45f).semantics { selected = active },
    enabled = enabled,
    shape = RoundedCornerShape(12.dp),
    color = if (active) Color(0x40F59E0B) else Palette.card,
    border = BorderStroke(1.dp, if (active) Color(0xFFF59E0B) else Palette.line),
) {
    Column(Modifier.heightIn(min = 64.dp).padding(horizontal = 4.dp, vertical = 8.dp), Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Icon(painterResource(icon), null, Modifier.size(22.dp), tint = Palette.text)
        Text(text, color = Palette.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun BoxScope.Tags(live: LiveState, recordingSince: Long?, night: Boolean) {
    Row(Modifier.align(Alignment.TopStart).padding(12.dp).tag(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(Color(0xFFEF4444), CircleShape))
        Text(stringResource(R.string.live_badge), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
    if (recordingSince != null) {
        var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
        LaunchedEffect(recordingSince) {
            while (true) {
                now = SystemClock.elapsedRealtime()
                delay(500)
            }
        }
        Text(
            "REC " + durationText((now - recordingSince).coerceAtLeast(0)),
            Modifier.align(Alignment.TopEnd).padding(12.dp).tag(Color(0xFFB91C1C)),
            color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
        )
    }
    val facts = listOfNotNull(if (night) stringResource(R.string.low_light) else null, "${live.lines}p", live.delayMs?.let { "$it ms" }).joinToString(" · ")
    Text(facts, Modifier.align(Alignment.BottomStart).padding(12.dp).tag(), color = Color.White, fontSize = 11.sp)
}

fun durationText(ms: Long): String = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)

private fun Modifier.tag(color: Color = Color.Black.copy(alpha = .55f)) =
    background(color, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp)

/** One camera among several. */
@Composable
fun BoxScope.Tile(model: LiveModel, live: LiveState, remote: RemoteState, name: String) {
    Box {
        Picture(model) {}
        if (live.live) remote.motion?.let { Moving(it) }
    }
    if (!live.live) Problem(live)
    val status = remote.status?.takeIf { remote.connected && live.live }
    val title = if (status?.nightNow == true) name + " · " + stringResource(R.string.low_light) else name
    Text(title, Modifier.align(Alignment.BottomStart).padding(8.dp).tag(), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    if (status != null && status.recording != Recording.NONE) {
        Text("REC", Modifier.align(Alignment.TopStart).padding(8.dp).tag(Color(0xFFB91C1C)), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

/** The camera phone's light, over its picture. Only where it can be used. */
@Composable
fun Flash(model: LiveModel, live: LiveState, remote: RemoteState, name: String, modifier: Modifier) {
    val status = remote.status?.takeIf { remote.connected && live.live && it.hasTorch && it.can.allows(Permission.NIGHT) } ?: return
    val label = stringResource(R.string.torch) + ", " + name
    Surface(
        onClick = { model.remote.torch(!status.torch) },
        modifier = modifier.padding(6.dp).size(48.dp).semantics {
            contentDescription = label
            selected = status.torch
        },
        shape = CircleShape,
        color = if (status.torch) Color(0xFFF59E0B) else Color.Black.copy(alpha = .55f),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_torch), null, Modifier.size(22.dp), tint = if (status.torch) Color.Black else Color.White)
        }
    }
}

@Composable
private fun Problem(state: LiveState) {
    val refused = state.refused
    val text = when {
        state.denied -> stringResource(R.string.live_denied)
        state.relayDown -> stringResource(R.string.viewer_relay_down)
        refused != null -> refusedText(refused)
        state.slow -> stringResource(if (state.answered) R.string.live_no_video else R.string.live_slow)
        else -> stringResource(R.string.live_connecting)
    }
    // Covers the last picture, so an old one is never taken for live.
    Box(Modifier.fillMaxSize().background(Palette.dark).padding(24.dp), Alignment.Center) {
        Text(text, color = Color.White, fontSize = 15.sp, lineHeight = 22.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun BoxScope.Moving(box: Box) = Canvas(Modifier.matchParentSize()) {
    drawRect(
        Color(0xFFF59E0B),
        Offset(box.left * size.width, box.top * size.height),
        Size((box.right - box.left) * size.width, (box.bottom - box.top) * size.height),
        style = Stroke(2.dp.toPx()),
    )
}

/** Touch a square to leave it out, or back in. */
@Composable
private fun BoxScope.Zone(ignored: Long, onChange: (Long) -> Unit) {
    val current by rememberUpdatedState(ignored)
    Canvas(
        Modifier.matchParentSize().pointerInput(Unit) {
            detectTapGestures {
                val x = (it.x * 8 / size.width).toInt().coerceIn(0, 7)
                val y = (it.y * 8 / size.height).toInt().coerceIn(0, 7)
                onChange(current xor (1L shl (y * 8 + x)))
            }
        },
    ) {
        val cell = Size(size.width / 8, size.height / 8)
        for (y in 0 until 8) for (x in 0 until 8) {
            val corner = Offset(x * cell.width, y * cell.height)
            if ((ignored ushr (y * 8 + x)) and 1L == 1L) drawRect(Color(0xB3B91C1C), corner, cell)
            drawRect(Color.White.copy(alpha = .5f), corner, cell, style = Stroke(1.dp.toPx()))
        }
    }
}

@Composable
private fun Picture(model: LiveModel, onRenderer: (SurfaceViewRenderer?) -> Unit) {
    val label = stringResource(R.string.live_picture)
    AndroidView(
        factory = { context ->
            SurfaceViewRenderer(context).apply {
                init(model.egl.eglBaseContext, null)
                setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                model.screen = this
                onRenderer(this)
            }
        },
        // No fixed size: the view takes the shape of the picture, so nothing is cropped.
        modifier = Modifier.semantics { contentDescription = label },
        onRelease = {
            if (model.screen === it) model.screen = null
            onRenderer(null)
            it.release()
        },
    )
}

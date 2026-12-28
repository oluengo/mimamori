package io.github.oluengo.mimamori.ui

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.oluengo.mimamori.Permission
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.allows
import io.github.oluengo.mimamori.clips.Box
import io.github.oluengo.mimamori.clips.Gallery
import io.github.oluengo.mimamori.clips.Recording
import io.github.oluengo.mimamori.live.CameraStatus
import io.github.oluengo.mimamori.live.LiveModel
import io.github.oluengo.mimamori.live.LiveState
import io.github.oluengo.mimamori.live.Night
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

/** Colors of what is on, over the picture. */
private val Watching = Color(0xFF4ADE80)
private val Recorded = Color(0xFFFF4B45)
private val Lit = Color(0xFFFFD43B)
private val Moonlit = Color(0xFF8AB4FF)

/** One camera, from side to side. [title] is only needed if nothing else says its name. */
@Composable
fun LiveTab(model: LiveModel, live: LiveState, remote: RemoteState, title: String?, choosingZone: Boolean, onZoneDone: () -> Unit) {
    var renderer by remember { mutableStateOf<SurfaceViewRenderer?>(null) }
    val status = remote.status?.takeIf { remote.connected && live.live }
    val zone = choosingZone && status != null

    Column {
        Box(Modifier.fillMaxWidth().weight(1f).background(Palette.dark), Alignment.Center) {
            Box {
                Picture(model) { renderer = it }
                if (live.live && status != null) {
                    if (zone) {
                        Zone(status.ignoredZone) { model.remote.set("zone", it.toULong().toString(16)) }
                    } else {
                        remote.motion?.let { Moving(it) }
                    }
                }
            }
            if (!live.live) Problem(live, console = true)
            if (!zone) {
                Top(title, status, live, Modifier.align(Alignment.TopCenter))
                Controls(model, live, status, renderer, Modifier.align(Alignment.BottomCenter))
            }
        }
        if (zone) Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp)) {
            Note(stringResource(R.string.zone_help))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PlainButton(stringResource(R.string.zone_clear), Modifier.weight(1f)) { model.remote.set("zone", "0") }
                MainButton(stringResource(R.string.done), Modifier.weight(1f), onZoneDone)
            }
        }
    }
}

/** The name, and what the camera is doing. */
@Composable
private fun Top(title: String?, status: CameraStatus?, live: LiveState, modifier: Modifier) {
    var console by remember { mutableStateOf(false) }
    val tor = live.tor && !live.denied
    val recording = status != null && status.recording != Recording.NONE
    // Who can change it has its button below.
    val moon = status?.nightNow == true && !status.can.allows(Permission.NIGHT)
    val low = status?.lowSpace != null
    if (title == null && !recording && !tor && !moon && !low) return
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .55f), Color.Transparent)))
                .padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 30.dp),
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
        ) {
            Text(title.orEmpty(), Modifier.weight(1f), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // Without the shield, this is what tells.
            if (title != null && status != null && !status.can.allows(Permission.WATCH)) StateDot(status)
            if (moon) Icon(painterResource(R.drawable.ic_moon), stringResource(R.string.low_light), Modifier.size(18.dp), tint = Moonlit)
            // With color once the picture arrives; touching it tells more.
            if (tor) Onion(live.live, 22.dp, Modifier.clip(CircleShape).clickable(role = Role.Button) { console = !console }, label = stringResource(R.string.by_tor))
            if (status != null && recording) RecordingTime(status.recordingSince)
        }
        if (low) LowSpaceLabel(Modifier.offset(y = (-22).dp).padding(start = 18.dp))
        if (tor && live.live && console) TorConsole(Modifier.padding(horizontal = 16.dp).alpha(.92f))
    }
}

@Composable
private fun RecordingTime(since: Long) {
    val label = stringResource(R.string.state_recording)
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(since) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            delay(500)
        }
    }
    Row(Modifier.semantics(mergeDescendants = true) { contentDescription = label }, Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).background(Recorded, CircleShape))
        Text(
            durationText((now - since).coerceAtLeast(0)), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
        )
    }
}

/** What this viewer may do, over the picture. What is on has its color. */
@Composable
private fun Controls(model: LiveModel, live: LiveState, status: CameraStatus?, renderer: SurfaceViewRenderer?, modifier: Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val can = status?.can.orEmpty()
    var toast by remember { mutableStateOf<Toast?>(null) }
    Row(
        modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .6f)))).padding(top = 44.dp, bottom = 6.dp),
        Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        if (status == null || can.allows(Permission.WATCH)) {
            val armed = status?.armed == true
            Control(R.drawable.ic_shield, R.drawable.ic_shield_fill, stringResource(if (armed) R.string.pause else R.string.watch), status != null, Watching.takeIf { armed }) {
                model.remote.set("armed", !armed)
            }
        }
        if (status == null || can.allows(Permission.FULL)) {
            val byHand = status?.byHand == true
            // Also red while it records by itself, though this only stops what was begun by hand.
            val recording = status != null && status.recording != Recording.NONE
            Control(R.drawable.ic_record, R.drawable.ic_record_fill, stringResource(if (byHand) R.string.stop_recording else R.string.record), status != null, Recorded.takeIf { byHand || recording }) {
                model.remote.record(!byHand)
            }
        }
        if (status != null && can.allows(Permission.NIGHT)) {
            // From automatic to always, never, and again. With color when it is asked for, or working by itself.
            val next = Night.entries[(status.night.ordinal + 1) % Night.entries.size]
            val name = stringResource(R.string.low_light)
            val names = mapOf(Night.AUTO to R.string.automatic, Night.ON to R.string.always, Night.OFF to R.string.never).mapValues { stringResource(it.value) }
            val on = status.night == Night.ON || status.nightNow
            Control(R.drawable.ic_moon, R.drawable.ic_moon_fill, "$name: ${names[status.night]}", true, Moonlit.takeIf { on }) {
                model.remote.set("night", next.name)
                toast?.cancel()
                toast = Toast.makeText(context, "$name: ${names[next]}", Toast.LENGTH_SHORT).also { it.show() }
            }
        }
        if (status?.hasTorch == true && can.allows(Permission.NIGHT)) {
            Control(R.drawable.ic_torch, R.drawable.ic_torch_fill, stringResource(R.string.torch), true, Lit.takeIf { status.torch }) { model.remote.torch(!status.torch) }
        }
        Control(R.drawable.ic_photo, null, stringResource(R.string.capture), live.live, null) {
            renderer?.addFrameListener({ picture -> scope.launch { capture(context, picture) } }, 1f)
        }
    }
}

/** An icon over the picture, without background. [on] is its color while active. */
@Composable
private fun Control(@DrawableRes icon: Int, @DrawableRes fill: Int?, text: String, enabled: Boolean, on: Color?, modifier: Modifier = Modifier, onClick: () -> Unit) = Box(
    modifier.size(52.dp, 48.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick).alpha(if (enabled) 1f else .45f).semantics {
        contentDescription = text
        selected = on != null
    },
    Alignment.Center,
) {
    // A shadow, so that it is seen over anything.
    Icon(painterResource(icon), null, Modifier.offset(y = 1.dp).size(24.dp), tint = Color.Black.copy(alpha = .55f))
    if (on != null && fill != null) Icon(painterResource(fill), null, Modifier.size(24.dp), tint = on.copy(alpha = .3f))
    Icon(painterResource(icon), null, Modifier.size(24.dp), tint = on ?: Color.White)
}

private suspend fun capture(context: Context, picture: Bitmap) {
    val name = SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.ROOT).format(Date()) + ".jpg"
    val saved = withContext(Dispatchers.IO) {
        runCatching { Gallery.save(context, name, video = false) { picture.compress(Bitmap.CompressFormat.JPEG, 92, it) } }.isSuccess
    }
    Toast.makeText(context, if (saved) R.string.captured else R.string.not_saved, Toast.LENGTH_SHORT).show()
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
    if (!live.live) Problem(live, console = false)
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
    Control(R.drawable.ic_torch, R.drawable.ic_torch_fill, label, true, Lit.takeIf { status.torch }, modifier) { model.remote.torch(!status.torch) }
}

@Composable
private fun Problem(state: LiveState, console: Boolean) {
    val refused = state.refused
    val text = when {
        state.denied -> stringResource(R.string.live_denied)
        state.tor -> stringResource(if (state.slow) R.string.live_slow_tor else R.string.connecting_tor)
        state.relayDown -> stringResource(R.string.viewer_relay_down)
        refused != null -> refusedText(refused)
        state.slow -> stringResource(if (state.answered) R.string.live_no_video else R.string.live_slow)
        else -> stringResource(R.string.live_connecting)
    }
    // Covers the last picture, so an old one is never taken for live.
    Box(Modifier.fillMaxSize().background(Palette.dark).padding(24.dp), Alignment.Center) {
        Column(Modifier, Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
            Text(text, color = Color.White, fontSize = 15.sp, lineHeight = 22.sp, textAlign = TextAlign.Center)
            if (state.tor && !state.denied && console) TorConsole()
        }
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

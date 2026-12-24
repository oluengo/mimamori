package io.github.oluengo.mimamori.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.oluengo.mimamori.Peer
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.live.LiveModel
import io.github.oluengo.mimamori.live.LiveState
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer

@Composable
fun ColumnScope.LiveScreen(camera: Peer, onUnlink: () -> Unit, onChangeMode: () -> Unit, model: LiveModel = viewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    LifecycleStartEffect(camera) {
        model.start(camera)
        onStopOrDispose { model.stop() }
    }
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    Column {
        Title(camera.name, 22)
        Text(stringResource(R.string.live_subtitle), color = Palette.muted, fontSize = 13.sp)
    }
    Box(Modifier.fillMaxWidth().weight(1f).background(Palette.dark), Alignment.Center) {
        Picture(model)
        if (state.live) {
            Row(
                Modifier.align(Alignment.TopStart).padding(12.dp).tag(),
                Arrangement.spacedBy(6.dp),
                Alignment.CenterVertically,
            ) {
                Box(Modifier.size(8.dp).background(Color(0xFFEF4444), CircleShape))
                Text(stringResource(R.string.live_badge), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
            val facts = listOfNotNull("${state.lines}p", state.delayMs?.let { "$it ms" }).joinToString(" · ")
            Text(facts, Modifier.align(Alignment.BottomStart).padding(12.dp).tag(), color = Color.White, fontSize = 11.sp)
        } else {
            Text(
                problem(state),
                // Covers the last picture, so an old one is never taken for live.
                Modifier.fillMaxSize().background(Palette.dark).padding(24.dp),
                color = Color.White, fontSize = 15.sp, lineHeight = 22.sp, textAlign = TextAlign.Center,
            )
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        LinkButton(stringResource(R.string.unlink), Modifier.weight(1f), onClick = onUnlink)
        LinkButton(stringResource(R.string.change_mode), Modifier.weight(1f), onClick = onChangeMode)
    }
}

private fun Modifier.tag() = background(Color.Black.copy(alpha = .55f), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp)

@Composable
private fun problem(state: LiveState): String {
    val refused = state.refused
    return when {
        state.denied -> stringResource(R.string.live_denied)
        state.relayDown -> stringResource(R.string.viewer_relay_down)
        refused != null -> refusedText(refused)
        state.slow -> stringResource(if (state.answered) R.string.live_no_video else R.string.live_slow)
        else -> stringResource(R.string.live_connecting)
    }
}

@Composable
private fun Picture(model: LiveModel) {
    val label = stringResource(R.string.live_picture)
    AndroidView(
        factory = { context ->
            SurfaceViewRenderer(context).apply {
                init(model.egl.eglBaseContext, null)
                setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                model.screen = this
            }
        },
        // No fixed size: the view takes the shape of the picture, so nothing is cropped.
        modifier = Modifier.semantics { contentDescription = label },
        onRelease = {
            model.screen = null
            it.release()
        },
    )
}

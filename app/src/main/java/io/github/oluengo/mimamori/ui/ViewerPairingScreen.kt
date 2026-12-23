package io.github.oluengo.mimamori.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.ScanError
import io.github.oluengo.mimamori.ViewerModel
import io.github.oluengo.mimamori.ViewerState

@Composable
fun ViewerPairingScreen(onChangeMode: () -> Unit, model: ViewerModel = viewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    Screen {
        when (val current = state) {
            is ViewerState.Scan -> Scan(current.error, model::connect, onChangeMode)
            is ViewerState.Waiting -> Waiting(current, model::cancel)
            is ViewerState.Linked -> Linked(current.camera.name, model::unlink, onChangeMode)
        }
    }
}

@Composable
private fun ColumnScope.Scan(error: ScanError?, onCode: (String) -> Unit, onChangeMode: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    Title(stringResource(R.string.connect_title))
    QrScanner(Modifier.fillMaxWidth().weight(1f), onCode)
    Note(stringResource(R.string.scan_hint))
    error?.let {
        val text = when (it) {
            ScanError.BAD_CODE -> R.string.bad_code
            ScanError.NO_RELAY -> R.string.code_without_relay
            ScanError.REJECTED -> R.string.rejected
        }
        Note(stringResource(text), color = Palette.danger)
    }
    PlainButton(stringResource(R.string.paste_code), Modifier.fillMaxWidth()) { onCode(clipboard.getText()?.text.orEmpty()) }
    LinkButton(stringResource(R.string.change_mode), Modifier.align(Alignment.CenterHorizontally), onClick = onChangeMode)
}

@Composable
private fun ColumnScope.Waiting(state: ViewerState.Waiting, onCancel: () -> Unit) {
    BackHandler(onBack = onCancel)
    Title(stringResource(R.string.connect_title))
    Column(Modifier.fillMaxWidth().weight(1f), Arrangement.spacedBy(14.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Text(state.code, color = Palette.text, fontSize = 48.sp, fontWeight = FontWeight.Bold, letterSpacing = 10.sp)
        Title(stringResource(R.string.wait_title), 18, TextAlign.Center)
        Note(stringResource(R.string.wait_text), align = TextAlign.Center)
        if (state.relayDown) Note(stringResource(R.string.viewer_relay_down), color = Palette.danger, align = TextAlign.Center)
        state.refused?.let { Note(stringResource(R.string.relay_refused, it), color = Palette.danger, align = TextAlign.Center) }
    }
    PlainButton(stringResource(R.string.cancel), Modifier.fillMaxWidth(), onCancel)
}

@Composable
private fun ColumnScope.Linked(name: String, onUnlink: () -> Unit, onChangeMode: () -> Unit) {
    Column(Modifier.fillMaxWidth().weight(1f), Arrangement.spacedBy(14.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Icon(painterResource(R.drawable.ic_check), null, Modifier.size(64.dp), tint = Palette.success)
        Title(stringResource(R.string.connected_to, name), 18, TextAlign.Center)
        Note(stringResource(R.string.live_next), align = TextAlign.Center)
    }
    PlainButton(stringResource(R.string.unlink), Modifier.fillMaxWidth(), onUnlink)
    LinkButton(stringResource(R.string.change_mode), Modifier.align(Alignment.CenterHorizontally), onClick = onChangeMode)
}

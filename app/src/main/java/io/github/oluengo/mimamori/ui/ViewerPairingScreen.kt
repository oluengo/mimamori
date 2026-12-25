package io.github.oluengo.mimamori.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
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
import io.github.oluengo.mimamori.account.AccountModel

@Composable
fun ViewerPairingScreen(onChangeMode: () -> Unit, model: ViewerModel = viewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    val account: AccountModel = viewModel()
    var restoring by rememberSaveable { mutableStateOf(false) }
    SignerCalls(account)
    val current = state
    if (current is ViewerState.Linked) {
        ViewerRoot(current.cameras, model, account, onChangeMode)
        return
    }
    if (restoring && current is ViewerState.Scan) {
        BackHandler { restoring = false }
        Column(Modifier.fillMaxSize().background(Palette.background).safeDrawingPadding()) {
            PageHeader(stringResource(R.string.restore_nostr)) { restoring = false }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp)) {
                NostrPage(account, emptyList(), onLeave = {}) {
                    restoring = false
                    model.back()
                }
            }
        }
        return
    }
    Screen {
        when (current) {
            is ViewerState.Scan -> Scan(
                current.error,
                model::connect,
                onBack = model::back.takeIf { model.hasCameras },
                onRestore = { restoring = true },
                onChangeMode,
            )
            is ViewerState.Waiting -> Waiting(current, model::cancel)
            is ViewerState.Linked -> Unit
        }
    }
}

@Composable
private fun ColumnScope.Scan(error: ScanError?, onCode: (String) -> Unit, onBack: (() -> Unit)?, onRestore: () -> Unit, onChangeMode: () -> Unit) {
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
    if (onBack != null) {
        BackHandler(onBack = onBack)
        LinkButton(stringResource(R.string.back), Modifier.align(Alignment.CenterHorizontally), onClick = onBack)
    } else {
        LinkButton(stringResource(R.string.restore_nostr), Modifier.align(Alignment.CenterHorizontally), color = Palette.accent, onClick = onRestore)
        LinkButton(stringResource(R.string.change_mode), Modifier.align(Alignment.CenterHorizontally), onClick = onChangeMode)
    }
}

@Composable
private fun ColumnScope.Waiting(state: ViewerState.Waiting, onCancel: () -> Unit) {
    BackHandler(onBack = onCancel)
    Title(stringResource(R.string.connect_title))
    Column(Modifier.fillMaxWidth().weight(1f), Arrangement.spacedBy(14.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Text(state.code, color = Palette.text, fontSize = 48.sp, fontWeight = FontWeight.Bold, letterSpacing = 10.sp)
        Title(stringResource(R.string.wait_title), 18, TextAlign.Center)
        Note(stringResource(R.string.wait_text), align = TextAlign.Center)
        when {
            state.tor -> TorConsole()
            state.relayDown -> {
                Note(stringResource(R.string.viewer_relay_down), color = Palette.danger, align = TextAlign.Center)
                Note(stringResource(R.string.was_tailscale), align = TextAlign.Center)
            }
        }
        state.refused?.let { Note(refusedText(it), color = Palette.danger, align = TextAlign.Center) }
    }
    PlainButton(stringResource(R.string.cancel), Modifier.fillMaxWidth(), onCancel)
}

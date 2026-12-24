package io.github.oluengo.mimamori.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.nostr.Zaps
import kotlinx.coroutines.launch

/** Asks for an amount, gets an invoice and hands it to the user's wallet, which is what pays. */
@Composable
fun ZapButton() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var choosing by remember { mutableStateOf(false) }
    var amount by remember { mutableIntStateOf(1000) }
    var busy by remember { mutableStateOf(false) }
    var invoice by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    MainButton("⚡ " + stringResource(R.string.zap), Modifier.fillMaxWidth()) {
        invoice = null
        failed = false
        choosing = true
    }
    if (!choosing) return
    AlertDialog(
        onDismissRequest = { choosing = false },
        title = { Title(stringResource(R.string.zap), 18) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Segments(listOf(100, 500, 1000, 5000).map { it to "$it" }, amount) {
                    amount = it
                    invoice = null
                }
                Note(stringResource(if (invoice == null) R.string.zap_note else R.string.zap_no_wallet))
                if (failed) Note(stringResource(R.string.zap_failed), color = Palette.danger)
            }
        },
        confirmButton = {
            val ready = invoice
            LinkButton(stringResource(if (busy) R.string.wait else if (ready != null) R.string.copy_invoice else R.string.open_wallet), color = Palette.accent) {
                if (ready != null) {
                    copy(context, ready)
                } else if (!busy) scope.launch {
                    busy = true
                    val bill = runCatching { Zaps.invoice(LIGHTNING, amount) }.getOrNull()
                    busy = false
                    failed = bill == null
                    // Without a wallet on this phone, the invoice can still be copied.
                    if (bill != null) if (open(context, "lightning:$bill")) choosing = false else invoice = bill
                }
            }
        },
        dismissButton = { LinkButton(stringResource(R.string.cancel)) { choosing = false } },
    )
}

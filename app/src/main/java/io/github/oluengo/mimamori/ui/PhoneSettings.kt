package io.github.oluengo.mimamori.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.oluengo.mimamori.BuildConfig
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.Store

private const val REPOSITORY = "https://github.com/oluengo/mimamori"
const val BITCOIN = "bc1pnvdct6hfnh67p7dcg2e5mdveyz8jlxuzv4yflkxqccc72qkuc8ls8raspa"
const val LIGHTNING = "oluengo@rizful.com"

@Composable
fun AppearanceSettings() {
    val context = LocalContext.current
    val store = remember { Store(context.applicationContext) }
    val theme by Appearance.theme.collectAsState()
    val accent by Appearance.accent.collectAsState()
    var language by remember { mutableStateOf(Appearance.language(context, store)) }
    Section(stringResource(R.string.theme)) {
        Segments(Theme.entries.map { it to stringResource(it.label) }, theme) {
            store.theme = it
            Appearance.theme.value = it
        }
    }
    Section(stringResource(R.string.color)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Accent.entries.forEach { option ->
                val name = stringResource(option.label)
                val chosen = option == accent
                Box(
                    Modifier.size(44.dp)
                        .selectable(chosen, role = Role.RadioButton) {
                            store.accent = option
                            Appearance.accent.value = option
                        }
                        .border(3.dp, if (chosen) Palette.text else Color.Transparent, CircleShape)
                        .padding(6.dp)
                        .background(option.light, CircleShape)
                        .semantics { contentDescription = name },
                )
            }
        }
    }
    Section(stringResource(R.string.language)) {
        Segments(listOf(null to stringResource(R.string.automatic), "ca" to "Català", "es" to "Español", "en" to "English"), language) {
            language = it
            Appearance.setLanguage(context, store, it)
            if (Build.VERSION.SDK_INT < 33) (context as? Activity)?.recreate()
        }
    }
}

fun copy(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Mimamori", text))
    Toast.makeText(context, R.string.copied, Toast.LENGTH_SHORT).show()
}

fun open(context: Context, address: String): Boolean =
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address))) }.isSuccess

@Composable
fun AboutPage() {
    val context = LocalContext.current
    Section {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            Title(stringResource(R.string.app_name), 20)
            Text(stringResource(R.string.version, BuildConfig.VERSION_NAME) + " beta", color = Palette.muted, fontSize = 13.sp)
        }
        Link(stringResource(R.string.source_code), REPOSITORY.removePrefix("https://")) { open(context, REPOSITORY) }
        Link(stringResource(R.string.report_problem), null) { open(context, "$REPOSITORY/issues/new") }
    }
    Section(stringResource(R.string.support)) {
        Address("₿", Color(0xFFF7931A), "Bitcoin", BITCOIN)
        Address("⚡", Color(0xFF7B3FE4), "Lightning", LIGHTNING)
        ZapButton()
    }
}

@Composable
private fun Link(title: String, summary: String?, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 48.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title, color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        summary?.let { Text(it, color = Palette.muted, fontSize = 12.sp) }
    }
    Text("↗", color = Palette.muted)
}

@Composable
private fun Address(symbol: String, color: Color, name: String, address: String) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().clickable { copy(context, address) }.heightIn(min = 52.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Box(Modifier.size(34.dp).background(color, CircleShape), Alignment.Center) {
            Text(symbol, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f)) {
            Text(name, color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(if (address.length > 24) address.take(12) + "…" + address.takeLast(8) else address, color = Palette.muted, fontSize = 12.sp)
        }
        Text(stringResource(R.string.copy), color = Palette.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

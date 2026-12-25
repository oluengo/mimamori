package io.github.oluengo.mimamori.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.Store

/** A line of the settings index. */
class Entry(@DrawableRes val icon: Int, val title: String, val summary: String? = null, val onClick: () -> Unit)

/** The settings, as an index in blocks; each entry opens its own page. */
@Composable
fun SettingsIndex(own: List<Entry>, common: List<Entry>) {
    // What is Mimamori's own stands out, folded until it is opened; the rest is the same in all the apps.
    val context = LocalContext.current
    val store = remember { Store(context.applicationContext) }
    var open by remember { mutableStateOf(store.ownOpen) }
    OwnHeader(own, open) {
        open = !open
        store.ownOpen = open
    }
    if (open) EntryList(own, stands = true)
    EntryList(common)
}

/** One line with what there is inside. */
@Composable
private fun OwnHeader(own: List<Entry>, open: Boolean, onClick: () -> Unit) = Surface(
    Modifier.fillMaxWidth(), RoundedCornerShape(16.dp), Palette.soft, border = BorderStroke(1.dp, Palette.accent.copy(alpha = .35f)),
) {
    val name = stringResource(R.string.app_name)
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).semantics {
            if (open) collapse { onClick(); true } else expand { onClick(); true }
        }.heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_next), null, Modifier.size(18.dp).rotate(if (open) 90f else 0f), tint = Palette.accent)
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)) { append(name) }
                own.forEach { append(" · " + it.title) }
            },
            Modifier.weight(1f), color = Palette.muted, fontSize = 13.sp, lineHeight = 19.sp,
        )
    }
}

@Composable
fun EntryList(block: List<Entry>, stands: Boolean = false) {
    Surface(
        Modifier.fillMaxWidth(), RoundedCornerShape(16.dp), if (stands) Palette.soft else Palette.card,
        border = BorderStroke(1.dp, if (stands) Palette.accent.copy(alpha = .35f) else Palette.line),
    ) {
        Column {
            block.forEachIndexed { index, entry ->
                if (index > 0) HorizontalDivider(Modifier.padding(start = 66.dp), color = Palette.line)
                Row(
                    Modifier.fillMaxWidth().clickable(onClick = entry.onClick).heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                    Arrangement.spacedBy(14.dp),
                    Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(38.dp).background(if (stands) Palette.card else Palette.soft, CircleShape), Alignment.Center) {
                        Icon(painterResource(entry.icon), null, Modifier.size(20.dp), tint = Palette.accent)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(entry.title, color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        entry.summary?.let { Text(it, color = Palette.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    Icon(painterResource(R.drawable.ic_next), null, Modifier.size(18.dp), tint = Palette.muted)
                }
            }
        }
    }
}

@Composable
fun PageHeader(title: String, onBack: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back), tint = Palette.text) }
    Title(title, 20)
}

@Composable
fun Section(title: String? = null, content: @Composable ColumnScope.() -> Unit) = Surface(
    Modifier.fillMaxWidth(), RoundedCornerShape(16.dp), Palette.card, border = BorderStroke(1.dp, Palette.line),
) {
    Column(Modifier.padding(14.dp), Arrangement.spacedBy(10.dp)) {
        title?.let { Text(it, color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
        content()
    }
}

@Composable
fun SwitchRow(title: String, summary: String?, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = onChange).heightIn(min = 48.dp),
    Arrangement.spacedBy(12.dp),
    Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title, color = Palette.text, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold)
        summary?.let { Text(it, color = Palette.muted, fontSize = 12.sp, lineHeight = 17.sp) }
    }
    Switch(on, null, enabled = enabled)
}

@Composable
fun <T> Segments(options: List<Pair<T, String>>, chosen: T, onChoose: (T) -> Unit) = SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
    options.forEachIndexed { index, (value, label) ->
        SegmentedButton(
            selected = value == chosen,
            onClick = { onChoose(value) },
            shape = SegmentedButtonDefaults.itemShape(index, options.size),
            // The color already tells; the tick would leave no room for the text.
            icon = {},
        ) { Text(label, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

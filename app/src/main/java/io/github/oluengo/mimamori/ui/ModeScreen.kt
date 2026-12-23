package io.github.oluengo.mimamori.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.oluengo.mimamori.Mode
import io.github.oluengo.mimamori.R

@Composable
fun ModeScreen(onChoose: (Mode) -> Unit) = Screen {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Spacer(Modifier.height(32.dp))
        Title(stringResource(R.string.app_name), 28)
        Text(stringResource(R.string.mode_question), color = Palette.muted, fontSize = 16.sp)
        Spacer(Modifier.height(4.dp))
        Choice(R.drawable.ic_camera, stringResource(R.string.mode_camera), stringResource(R.string.mode_camera_text)) { onChoose(Mode.CAMERA) }
        Choice(R.drawable.ic_viewer, stringResource(R.string.mode_viewer), stringResource(R.string.mode_viewer_text)) { onChoose(Mode.VIEWER) }
    }
    Note(stringResource(R.string.mode_note))
}

@Composable
private fun Choice(@DrawableRes icon: Int, title: String, text: String, onClick: () -> Unit) = Surface(
    onClick = onClick,
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    color = Color.White,
    border = BorderStroke(1.dp, Palette.line),
) {
    Row(
        Modifier.heightIn(min = 116.dp).padding(18.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, Modifier.size(32.dp), tint = Palette.accent)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = Palette.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Note(text)
        }
    }
}

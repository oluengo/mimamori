package io.github.oluengo.mimamori.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.oluengo.mimamori.R

@Composable
private fun Warning(title: String, text: String) = Row(
    Modifier.fillMaxWidth().background(Palette.warning, RoundedCornerShape(16.dp)).padding(14.dp),
    Arrangement.spacedBy(12.dp),
) {
    Icon(painterResource(R.drawable.ic_warning), null, Modifier.size(22.dp), tint = Palette.onWarning)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, color = Palette.onWarning, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold)
        Text(text, color = Palette.onWarning, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

/** What may go wrong with the recordings. [camera] is its name, or null on the camera's own phone. */
@Composable
fun ClipWarnings(camera: String?, lowSpace: Long?, waiting: Int) {
    if (lowSpace != null) Warning(
        stringResource(R.string.low_space),
        if (camera == null) stringResource(R.string.low_space_here, sizeText(lowSpace)) else stringResource(R.string.low_space_there, camera, sizeText(lowSpace)),
    )
    if (waiting > 0) {
        val title = pluralStringResource(R.plurals.waiting_clips, waiting, waiting)
        Warning(if (camera == null) title else "$camera: $title", stringResource(if (camera == null) R.string.waiting_here else R.string.waiting_there))
    }
}

/** Over the picture. */
@Composable
fun LowSpaceLabel(modifier: Modifier = Modifier) = Row(
    modifier.background(Color(0xFFFBBF24), CircleShape).padding(start = 7.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
    Arrangement.spacedBy(6.dp),
    Alignment.CenterVertically,
) {
    Icon(painterResource(R.drawable.ic_warning), null, Modifier.size(15.dp), tint = Color(0xFF1C1C1A))
    Text(stringResource(R.string.low_space_short), color = Color(0xFF1C1C1A), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
}

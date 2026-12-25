package io.github.oluengo.mimamori.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.tor.Tor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Starting = Color(0xFFFBBF24)

/** On something dark, like the picture. */
val TorOnDark = Color(0xFFC4A1FF)
private val TorOnLight = Color(0xFF7D4698)

/** Purple when [active]; amber, and breathing, while it is not. */
@Composable
fun Onion(active: Boolean, size: Dp, modifier: Modifier = Modifier, dark: Boolean = true, label: String? = null) {
    val strength = if (active) 1f else {
        val breath by rememberInfiniteTransition("onion").animateFloat(.35f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), "strength")
        breath
    }
    val on = if (dark || isDark()) TorOnDark else TorOnLight
    Icon(painterResource(R.drawable.ic_onion), label, modifier.size(size).alpha(strength), tint = if (active) on else Starting)
}

/** "Tor on", or how far it is. */
@Composable
fun torText(): String {
    val ready by Tor.ready.collectAsStateWithLifecycle()
    val percent by Tor.percent.collectAsStateWithLifecycle()
    return if (ready) stringResource(R.string.tor_on) else "Tor · $percent %"
}

/** What Tor has been doing, line by line. */
@Composable
fun TorConsole(modifier: Modifier = Modifier) {
    val ready by Tor.ready.collectAsStateWithLifecycle()
    val steps by Tor.steps.collectAsStateWithLifecycle()
    Column(
        modifier.fillMaxWidth().background(Color(0xFF15171B), RoundedCornerShape(12.dp)).padding(14.dp),
        Arrangement.spacedBy(5.dp),
    ) {
        Row(Modifier.padding(bottom = 3.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Onion(ready, 18.dp)
            Text(torText(), color = if (ready) TorOnDark else Starting, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        val clock = SimpleDateFormat("HH:mm:ss", Locale.ROOT)
        steps.takeLast(7).forEach { step ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(clock.format(Date(step.at)), color = Color(0xFF7C828C), fontSize = 11.sp, lineHeight = 15.sp, fontFamily = FontFamily.Monospace)
                Text(
                    stringResource(step.text) + if (step.detail.isEmpty()) "" else " ·\u00A0" + step.detail,
                    color = if (step.bad) Color(0xFFFF9B94) else Color(0xFFD7DAE0), fontSize = 11.sp, lineHeight = 15.sp, fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

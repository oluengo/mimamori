package io.github.oluengo.mimamori.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.isNotAllowed

/** What the viewer reads when the camera's relay refuses a message. */
@Composable
fun refusedText(reason: String): String =
    if (isNotAllowed(reason)) stringResource(R.string.viewer_not_allowed) else stringResource(R.string.relay_refused, reason)

/** 18.4 MB, in the phone's language. */
@Composable
fun sizeText(bytes: Long): String = android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current, bytes)

object Palette {
    val background = Color(0xFFF6F6F4)
    val text = Color(0xFF1C1C1A)
    val muted = Color(0xFF5C5C58)
    val line = Color(0xFFD8D8D3)
    val accent = Color(0xFF1D4ED8)
    val danger = Color(0xFFB91C1C)
    val success = Color(0xFF166534)
    val dark = Color(0xFF2B2D31)
}

@Composable
fun MimamoriTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = lightColorScheme(
        primary = Palette.accent,
        background = Palette.background,
        onBackground = Palette.text,
        surface = Color.White,
        onSurface = Palette.text,
        error = Palette.danger,
        secondaryContainer = Color(0xFFDBEAFE),
        onSecondaryContainer = Palette.accent,
        surfaceContainerHigh = Color.White,
        outline = Color(0xFF8A8A84),
    ),
    content = content,
)

@Composable
fun Screen(content: @Composable ColumnScope.() -> Unit) = Column(
    modifier = Modifier.fillMaxSize().background(Palette.background).safeDrawingPadding().padding(horizontal = 22.dp, vertical = 16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
    content = content,
)

@Composable
fun Title(text: String, size: Int = 20, align: TextAlign = TextAlign.Start) = Text(
    text,
    modifier = Modifier.semantics { heading() },
    color = Palette.text,
    fontSize = size.sp,
    lineHeight = (size * 1.3).sp,
    fontWeight = FontWeight.Bold,
    textAlign = align,
)

@Composable
fun Note(text: String, modifier: Modifier = Modifier, color: Color = Palette.muted, align: TextAlign = TextAlign.Start) =
    Text(text, modifier, color = color, fontSize = 14.sp, lineHeight = 20.sp, textAlign = align)

private val shape = RoundedCornerShape(12.dp)
private val padding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)

@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) = Button(
    onClick, modifier.heightIn(min = 52.dp), shape = shape, contentPadding = padding,
) { Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }

@Composable
fun PlainButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) = OutlinedButton(
    onClick,
    modifier.heightIn(min = 52.dp),
    shape = shape,
    border = BorderStroke(1.dp, Palette.line),
    colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.White, contentColor = Palette.text),
    contentPadding = padding,
) { Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }

@Composable
fun LinkButton(text: String, modifier: Modifier = Modifier, color: Color = Palette.muted, onClick: () -> Unit) = TextButton(
    onClick, modifier.heightIn(min = 48.dp), colors = ButtonDefaults.textButtonColors(contentColor = color),
) { Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }

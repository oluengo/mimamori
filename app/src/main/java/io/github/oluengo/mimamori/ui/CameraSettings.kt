package io.github.oluengo.mimamori.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.sp
import io.github.oluengo.mimamori.Permission
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.allows
import io.github.oluengo.mimamori.clips.Recording
import io.github.oluengo.mimamori.live.CameraControl
import io.github.oluengo.mimamori.live.CameraStatus
import io.github.oluengo.mimamori.live.Night
import kotlin.math.roundToInt

/** Changes one setting of a camera: this phone's own, or a linked one. */
typealias SetCamera = (key: String, value: Any) -> Unit

@Composable
fun statusText(status: CameraStatus): String = stringResource(
    when {
        status.recording != Recording.NONE -> R.string.state_recording
        status.armed -> R.string.state_armed
        else -> R.string.state_paused
    },
)

/** [onChooseZone] is null where there is no picture to choose on. */
@Composable
fun WatchSettings(status: CameraStatus, set: SetCamera, onChooseZone: (() -> Unit)?) {
    val full = status.can.allows(Permission.FULL)
    if (!full && !status.can.allows(Permission.WATCH)) return
    Section(stringResource(R.string.detection)) {
        SwitchRow(stringResource(R.string.watch), stringResource(R.string.watch_note), status.armed) { set("armed", it) }
        if (!full) return@Section
        var level by remember(status.sensitivity) { mutableFloatStateOf(status.sensitivity.toFloat()) }
        val label = stringResource(R.string.sensitivity, level.roundToInt())
        Text(label, color = Palette.text, fontSize = 14.sp)
        Slider(
            value = level,
            onValueChange = { level = it },
            modifier = Modifier.semantics { contentDescription = label },
            valueRange = 1f..10f,
            steps = 8,
            onValueChangeFinished = { set("sens", level.roundToInt()) },
        )
        val squares = java.lang.Long.bitCount(status.ignoredZone)
        Note(if (squares == 0) stringResource(R.string.zone_all) else stringResource(R.string.zone_part, squares))
        onChooseZone?.let { PlainButton(stringResource(R.string.choose_zone), Modifier.fillMaxWidth(), it) }
        Note(stringResource(R.string.clip_length))
        Note(stringResource(R.string.cleaning_note))
    }
}

@Composable
fun PictureSettings(status: CameraStatus, set: SetCamera) {
    val full = status.can.allows(Permission.FULL)
    if (!full && !status.can.allows(Permission.NIGHT)) return
    if (full) Section(stringResource(R.string.resolution)) {
        Segments(CameraControl.LINES.map { it to "${it}p" }, status.lines) { set("lines", it) }
        Note(stringResource(R.string.recording_note))
    }
    Section(stringResource(R.string.low_light)) {
        Segments(
            listOf(
                Night.AUTO to stringResource(R.string.automatic),
                Night.ON to stringResource(R.string.always),
                Night.OFF to stringResource(R.string.never),
            ),
            status.night,
        ) { set("night", it.name) }
        if (status.night != Night.OFF) Note(stringResource(if (status.nightNow) R.string.night_working else R.string.night_waiting), color = Palette.text)
        Note(stringResource(R.string.low_light_note))
        if (status.light.isNotEmpty()) Note(stringResource(R.string.light_reading, status.light))
    }
}

/** Lets browsers reach these cameras; null for those that are not there or do not allow it. */
@Composable
fun WebPage(cameras: List<Triple<String, CameraStatus?, SetCamera>>) {
    val context = LocalContext.current
    Section {
        Note(stringResource(R.string.web_viewer_note))
        cameras.forEach { (name, status, set) ->
            val on = status?.takeIf { it.can.allows(Permission.FULL) }?.web
            SwitchRow(name, if (status == null) stringResource(R.string.not_connected) else if (on == null) stringResource(R.string.not_allowed_here) else null, on == true, enabled = on != null) { set("web", it) }
        }
        LinkButton(WEB_ADDRESS, color = Palette.accent) { open(context, "https://$WEB_ADDRESS/") }
    }
}

const val WEB_ADDRESS = "oluengo.github.io/mimamori/live"

@Composable
fun NameSetting(status: CameraStatus, set: SetCamera) {
    val focus = LocalFocusManager.current
    var name by remember(status.name) { mutableStateOf(status.name) }
    fun save() {
        if (name.isNotBlank()) set("name", name.trim())
        focus.clearFocus()
    }
    OutlinedTextField(
        value = name,
        onValueChange = { name = it.take(40) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.camera_name)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { save() }),
    )
    if (name.isNotBlank() && name.trim() != status.name) MainButton(stringResource(R.string.save), Modifier.fillMaxWidth(), ::save)
}

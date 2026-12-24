package io.github.oluengo.mimamori.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.oluengo.mimamori.Permission
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.allows
import io.github.oluengo.mimamori.live.CameraControl
import io.github.oluengo.mimamori.live.CameraStatus
import io.github.oluengo.mimamori.live.Night
import io.github.oluengo.mimamori.live.RemoteCamera
import io.github.oluengo.mimamori.live.RemoteState
import kotlin.math.roundToInt

@Composable
fun SettingsTab(camera: RemoteCamera, state: RemoteState, onChooseZone: () -> Unit, onUnlink: () -> Unit, onChangeMode: () -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
        val status = state.status?.takeIf { state.connected }
        when {
            status == null -> Note(stringResource(R.string.settings_offline))
            status.can.allows(Permission.FULL) -> CameraSettings(camera, status, onChooseZone)
            else -> {
                if (status.can.allows(Permission.NIGHT)) Section(stringResource(R.string.mode_camera)) { LowLight(camera, status) }
                Note(stringResource(R.string.limited_note))
            }
        }
        Section(stringResource(R.string.this_phone)) {
            UpdateSwitch()
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PlainButton(stringResource(R.string.unlink), Modifier.weight(1f), onUnlink)
                PlainButton(stringResource(R.string.change_mode), Modifier.weight(1f), onChangeMode)
            }
        }
    }
}

@Composable
private fun CameraSettings(camera: RemoteCamera, status: CameraStatus, onChooseZone: () -> Unit) {
    Section(stringResource(R.string.detection)) {
        var level by remember(status.sensitivity) { mutableFloatStateOf(status.sensitivity.toFloat()) }
        val label = stringResource(R.string.sensitivity, level.roundToInt())
        Text(label, color = Palette.text, fontSize = 13.sp)
        Slider(
            value = level,
            onValueChange = { level = it },
            modifier = Modifier.semantics { contentDescription = label },
            valueRange = 1f..10f,
            steps = 8,
            onValueChangeFinished = { camera.set("sens", level.roundToInt()) },
        )
        val squares = java.lang.Long.bitCount(status.ignoredZone)
        Note(if (squares == 0) stringResource(R.string.zone_all) else stringResource(R.string.zone_part, squares))
        PlainButton(stringResource(R.string.choose_zone), Modifier.fillMaxWidth(), onChooseZone)
        Note(stringResource(R.string.clip_length))
    }
    Section(stringResource(R.string.recording_section)) {
        Text(stringResource(R.string.resolution), color = Palette.text, fontSize = 13.sp)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            CameraControl.LINES.forEachIndexed { index, lines ->
                SegmentedButton(
                    selected = status.lines == lines,
                    onClick = { camera.set("lines", lines) },
                    shape = SegmentedButtonDefaults.itemShape(index, CameraControl.LINES.size),
                ) { Text("${lines}p") }
            }
        }
        Note(stringResource(R.string.recording_note))
        LowLight(camera, status)
        Note(stringResource(R.string.cleaning_note))
    }
    Section(stringResource(R.string.mode_camera)) {
        val focus = LocalFocusManager.current
        var name by remember(status.name) { mutableStateOf(status.name) }
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(40) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.camera_name)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                camera.set("name", name)
                focus.clearFocus()
            }),
        )
        if (name.isNotBlank() && name != status.name) MainButton(stringResource(R.string.save), Modifier.fillMaxWidth()) {
            camera.set("name", name)
            focus.clearFocus()
        }
        val battery = if (status.charging) R.string.battery_charging else R.string.battery_not_charging
        Note(stringResource(R.string.battery) + ": " + stringResource(battery, status.battery))
        Note(stringResource(R.string.temperature) + ": " + "%.0f °C".format(status.temperature))
    }
}

@Composable
private fun LowLight(camera: RemoteCamera, status: CameraStatus) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text(stringResource(R.string.low_light), color = Palette.text, fontSize = 13.sp)
    val choices = listOf(Night.AUTO to R.string.automatic, Night.ON to R.string.always, Night.OFF to R.string.never)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        choices.forEachIndexed { index, (night, label) ->
            SegmentedButton(
                selected = status.night == night,
                onClick = { camera.set("night", night.name) },
                shape = SegmentedButtonDefaults.itemShape(index, choices.size),
            ) { Text(stringResource(label), maxLines = 1) }
        }
    }
    Note(stringResource(R.string.low_light_note))
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) = Surface(
    Modifier.fillMaxWidth(), RoundedCornerShape(12.dp), Color.White, border = BorderStroke(1.dp, Palette.line),
) {
    Column(Modifier.padding(14.dp), Arrangement.spacedBy(10.dp)) {
        Text(title, color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        content()
    }
}

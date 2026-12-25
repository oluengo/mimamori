package io.github.oluengo.mimamori.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.oluengo.mimamori.BuildConfig
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.Store
import io.github.oluengo.mimamori.update.Updater
import kotlinx.coroutines.launch

/** Looks for a new version when the app opens, and offers it. Shows nothing if there is none. */
@Composable
fun UpdateNotice(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by Updater.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        scope.launch { Updater.check(context, hours = 1) }
        onPauseOrDispose { }
    }
    LaunchedEffect(state.confirm) {
        state.confirm?.let {
            Updater.asked()
            runCatching { context.startActivity(it) }
        }
    }
    val release = state.available ?: return
    Surface(modifier.fillMaxWidth(), RoundedCornerShape(12.dp), Palette.soft) {
        Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            val progress = state.progress
            Text(
                when {
                    progress != null -> stringResource(R.string.updating, progress)
                    state.failed -> stringResource(R.string.update_failed)
                    else -> stringResource(R.string.update_available, release.version)
                },
                Modifier.weight(1f).padding(vertical = 10.dp), color = Palette.text, fontSize = 13.sp, lineHeight = 18.sp,
            )
            if (progress == null) LinkButton(stringResource(if (state.failed) R.string.retry else R.string.update), color = Palette.accent) {
                if (Updater.canInstall(context)) {
                    Updater.install(context)
                } else {
                    // Once: Android wants the user to trust this app to install its updates.
                    val packageUri = Uri.fromParts("package", context.packageName, null)
                    runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, packageUri)) }
                }
            }
        }
    }
}

@Composable
fun UpdateSwitch() {
    val context = LocalContext.current
    val store = remember { Store(context.applicationContext) }
    var on by remember { mutableStateOf(store.autoUpdate) }
    SwitchRow(stringResource(R.string.auto_update), stringResource(R.string.version, BuildConfig.VERSION_NAME), on) {
        on = it
        store.autoUpdate = it
        store.updateCheckedAt = 0
        if (!it) Updater.turnedOff()
    }
    val scope = rememberCoroutineScope()
    val state by Updater.state.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf(false) }
    /** Whether GitHub answered, once asked from here. */
    var answered by remember { mutableStateOf<Boolean?>(null) }
    UpdateNotice()
    if (state.available == null) {
        PlainButton(stringResource(if (busy) R.string.looking else R.string.look_now), Modifier.fillMaxWidth()) {
            if (!busy) scope.launch {
                busy = true
                answered = null
                answered = Updater.checkNow(context)
                busy = false
            }
        }
        answered?.let { Note(stringResource(if (it) R.string.up_to_date else R.string.look_failed), color = if (it) Palette.muted else Palette.danger) }
    }
}

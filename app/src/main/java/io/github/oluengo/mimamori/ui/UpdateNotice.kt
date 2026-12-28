package io.github.oluengo.mimamori.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.oluengo.mimamori.BuildConfig
import io.github.oluengo.mimamori.Mode
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.Store
import io.github.oluengo.mimamori.update.UpdateProblem
import io.github.oluengo.mimamori.update.Updater
import kotlinx.coroutines.launch

private val UpdateProblem.title get() = when (this) {
    UpdateProblem.OFFLINE -> R.string.problem_offline
    UpdateProblem.ANOTHER_KEY -> R.string.problem_key
    UpdateProblem.ANOTHER_FILE -> R.string.problem_file
    UpdateProblem.OTHER -> R.string.update_failed
}

private val UpdateProblem.note get() = when (this) {
    UpdateProblem.OFFLINE -> R.string.problem_offline_note
    UpdateProblem.ANOTHER_KEY -> R.string.problem_key_note
    UpdateProblem.ANOTHER_FILE -> R.string.problem_file_note
    UpdateProblem.OTHER -> R.string.problem_other_note
}

private fun update(context: Context) {
    if (Updater.canInstall(context)) {
        Updater.install(context)
    } else {
        // Once: Android wants the user to trust this app to install its updates.
        val packageUri = Uri.fromParts("package", context.packageName, null)
        runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, packageUri)) }
    }
}

/** Android's own confirmation, when it wants one. */
@Composable
private fun Confirmation() {
    val context = LocalContext.current
    val state by Updater.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.confirm) {
        state.confirm?.let {
            Updater.asked()
            runCatching { context.startActivity(it) }
        }
    }
}

/** On the main screens: says that there is a new version. Shows nothing if there is none, or if it is turned off. */
@Composable
fun UpdateNotice(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by Updater.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        scope.launch { Updater.check(context) }
        onPauseOrDispose { }
    }
    Confirmation()
    val release = state.available ?: return
    var open by remember { mutableStateOf(false) }
    val progress = state.progress
    Surface({ if (progress == null) open = true }, modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = Palette.soft) {
        Text(
            when {
                progress != null -> stringResource(R.string.updating, progress)
                state.problem != null -> stringResource(state.problem!!.title)
                else -> stringResource(R.string.update_available, release.version, BuildConfig.VERSION_NAME)
            },
            Modifier.padding(14.dp), color = Palette.text, fontSize = 13.sp, lineHeight = 18.sp,
        )
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Title("Mimamori ${release.version}", 18) },
        text = { LinkButton(stringResource(R.string.whats_new), color = Palette.accent) { open(context, Updater.notes(release.version)) } },
        confirmButton = {
            LinkButton(stringResource(R.string.update), color = Palette.accent) {
                open = false
                update(context)
            }
        },
        dismissButton = { LinkButton(stringResource(R.string.close)) { open = false } },
    )
}

@Composable
fun UpdatesPage(mode: Mode) {
    val context = LocalContext.current
    val store = remember { Store(context.applicationContext) }
    val scope = rememberCoroutineScope()
    val state by Updater.state.collectAsStateWithLifecycle()
    var on by remember { mutableStateOf(store.autoUpdate) }
    var busy by remember { mutableStateOf(false) }
    /** Whether GitHub answered, once asked from here. */
    var answered by remember { mutableStateOf<Boolean?>(null) }
    Confirmation()
    Section(stringResource(if (mode == Mode.CAMERA) R.string.update_alone else R.string.update_tell)) {
        Segments(listOf(false to stringResource(R.string.no), true to stringResource(R.string.yes)), on) {
            on = it
            store.autoUpdate = it
            store.updateCheckedAt = 0
            if (!it) Updater.turnedOff(store)
        }
        Note(stringResource(R.string.update_note))
    }
    Section {
        Note(stringResource(R.string.installed_version, installedVersion), color = Palette.text)
        PlainButton(stringResource(if (busy) R.string.looking else R.string.look_now), Modifier.fillMaxWidth()) {
            if (!busy && state.progress == null) scope.launch {
                busy = true
                answered = null
                answered = Updater.checkNow(context)
                busy = false
            }
        }
        val release = state.available
        val progress = state.progress
        when {
            progress != null -> Note(stringResource(R.string.updating, progress), color = Palette.text)
            answered == false -> Note(stringResource(R.string.look_failed), color = Palette.danger)
            release != null -> {
                val problem = state.problem
                if (problem == null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Column(Modifier.weight(1f)) { Note(stringResource(R.string.update_found, release.version), color = Palette.text) }
                    LinkButton(stringResource(R.string.update), color = Palette.accent) { update(context) }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(problem.title), color = Palette.danger, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Note(stringResource(problem.note))
                    }
                    MainButton(stringResource(R.string.retry), Modifier.fillMaxWidth()) { update(context) }
                }
                LinkButton(stringResource(R.string.whats_new)) { open(context, Updater.notes(release.version)) }
            }
            answered == true -> Note(stringResource(R.string.up_to_date, BuildConfig.VERSION_NAME))
        }
    }
}

/** Once, after installing or updating, to whoever does not have it on. */
@Composable
fun UpdateQuestion(mode: Mode) {
    val context = LocalContext.current
    val store = remember { Store(context.applicationContext) }
    var asking by remember { mutableStateOf(!store.updateAsked) }
    if (!asking) return
    fun answer(yes: Boolean) {
        store.updateAsked = true
        store.autoUpdate = yes
        asking = false
    }
    AlertDialog(
        onDismissRequest = {},
        title = { Title(stringResource(if (mode == Mode.CAMERA) R.string.ask_update_alone else R.string.ask_update_tell), 18) },
        text = { Note(stringResource(R.string.update_note)) },
        confirmButton = { LinkButton(stringResource(R.string.yes), color = Palette.accent) { answer(true) } },
        dismissButton = { LinkButton(stringResource(R.string.no)) { answer(false) } },
    )
}

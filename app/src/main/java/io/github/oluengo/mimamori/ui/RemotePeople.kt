package io.github.oluengo.mimamori.ui

import android.app.Activity
import android.app.KeyguardManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.live.RemoteCamera
import io.github.oluengo.mimamori.live.RemoteState

/** Asks for this phone's fingerprint, face or PIN, and then goes on. Null if it has no screen lock. */
@Composable
fun rememberOwnerCheck(onConfirmed: () -> Unit): (() -> Unit)? {
    val context = LocalContext.current
    val confirmed by rememberUpdatedState(onConfirmed)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) confirmed()
    }
    val keyguard = context.getSystemService(KeyguardManager::class.java)
    if (!keyguard.isDeviceSecure) return null
    val title = stringResource(R.string.people)
    val text = stringResource(R.string.confirm_owner)
    @Suppress("DEPRECATION") // The only one for every Android; new ones also show the fingerprint here.
    return { keyguard.createConfirmDeviceCredentialIntent(title, text)?.let(launcher::launch) }
}

@Composable
fun OwnerLock(onOpen: () -> Unit) {
    val check = rememberOwnerCheck(onOpen)
    Section {
        Title(stringResource(R.string.confirm_owner), 16)
        Note(stringResource(if (check == null) R.string.no_screen_lock else R.string.confirm_owner_note))
        if (check != null) MainButton(stringResource(R.string.confirm), Modifier.fillMaxWidth(), onClick = check)
    }
}

/** The people of a camera, managed from its master's phone. */
@Composable
fun RemotePeople(state: RemoteState, camera: RemoteCamera) {
    var adding by remember(camera) { mutableStateOf(false) }
    if (!state.connected || state.people == null) {
        Note(stringResource(R.string.not_connected))
        return
    }
    if (!adding) {
        PeopleList(state.people, onAdd = { adding = true }, camera::change, camera::remove) { _, _ ->
            MasterCard(stringResource(R.string.you), stringResource(R.string.master_only_there))
        }
        return
    }
    BackHandler { adding = false }
    LaunchedEffect(Unit) { camera.link(true) }
    DisposableEffect(Unit) { onDispose { camera.link(false) } }
    val linking = state.linking
    val request = linking?.request
    var asked by remember { mutableStateOf(false) }
    LaunchedEffect(request) {
        if (request == null && asked) adding = false
        asked = request != null
    }
    when {
        linking == null -> Note(stringResource(R.string.wait_camera))
        request != null -> Ask(request, isFirst = false, onReject = { camera.answer(request, null) }, onApprove = { camera.answer(request, it) })
        else -> {
            Code(linking.qr, linking.tor, onTor = { camera.link(true, it) }) {
                Note(stringResource(if (linking.tor) R.string.wait_tor_there else R.string.no_tailscale_there))
            }
            if (linking.blocked) Note(stringResource(R.string.blocked_there), color = Palette.danger)
        }
    }
    PlainButton(stringResource(R.string.back), Modifier.fillMaxWidth()) { adding = false }
}

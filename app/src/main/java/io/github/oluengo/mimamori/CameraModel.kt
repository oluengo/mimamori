package io.github.oluengo.mimamori

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope

/** People and permissions, on the camera's own screen. */
class CameraModel(app: Application) : AndroidViewModel(app) {
    private val linking = Linking(app, viewModelScope)
    val npub get() = linking.npub
    val state get() = linking.state

    fun start() = linking.start()

    fun stop() = linking.stop()

    fun choose(tor: Boolean) = linking.choose(tor)

    fun approve(permissions: Set<Permission>) = linking.approve(permissions)

    fun reject() = linking.reject()

    fun remove(viewer: Peer) = linking.remove(viewer)

    fun change(viewer: Peer) = linking.change(viewer)

    fun chooseMaster(viewer: Peer) = linking.chooseMaster(viewer)

    override fun onCleared() = linking.stop()
}

package io.github.oluengo.mimamori.account

import android.app.Application
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.Store
import io.github.oluengo.mimamori.nostr.Account
import io.github.oluengo.mimamori.nostr.Event
import io.github.oluengo.mimamori.nostr.Net
import io.github.oluengo.mimamori.nostr.Signer
import io.github.oluengo.mimamori.nostr.hex
import io.github.oluengo.mimamori.nostr.sha256
import io.github.oluengo.mimamori.ui.Accent
import io.github.oluengo.mimamori.ui.Appearance
import io.github.oluengo.mimamori.ui.Theme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AccountState(
    val account: Account? = null,
    /** Its public name and picture, once known. */
    val profile: Profile? = null,
    val busy: Boolean = false,
    @StringRes val error: Int? = null,
    /** When this phone last saved, or took, the copy; in seconds, or 0. */
    val savedAt: Long = 0,
    /** There are changes that need the user to be saved. */
    val pending: Boolean = false,
    /** Date of a copy that did not come from this phone: the user chooses which one stays. */
    val found: Long? = null,
    /** The copy that is being restored has a password. */
    val asksPassword: Boolean = false,
    val hasPassword: Boolean = false,
)

/** The viewer's optional Nostr account, and the backup it keeps, encrypted, in the account's relays. */
class AccountModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)
    val signer = Signer(app)
    private var found: Event? = null
    private var locked: String? = null
    private var triedAt = 0L
    private var triedHash = ""

    private val _state = MutableStateFlow(
        AccountState(store.account, Profile.known(store), savedAt = store.backupAt, hasPassword = store.vaultKey != null),
    )
    val state = _state.asStateFlow()

    fun enterWithAmber() = enter { signer.enterWithAmber() }

    fun enterWithBunker(address: String) = enter { signer.enterWithBunker(address) }

    private fun enter(how: suspend () -> Account?) = work {
        val account = how()
        if (account == null) {
            fail(R.string.enter_failed)
            return@work
        }
        store.account = account
        _state.update { it.copy(account = account) }
        lookProfile()
        look(quiet = false)
    }

    /** It may have changed since last time. */
    fun lookProfile() {
        val account = _state.value.account ?: return
        viewModelScope.launch {
            val profile = Profile.find(account.pubkey) ?: return@launch
            if (_state.value.account?.pubkey != account.pubkey) return@launch
            Profile.keep(store, profile)
            _state.update { it.copy(profile = profile) }
        }
    }

    fun leave() {
        store.account = null
        store.profile = null
        store.backupAt = 0
        store.backupHash = ""
        store.backupAuto = false
        store.vaultKey = null
        found = null
        locked = null
        _state.value = AccountState()
    }

    fun saveNow() = work { look(quiet = false, force = true) }

    /** Every few seconds with the app open: saves what has changed, if that needs nothing from the user. */
    fun tick() {
        val current = _state.value
        if (current.account == null || current.busy || current.found != null || !store.backupAuto) return
        val hash = hash(snapshot())
        if (hash == store.backupHash) return
        val now = SystemClock.elapsedRealtime()
        if (hash == triedHash && now - triedAt < 10 * 60_000) return
        triedHash = hash
        triedAt = now
        work { look(quiet = true, force = true) }
    }

    /** Looks for a copy this phone does not know of before writing over it. */
    private suspend fun look(quiet: Boolean, force: Boolean = false) {
        val account = _state.value.account ?: return
        val relays = Net.outbox(account.pubkey)
        val latest = relays?.let { Net.query((it + Net.defaults).distinct(), Net.filter(listOf(Signer.APP_DATA), account.pubkey, D)) }
            ?.filter { it.pubkey == account.pubkey && it.kind == Signer.APP_DATA && listOf("d", D) in it.tags }
        if (relays == null || latest == null) {
            if (!quiet) fail(R.string.no_relays)
            _state.update { it.copy(pending = true) }
            return
        }
        val event = latest.maxByOrNull { it.createdAt }
        if (event != null && event.createdAt > store.backupAt) {
            found = event
            _state.update { it.copy(found = event.createdAt) }
        } else if (event == null && store.cameras.isEmpty()) {
            // A new phone: nothing to restore, and nothing to save yet.
            store.backupAuto = true
            fail(R.string.no_backup_here)
        } else if (force || event == null) {
            save(account, relays, quiet)
        }
    }

    /** Keeps what this phone has instead of the copy that was found. */
    fun replace() = work {
        val account = _state.value.account ?: return@work
        val relays = Net.outbox(account.pubkey) ?: return@work fail(R.string.no_relays)
        store.backupAt = found?.createdAt ?: store.backupAt
        save(account, relays, quiet = false)
    }

    private suspend fun save(account: Account, relays: List<String>, quiet: Boolean) {
        val text = snapshot()
        val sealed = store.vaultKey?.let { key -> withContext(Dispatchers.Default) { Vault.lock(text, key) } } ?: text
        val content = signer.encrypt(account, sealed, quiet)
        val time = maxOf(System.currentTimeMillis() / 1000, store.backupAt + 1)
        val event = content?.let { signer.sign(account, Event.unsigned(account.pubkey, Signer.APP_DATA, listOf(listOf("d", D)), it, time), quiet) }
        if (event == null || Net.publish(relays, event) == 0) {
            _state.update { it.copy(pending = true) }
            if (!quiet) fail(if (event == null) R.string.not_signed else R.string.no_relays)
            return
        }
        done(time, hash(text))
    }

    private fun done(time: Long, hash: String) {
        store.backupAt = time
        store.backupHash = hash
        store.backupAuto = true
        found = null
        locked = null
        _state.update { it.copy(savedAt = time, pending = false, found = null, asksPassword = false, hasPassword = store.vaultKey != null) }
    }

    /** [onDone] once the cameras are in the store. */
    fun restore(onDone: () -> Unit) = work {
        val account = _state.value.account ?: return@work
        val event = found ?: return@work
        val text = signer.decrypt(account, event.content, quiet = false) ?: return@work fail(R.string.not_signed)
        if (runCatching { Vault.isLocked(text) }.getOrDefault(false)) {
            locked = text
            _state.update { it.copy(asksPassword = true) }
        } else {
            store.vaultKey = null
            apply(text, event, onDone)
        }
    }

    fun unlock(password: String, onDone: () -> Unit) = work {
        val event = found ?: return@work
        val text = locked ?: return@work
        val (open, key) = withContext(Dispatchers.Default) { Vault.unlock(text, password) } ?: return@work fail(R.string.wrong_password)
        store.vaultKey = key
        apply(open, event, onDone)
    }

    fun cancelPassword() {
        locked = null
        _state.update { it.copy(asksPassword = false, error = null) }
    }

    private fun apply(text: String, event: Event, onDone: () -> Unit) {
        val copy = Snapshot.parse(text) ?: return fail(R.string.bad_copy)
        val here = store.cameras
        store.cameras = here + copy.cameras.filter { camera -> here.none { it.pubkey == camera.pubkey } }
        copy.info.forEach { (camera, info) -> if (store.cameraInfo(camera) == null) store.saveCameraInfo(camera, info) }
        Theme.entries.find { it.name == copy.theme }?.let { store.theme = it }
        Accent.entries.find { it.name == copy.accent }?.let { store.accent = it }
        Appearance.load(store)
        // The cameras this phone already had are saved in the next round.
        done(event.createdAt, hash(text))
        onDone()
    }

    /** Null takes the password away. Saves again, since the copy changes. */
    fun setPassword(password: String?) = work {
        store.vaultKey = password?.let { withContext(Dispatchers.Default) { Vault.key(it) } }
        _state.update { it.copy(hasPassword = password != null) }
        look(quiet = false, force = true)
    }

    fun remember(camera: String, info: CameraInfo) = store.saveCameraInfo(camera, info)

    fun info(camera: String): CameraInfo? = store.cameraInfo(camera)

    private fun snapshot(): String {
        val cameras = store.cameras
        val info = cameras.mapNotNull { camera -> store.cameraInfo(camera.pubkey)?.let { camera.pubkey to it } }.toMap()
        return Snapshot(cameras, info, store.theme.name, store.accent.name).toString()
    }

    private fun hash(text: String) = sha256(text.toByteArray()).hex()

    private fun fail(@StringRes error: Int) = _state.update { it.copy(error = error) }

    private fun work(action: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                action()
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    companion object {
        /** Name of the copy among the account's app data. */
        const val D = "mimamori-backup"
    }
}

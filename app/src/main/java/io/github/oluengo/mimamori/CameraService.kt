package io.github.oluengo.mimamori

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.oluengo.mimamori.clips.Recording
import io.github.oluengo.mimamori.live.CameraControl
import io.github.oluengo.mimamori.live.CameraStreamer
import io.github.oluengo.mimamori.live.Notices
import io.github.oluengo.mimamori.nostr.CameraRelays
import io.github.oluengo.mimamori.nostr.Event
import io.github.oluengo.mimamori.nostr.Keys
import io.github.oluengo.mimamori.nostr.unhex
import io.github.oluengo.mimamori.tor.Onion
import io.github.oluengo.mimamori.tor.Tor
import io.github.oluengo.mimamori.ui.Appearance
import io.github.oluengo.mimamori.update.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ServiceState(
    val running: Boolean = false,
    val relayUp: Boolean = false,
    val watching: Int = 0,
    val cameraError: Boolean = false,
    val armed: Boolean = false,
    val recording: Boolean = false,
    val clips: Int = 0,
    val clipBytes: Long = 0,
    /** Bytes left, if too few; and recordings the gallery has not taken yet. */
    val lowSpace: Long? = null,
    val waiting: Int = 0,
    /** When the last clip with movement began, or 0. */
    val lastMotion: Long = 0,
    /** People a viewer asks to add. */
    val proposed: List<Peer> = emptyList(),
)

/** Keeps the camera reachable with the screen off, and answers the approved viewers. */
class CameraService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val store by lazy { Store(this) }
    private val privateKey by lazy { store.privateKey(Mode.CAMERA) }
    private var relays: CameraRelays? = null
    private var streamer: CameraStreamer? = null
    private var control: CameraControl? = null
    private var triedUpdate = ""
    private val notices = Notices(
        scope,
        viewers = { store.viewers.filter { it.notify && it.permissions.allows(Permission.CLIPS) }.map { it.pubkey } },
        send = { viewer, nonce, at -> send(viewer, nonce, Pairing.MOTION, at.toString(), store.cameraName) },
    )
    private var wakeLock: PowerManager.WakeLock? = null

    override fun attachBaseContext(context: Context) = super.attachBaseContext(Appearance.wrap(context))

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            ServiceCompat.startForeground(this, RUNNING_ID, runningNotification(0), ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } catch (e: Exception) {
            // Android only allows this with the app on screen; it may have restarted us on its own.
            android.util.Log.w("Mimamori", "Cannot start the camera service", e)
            askToOpen(this)
            stopSelf()
            return START_NOT_STICKY
        }
        store.settleUpdates()
        if (relays == null) open()
        return START_STICKY
    }

    private fun open() {
        getSystemService(NotificationManager::class.java).cancel(ALERT_ID)
        // Held for as long as the camera is on: this phone is meant to stay plugged in.
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mimamori:camera")
            .also { @Suppress("WakelockTimeout") it.acquire() }
        val streamer = CameraStreamer(
            applicationContext,
            send = ::send,
            onChange = { watching, error ->
                if (watching != _state.value.watching) {
                    getSystemService(NotificationManager::class.java).notify(RUNNING_ID, runningNotification(watching))
                }
                _state.update { it.copy(watching = watching, cameraError = error) }
            },
            onFrame = { control?.recorder?.onFrame(it) },
            onNight = { control?.nightChanged(it) },
            onClosing = {
                control?.recorder?.flush()
                control?.recorder?.cameraClosed()
            },
            onControl = { viewer, channel -> control?.attach(viewer, channel) ?: channel.close() },
            onControlOpen = { control?.opened(it) },
            onOrder = { viewer, order -> control?.receive(viewer, order) },
            onLeft = { control?.detach(it) },
        ).also { this.streamer = it }
        markSeen(null)
        _state.value = ServiceState(running = true)
        control = CameraControl(this, store, streamer.egl.eglBaseContext, scope, streamer::need, streamer::video, streamer::light, ::showControl, notices::motion)
        showControl()
        current = control
        relays = CameraRelays(
            privateKey = privateKey,
            filter = { Pairing.filter(Keys.publicKey(privateKey)) },
            onConnected = { up -> _state.update { it.copy(relayUp = up) } },
            onResult = { _, _, _ -> },
            onEvent = ::receive,
        ).also { it.open(store.web) }
        showControl()
        scope.launch {
            while (true) {
                delay(60_000)
                update()
            }
        }
        scope.launch {
            while (true) {
                delay(2000)
                streamer.tick(store.viewers.map { it.pubkey }.toSet())
                control?.broadcast()
            }
        }
    }

    /** Once a day; installs only if it will not cut anything and the camera can come back by itself. */
    private suspend fun update() {
        // What was found by hand is also installed by hand.
        if (!store.autoUpdate) return
        Updater.check(this)
        val release = Updater.state.value.available ?: return
        if (Updater.canInstallAlone(this) && Settings.canDrawOverlays(this)) {
            val idle = _state.value.watching == 0 && !_state.value.recording
            // After a failure, not again until the next version or by hand.
            if (idle && triedUpdate != release.version) {
                triedUpdate = release.version
                Updater.install(this)
            }
        } else if (triedUpdate != release.version) {
            triedUpdate = release.version
            alert(this, UPDATE_ID, getString(R.string.update_available, release.version, BuildConfig.VERSION_NAME))
        }
    }

    private fun showControl() {
        relays?.let {
            it.setWeb(store.web)
            // Also for who is leaving Tor, until it has.
            it.setTor(store.viewers.any { viewer -> viewer.tor || viewer.move != 0L })
            Onion.server?.onLive = { viewer, connection ->
                val known = store.viewers.find { it.pubkey == viewer }
                if (known != null) {
                    Tor.note(R.string.tor_viewer, known.name)
                    arrived(viewer, tor = true)
                    streamer?.start(viewer, connection) ?: connection.close()
                } else {
                    connection.say("DENIED")
                    connection.close()
                }
            }
        }
        val control = control ?: return
        _state.update {
            it.copy(
                armed = store.armed,
                recording = control.recording != Recording.NONE,
                clips = control.clipCount,
                clipBytes = control.clipBytes,
                lowSpace = control.lowSpace,
                waiting = control.waiting,
                lastMotion = control.lastMotion,
                proposed = control.proposed,
            )
        }
    }

    private fun receive(event: Event) {
        val message = Pairing.open(event, privateKey) ?: return
        val viewer = event.pubkey
        if (!store.viewers.approved(viewer)) {
            if (message.type == Pairing.LIVE_START) send(viewer, message.nonce, Pairing.LIVE_DENIED, "")
            return
        }
        // Linked before browsers were told apart.
        if (relays?.cameByWeb(viewer) == true && store.viewers.any { it.pubkey == viewer && !it.web }) {
            store.viewers = store.viewers.map { if (it.pubkey == viewer) it.copy(web = true, master = false) else it }
        }
        markSeen(viewer)
        arrived(viewer, tor = relays?.cameByTor(viewer) == true)
        when (message.type) {
            Pairing.LIVE_START -> streamer?.start(viewer, message.nonce)
            Pairing.LIVE_ANSWER -> streamer?.answer(viewer, message.nonce, message.data)
            Pairing.LIVE_STOP -> streamer?.stop(viewer, message.nonce)
            Pairing.NOTIFY_ON -> {
                wantsNotices(viewer, true)
                send(viewer, message.nonce, Pairing.NOTIFY_OK, "")
                notices.back(viewer)
            }
            Pairing.NOTIFY_OFF -> wantsNotices(viewer, false)
            Pairing.NOTIFY_TEST -> if (store.viewers.any { it.pubkey == viewer && it.notify && it.permissions.allows(Permission.CLIPS) }) {
                scope.launch {
                    // Time to turn the screen off, and see it arrive as it would.
                    delay(ViewerService.TEST_WAIT)
                    send(viewer, message.nonce, Pairing.NOTIFY_TEST, "", store.cameraName)
                }
            }
            Pairing.MOTION_SEEN -> notices.seen(viewer, message.nonce)
        }
    }

    /** If this viewer had to change its way, it has. */
    private fun arrived(viewer: String, tor: Boolean) {
        if (store.viewers.none { it.pubkey == viewer && it.move != 0L && it.tor == tor }) return
        store.viewers = store.viewers.map { if (it.pubkey == viewer) it.copy(move = 0) else it }
        showControl()
    }

    /** When a browser is used; without [viewer], for those of before this was written down. */
    private fun markSeen(viewer: String?) {
        val before = store.viewers
        val after = before.seen(viewer)
        if (after !== before) store.viewers = after
    }

    private fun wantsNotices(viewer: String, on: Boolean) {
        if (store.viewers.any { it.pubkey == viewer && it.notify != on }) {
            store.viewers = store.viewers.map { if (it.pubkey == viewer) it.copy(notify = on) else it }
        }
    }

    private fun send(viewer: String, nonce: String, type: String, data: String, name: String = Build.MODEL) {
        relays?.publish(Pairing.seal(privateKey, viewer.unhex(), Message(type, nonce, name, data)), viewer)
    }

    override fun onDestroy() {
        scope.cancel()
        current = null
        // The camera closes first and lets the current clip finish.
        val streamer = streamer
        val control = control
        this.streamer = null
        streamer?.stopAll()
        control?.release()
        this.control = null
        streamer?.release()
        relays?.close()
        relays = null
        wakeLock?.release()
        _state.value = ServiceState()
        super.onDestroy()
    }

    private fun runningNotification(watching: Int): Notification {
        channel(this, RUNNING_CHANNEL, R.string.channel_camera, NotificationManager.IMPORTANCE_LOW)
        return NotificationCompat.Builder(this, RUNNING_CHANNEL)
            .setSmallIcon(R.drawable.ic_camera)
            .setContentTitle(getString(if (watching > 0) R.string.notification_live else R.string.notification_ready))
            .setContentIntent(openApp(this))
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val RUNNING_ID = 1
        private const val ALERT_ID = 2
        private const val UPDATE_ID = 3
        private const val RUNNING_CHANNEL = "camera"
        private const val ALERT_CHANNEL = "alerts"

        private val _state = MutableStateFlow(ServiceState())
        val state = _state.asStateFlow()

        /** Null while the service is stopped. */
        var current: CameraControl? = null
            private set

        /** Only with the app on screen and the camera permission granted. */
        fun start(context: Context) = ContextCompat.startForegroundService(context, Intent(context, CameraService::class.java))

        fun stop(context: Context) {
            context.stopService(Intent(context, CameraService::class.java))
        }

        fun askToOpen(context: Context) = alert(context, ALERT_ID, context.getString(R.string.notification_open))

        private fun alert(context: Context, id: Int, text: String) {
            channel(context, ALERT_CHANNEL, R.string.channel_alerts, NotificationManager.IMPORTANCE_HIGH)
            val notification = NotificationCompat.Builder(context, ALERT_CHANNEL)
                .setSmallIcon(R.drawable.ic_camera)
                .setContentTitle(context.getString(R.string.app_name))
                .setContentText(text)
                .setContentIntent(openApp(context))
                .setAutoCancel(true)
                .build()
            context.getSystemService(NotificationManager::class.java).notify(id, notification)
        }

        private fun openApp(context: Context) = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )

        private fun channel(context: Context, id: String, name: Int, importance: Int) = context
            .getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(id, context.getString(name), importance))
    }
}

/**
 * After a restart or an update. Android does not let an app use the camera from the background, so
 * the app opens itself if the user allowed it, and otherwise leaves a notification to tap.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val store = Store(context)
        ViewerService.update(context)
        if (store.mode != Mode.CAMERA || !store.cameraOn) return
        CameraService.askToOpen(context)
        if (Settings.canDrawOverlays(context)) {
            context.startActivity(
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(MainActivity.FROM_BOOT, true),
            )
        }
    }
}

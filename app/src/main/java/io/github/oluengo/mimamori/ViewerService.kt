package io.github.oluengo.mimamori

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.oluengo.mimamori.nostr.Event
import io.github.oluengo.mimamori.nostr.Keys
import io.github.oluengo.mimamori.nostr.Relay
import io.github.oluengo.mimamori.nostr.hex
import io.github.oluengo.mimamori.nostr.randomBytes
import io.github.oluengo.mimamori.nostr.unhex
import io.github.oluengo.mimamori.ui.Appearance
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** How the test of the notifications goes. */
enum class NoticeTest { WAITING, ARRIVED, FAILED }

/** Listens to the linked cameras with the app closed, and shows a notification when something moves. */
class ViewerService : Service() {
    private class Link(val peer: Peer, val relay: Relay) {
        var up = false
        /** Asked and not answered yet. */
        var waiting = false
        var lastSeen = ""
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val store by lazy { Store(this) }
    private val privateKey by lazy { store.privateKey(Mode.VIEWER) }
    private val links = mutableMapOf<String, Link>()
    private var begun = false
    private val alarms by lazy { getSystemService(AlarmManager::class.java) }
    private val wake by lazy { getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mimamori:viewer") }
    private val ticking by lazy {
        PendingIntent.getBroadcast(this, 0, Intent(TICK).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE)
    }

    private val ticks = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = tick()
    }

    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            scope.launch { links.values.forEach { it.relay.hurry() } }
        }
    }

    override fun attachBaseContext(context: Context) = super.attachBaseContext(Appearance.wrap(context))

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            ServiceCompat.startForeground(this, RUNNING_ID, running(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } catch (e: Exception) {
            // Android may not allow it from the background; it starts again when the app is opened.
            Log.w("Mimamori", "Cannot listen to the cameras", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!wanted(store)) {
            stopSelf()
            return START_NOT_STICKY
        }
        begin()
        update()
        current = this
        return START_STICKY
    }

    private fun begin() {
        if (begun) return
        begun = true
        ContextCompat.registerReceiver(this, ticks, IntentFilter(TICK), ContextCompat.RECEIVER_NOT_EXPORTED)
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(network)
        nextTick()
        scope.launch {
            while (true) {
                delay(30_000)
                links.values.forEach { if (it.up && it.waiting) hello(it) }
            }
        }
    }

    /** Opens and closes connections to match the linked cameras. */
    private fun update() {
        val cameras = store.cameras.associateBy { it.pubkey }
        links.values.filter { cameras[it.peer.pubkey]?.relay != it.peer.relay }.forEach {
            // The same camera at another address must not think that this phone has lost interest.
            if (it.peer.pubkey in cameras) {
                it.relay.close()
                links.remove(it.peer.pubkey)
            } else {
                leave(it)
            }
        }
        cameras.values.filter { it.pubkey !in links }.forEach { open(it) }
        report()
    }

    private fun open(peer: Peer) {
        lateinit var link: Link
        link = Link(
            peer,
            Relay(
                url = peer.relay,
                privateKey = privateKey,
                filter = Pairing.filter(Keys.publicKey(privateKey)),
                onConnected = { up ->
                    link.up = up
                    link.waiting = up
                    if (up) hello(link)
                    report()
                },
                onResult = { _, _, _ -> },
                longestWait = 60_000,
                client = Relay.patient,
            ) { receive(link, it) },
        )
        links[peer.pubkey] = link
        link.relay.open()
    }

    private fun leave(link: Link) {
        send(link, Pairing.NOTIFY_OFF, randomBytes(16).hex())
        link.relay.close()
        links.remove(link.peer.pubkey)
    }

    /** The camera answers, and then sends what this phone missed. */
    private fun hello(link: Link) {
        link.waiting = true
        send(link, Pairing.NOTIFY_ON, randomBytes(16).hex())
    }

    private fun send(link: Link, type: String, nonce: String) =
        link.relay.publish(Pairing.seal(privateKey, link.peer.pubkey.unhex(), Message(type, nonce, Build.MODEL)))

    private fun receive(link: Link, event: Event) {
        if (event.pubkey != link.peer.pubkey) return
        val message = Pairing.open(event, privateKey) ?: return
        when (message.type) {
            Pairing.NOTIFY_OK -> {
                link.waiting = false
                report()
            }
            Pairing.NOTIFY_TEST -> if (message.nonce == testing) {
                stayAwake()
                testing = ""
                _test.value = NoticeTest.ARRIVED
                show(link.peer.pubkey, TEST_ID, getString(R.string.notify_test_title, message.name), getString(R.string.notify_test_text), System.currentTimeMillis())
            }
            Pairing.MOTION -> {
                stayAwake()
                send(link, Pairing.MOTION_SEEN, message.nonce)
                if (message.nonce == link.lastSeen) return
                link.lastSeen = message.nonce
                moved(link.peer.pubkey, message.name, message.data.toLongOrNull() ?: System.currentTimeMillis())
            }
        }
    }

    /**
     * Every quarter of an hour, also asleep: a connection may be broken without anybody noticing,
     * and the waits between attempts do not count while the phone sleeps.
     */
    private fun tick() {
        stayAwake()
        nextTick()
        links.values.toList().forEach {
            when {
                !it.up -> it.relay.hurry()
                // No answer since the last time: begin again, in case the connection is the problem.
                it.waiting -> it.relay.restart()
                else -> hello(it)
            }
        }
    }

    private fun nextTick() = alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + TICK_EVERY, ticking)

    private fun stayAwake() = wake.acquire(10_000)

    private fun report() {
        _connected.value = links.values.filter { it.up && !it.waiting }.map { it.peer.pubkey }.toSet()
    }

    private var testing = ""

    /** Goes to the cameras and back, as a real one. The first answer is enough. */
    private fun tryIt() {
        val nonce = randomBytes(16).hex()
        testing = nonce
        _test.value = NoticeTest.WAITING
        links.values.filter { it.up }.forEach { send(it, Pairing.NOTIFY_TEST, nonce) }
        scope.launch {
            delay(TEST_WAIT + 15_000)
            if (testing == nonce) {
                testing = ""
                _test.value = NoticeTest.FAILED
            }
        }
    }

    private fun moved(camera: String, name: String, at: Long) =
        show(camera, MOTION_ID, getString(R.string.motion_in, name), Dates.shortDay(this, at) + " · " + Dates.time(this, at), at)

    private fun show(camera: String, id: Int, title: String, text: String, at: Long) {
        channel(MOTION_CHANNEL, R.string.motion, NotificationManager.IMPORTANCE_HIGH)
        val open = Intent(this, MainActivity::class.java).putExtra(MainActivity.CAMERA, camera)
        val notification = NotificationCompat.Builder(this, MOTION_CHANNEL)
            .setSmallIcon(R.drawable.ic_viewer)
            .setContentTitle(title)
            .setContentText(text)
            .setWhen(at)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(
                PendingIntent.getActivity(this, camera.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            )
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(camera, id, notification)
    }

    /** Android asks for it while the app listens. */
    private fun running(): Notification {
        channel(RUNNING_CHANNEL, R.string.notify_listening, NotificationManager.IMPORTANCE_LOW)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, RUNNING_CHANNEL)
            .setSmallIcon(R.drawable.ic_viewer)
            .setContentTitle(getString(R.string.notify_listening))
            .setContentIntent(open)
            .setShowWhen(false)
            .setOngoing(true)
            .build()
    }

    private fun channel(id: String, name: Int, importance: Int) = getSystemService(NotificationManager::class.java)
        .createNotificationChannel(NotificationChannel(id, getString(name), importance))

    override fun onDestroy() {
        // Turned off, and not closed by Android: the cameras stop writing.
        val off = !wanted(store)
        links.values.toList().forEach { if (off) leave(it) else it.relay.close() }
        if (begun) {
            unregisterReceiver(ticks)
            getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(network)
            alarms.cancel(ticking)
        }
        scope.cancel()
        if (current === this) current = null
        _test.value = null
        _connected.value = emptySet()
        super.onDestroy()
    }

    companion object {
        // The camera's service uses the first ones.
        private const val RUNNING_ID = 11
        const val MOTION_ID = 12
        const val TEST_ID = 13

        /** How long the camera waits before answering a test. */
        const val TEST_WAIT = 5000L
        private var current: ViewerService? = null
        private val _test = MutableStateFlow<NoticeTest?>(null)
        val test = _test.asStateFlow()

        fun tryIt() {
            current?.tryIt()
        }

        private const val RUNNING_CHANNEL = "viewer"
        private const val MOTION_CHANNEL = "motion"
        private const val TICK = "io.github.oluengo.mimamori.TICK"
        private const val TICK_EVERY = 15 * 60_000L

        private val _connected = MutableStateFlow(emptySet<String>())

        /** Cameras that know this phone is listening. */
        val connected = _connected.asStateFlow()

        private fun wanted(store: Store) = store.mode == Mode.VIEWER && store.notify && store.cameras.isNotEmpty()

        /** Starts, updates or stops it, after any change in the settings or the cameras. */
        fun update(context: Context) {
            val intent = Intent(context, ViewerService::class.java)
            if (!wanted(Store(context))) {
                context.stopService(intent)
                return
            }
            runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure { Log.w("Mimamori", "Cannot listen to the cameras", it) }
        }
    }
}

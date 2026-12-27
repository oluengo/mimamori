package io.github.oluengo.mimamori.tor

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.ConnectivityManager
import android.net.Network
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.annotation.StringRes
import androidx.annotation.VisibleForTesting
import io.github.oluengo.mimamori.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.freehaven.tor.control.TorControlConnection
import okhttp3.Dns
import okhttp3.OkHttpClient
import org.torproject.jni.TorService
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/**
 * Tor inside the app, only while something needs it. It is started once and then put to sleep and
 * woken up, because it does not like to start twice in the same process. Main thread.
 */
object Tor {
    /** Something Tor, or a connection through it, has done. */
    data class Step(val at: Long, @StringRes val text: Int, val detail: String, val bad: Boolean)

    lateinit var app: Context

    /** By number: by name it would be the IPv6 one, where nobody listens. */
    private val here = InetAddress.getByName("127.0.0.1")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val users = mutableSetOf<Any>()
    private var service: TorService? = null
    private var bound = false
    private var starting: Job? = null
    private var sleeping: Job? = null
    private var asleep = false
    private var network: Network? = null

    /** One change to its network at a time, in order. */
    private val turn = Mutex()

    /** Where it listens for this app. It is another one each time its network is turned on. */
    @Volatile var port = 0
        private set

    @VisibleForTesting var restAfter = 60_000L

    private val _ready = MutableStateFlow(false)

    /** Connected to the Tor network. */
    val ready = _ready.asStateFlow()

    private val _percent = MutableStateFlow(0)

    /** How far it is from being ready. */
    val percent = _percent.asStateFlow()

    private val _steps = MutableStateFlow(emptyList<Step>())

    /** The latest ones, to show them. Only in memory, and without addresses or keys. */
    val steps = _steps.asStateFlow()

    /** From any thread. The same thing again takes the place of the last one. */
    fun note(@StringRes text: Int, detail: String = "", bad: Boolean = false) = _steps.update { before ->
        val kept = if (before.lastOrNull()?.text == text) before.dropLast(1) else before
        kept.takeLast(30) + Step(System.currentTimeMillis(), text, detail, bad)
    }

    /** For the device tests: .onion addresses are this same phone, without Tor. */
    @VisibleForTesting var pretend = false

    fun isOnion(url: String) = url.substringAfter("://").substringBefore('/').substringBefore(':').endsWith(".onion")

    /** Until [leave] is called with the same value. */
    fun use(who: Any) {
        if (!users.add(who)) return
        sleeping?.cancel()
        sleeping = null
        if (pretend) {
            _percent.value = 100
            _ready.value = true
            note(R.string.tor_on)
            return
        }
        if (!bound) {
            start()
        } else if (asleep) {
            asleep = false
            note(R.string.tor_wakes)
            _ready.value = false
            scope.launch { turnOn() }
        }
    }

    fun leave(who: Any) {
        if (!users.remove(who) || users.isNotEmpty()) return
        if (pretend) {
            _ready.value = false
            return
        }
        // Going from one screen to another should not make it begin again.
        sleeping = scope.launch {
            delay(restAfter)
            if (_ready.value) {
                asleep = true
                _ready.value = false
                turn.withLock { if (asleep) control { it.setConf("DisableNetwork", "1") } }
            }
        }
    }

    /** Only ready again once it is known where it listens: the port from before is closed. */
    private suspend fun turnOn(offFirst: Boolean = false) = turn.withLock {
        if (asleep) return@withLock
        _ready.value = false
        control {
            if (offFirst) it.setConf("DisableNetwork", "1")
            it.setConf("DisableNetwork", "0")
        }
        var tries = 0
        while (!findPort()) {
            if (++tries == 50) note(R.string.tor_stuck, bad = true)
            delay(200)
        }
        if (asleep) return@withLock
        _ready.value = true
        note(R.string.tor_on)
    }

    private suspend fun findPort(): Boolean {
        val listeners = control { it.getInfo("net/listeners/socks") }.orEmpty()
        port = Regex("127\\.0\\.0\\.1:(\\d+)").find(listeners)?.groupValues?.get(1)?.toIntOrNull() ?: return false
        return true
    }

    /** Like [base], but through Tor. Only once it is ready. */
    fun over(base: OkHttpClient): OkHttpClient {
        val client = base.newBuilder().connectTimeout(60, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
        // The name must be resolved by Tor: with a SOCKS proxy it is passed as it is.
        if (pretend) client.dns(object : Dns { override fun lookup(hostname: String) = listOf(here) })
        else client.proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress(here, port)))
        return client.build()
    }

    /** Runs on Tor's control connection; null if it cannot. */
    suspend fun <T> control(action: (TorControlConnection) -> T): T? = withContext(Dispatchers.IO) {
        runCatching { service?.torControlConnection?.let(action) }.onFailure { Log.w("Mimamori", "Tor", it) }.getOrNull()
    }

    private fun start() {
        bound = true
        // Not the usual port: Orbot or another app may have it.
        TorService.getTorrc(app).writeText("SocksPort auto\nHTTPTunnelPort 0\nAvoidDiskWrites 1\n")
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                service = (binder as TorService.LocalBinder).service
            }

            override fun onServiceDisconnected(name: ComponentName) {
                service = null
            }
        }
        app.bindService(Intent(app, TorService::class.java), connection, Context.BIND_AUTO_CREATE)
        starting = scope.launch {
            note(R.string.tor_starts)
            var movedAt = SystemClock.elapsedRealtime()
            while (true) {
                val phase = control { it.getInfo("status/bootstrap-phase") }.orEmpty()
                val percent = phase.substringAfter("PROGRESS=", "").takeWhile(Char::isDigit).toIntOrNull() ?: 0
                if (percent != _percent.value) {
                    movedAt = SystemClock.elapsedRealtime()
                    _percent.value = percent
                    if (percent < 100) note(phaseText(percent), "$percent\u00A0%")
                }
                if (percent == 100 && findPort()) break
                if (SystemClock.elapsedRealtime() - movedAt > 40_000) {
                    movedAt = SystemClock.elapsedRealtime()
                    note(R.string.tor_stuck, phase.substringAfter("REASON=", "").substringBefore(' '), bad = true)
                }
                delay(400)
            }
            _ready.value = true
            note(R.string.tor_on)
            watchNetwork()
        }
    }

    private fun phaseText(percent: Int) = when {
        percent < 14 -> R.string.tor_looking
        percent < 30 -> R.string.tor_entering
        percent < 75 -> R.string.tor_map
        else -> R.string.tor_path
    }

    /** From wifi to mobile data, for example: its connections would take long to notice. */
    private fun watchNetwork() {
        app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scope.launch {
                    val changed = this@Tor.network != null && this@Tor.network != network
                    this@Tor.network = network
                    if (changed && !asleep) {
                        note(R.string.tor_network)
                        turnOn(offFirst = true)
                    }
                }
            }
        })
    }
}

package io.github.oluengo.mimamori.tor

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.ConnectivityManager
import android.net.Network
import android.os.IBinder
import android.util.Log
import androidx.annotation.VisibleForTesting
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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

    private val _ready = MutableStateFlow(false)

    /** Connected to the Tor network. */
    val ready = _ready.asStateFlow()

    /** For the device tests: .onion addresses are this same phone, without Tor. */
    @VisibleForTesting var pretend = false

    fun isOnion(url: String) = url.substringAfter("://").substringBefore('/').substringBefore(':').endsWith(".onion")

    /** Until [leave] is called with the same value. */
    fun use(who: Any) {
        if (!users.add(who)) return
        sleeping?.cancel()
        sleeping = null
        if (pretend) {
            _ready.value = true
            return
        }
        if (!bound) {
            start()
        } else if (asleep) {
            asleep = false
            scope.launch { control { it.setConf("DisableNetwork", "0") } }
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
            delay(60_000)
            if (_ready.value) {
                asleep = true
                control { it.setConf("DisableNetwork", "1") }
            }
        }
    }

    /** Like [base], but through Tor. Only once it is ready. */
    fun over(base: OkHttpClient): OkHttpClient {
        val client = base.newBuilder().connectTimeout(60, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
        // The name must be resolved by Tor: with a SOCKS proxy it is passed as it is.
        if (pretend) client.dns(object : Dns { override fun lookup(hostname: String) = listOf(here) })
        else client.proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress(here, TorService.socksPort)))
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
            while (true) {
                val phase = control { it.getInfo("status/bootstrap-phase") }.orEmpty()
                if ("PROGRESS=100" in phase && TorService.socksPort > 0) break
                delay(500)
            }
            _ready.value = true
            watchNetwork()
        }
    }

    /** From wifi to mobile data, for example: its connections would take long to notice. */
    private fun watchNetwork() {
        app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scope.launch {
                    val changed = this@Tor.network != null && this@Tor.network != network
                    this@Tor.network = network
                    if (changed && !asleep) control {
                        it.setConf("DisableNetwork", "1")
                        it.setConf("DisableNetwork", "0")
                    }
                }
            }
        })
    }
}

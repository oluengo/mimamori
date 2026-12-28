package io.github.oluengo.mimamori.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import io.github.oluengo.mimamori.BuildConfig
import io.github.oluengo.mimamori.Store
import io.github.oluengo.mimamori.nostr.hex
import io.github.oluengo.mimamori.nostr.sha256
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** [sha256] is that of the APK, if GitHub says it. */
data class Release(val version: String, val url: String, val sha256: String? = null)

/** Why it could not be installed. */
enum class UpdateProblem { OFFLINE, ANOTHER_KEY, ANOTHER_FILE, OTHER }

data class UpdateState(
    val available: Release? = null,
    /** Percentage, while downloading or installing. */
    val progress: Int? = null,
    val problem: UpdateProblem? = null,
    /** Android's confirmation, waiting for the user. */
    val confirm: Intent? = null,
)

/** Finds the newest version among the repository's releases, betas included, and installs it. */
object Updater {
    private const val RELEASES = "https://api.github.com/repos/oluengo/mimamori/releases?per_page=10"
    private const val DAY = 24 * 60 * 60_000L

    /** For the device tests. */
    @VisibleForTesting var address = RELEASES

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val client by lazy { OkHttpClient() }
    private val _state = MutableStateFlow(UpdateState())
    val state = _state.asStateFlow()

    /** Asks GitHub, once a day at most, and only if it is turned on. */
    suspend fun check(context: Context) {
        val store = Store(context)
        if (!store.autoUpdate) return
        if (System.currentTimeMillis() - store.updateCheckedAt !in 0 until DAY) look(store)
        // Already found today, maybe before the app was closed.
        else if (_state.value.available == null) store.updateFound?.takeIf { isNewer(it.version) }?.let { found -> _state.update { it.copy(available = found) } }
    }

    /** By hand, even if it is turned off. False if GitHub could not be asked. */
    suspend fun checkNow(context: Context): Boolean = look(Store(context))

    private suspend fun look(store: Store): Boolean {
        // Test builds have another signature and could never be updated from the releases.
        if (BuildConfig.DEBUG && address == RELEASES || _state.value.progress != null) return true
        return try {
            val text = withContext(Dispatchers.IO) {
                client.newCall(Request.Builder().url(address).header("Accept", "application/vnd.github+json").build()).execute().use {
                    if (!it.isSuccessful) throw IOException("GitHub answered ${it.code}")
                    it.body!!.string()
                }
            }
            val found = newest(text, BuildConfig.VERSION_NAME)
            store.updateCheckedAt = System.currentTimeMillis()
            store.updateFound = found
            _state.update { it.copy(available = found, problem = null) }
            true
        } catch (e: Exception) {
            Log.w("Mimamori", "Cannot look for updates", e)
            false
        }
    }

    fun turnedOff(store: Store) {
        store.updateFound = null
        if (_state.value.progress == null) _state.value = UpdateState()
    }

    fun notes(version: String) = "https://github.com/oluengo/mimamori/releases/tag/v$version"

    private fun isNewer(version: String) = compare(version, BuildConfig.VERSION_NAME) > 0

    /** Whether Android lets this app install its own updates. */
    fun canInstall(context: Context) = context.packageManager.canRequestPackageInstalls()

    /** From Android 12, an app may update itself without asking each time. */
    fun canInstallAlone(context: Context) = Build.VERSION.SDK_INT >= 31 && canInstall(context)

    fun install(context: Context) {
        val release = _state.value.available ?: return
        if (_state.value.progress != null) return
        _state.update { it.copy(progress = 0, problem = null, confirm = null) }
        val app = context.applicationContext
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val file = download(app, release)
                    verify(app, file, release)
                    commit(app, file)
                }
            } catch (e: Exception) {
                Log.w("Mimamori", "Cannot update", e)
                finished(
                    when (e) {
                        is SecurityException -> UpdateProblem.ANOTHER_KEY
                        is Offline -> UpdateProblem.OFFLINE
                        is AnotherFile -> UpdateProblem.ANOTHER_FILE
                        else -> UpdateProblem.OTHER
                    },
                )
            }
        }
    }

    /** The network failed, and not GitHub or the file. */
    private class Offline(cause: IOException) : IOException(cause)

    private class AnotherFile : IOException("not the file that GitHub published")

    internal fun ask(intent: Intent) = _state.update { it.copy(confirm = intent) }

    fun asked() = _state.update { it.copy(confirm = null) }

    internal fun finished(problem: UpdateProblem?) = _state.update { it.copy(progress = null, confirm = null, problem = problem) }

    private fun download(context: Context, release: Release): File {
        val folder = File(context.cacheDir, "updates").apply {
            deleteRecursively()
            mkdirs()
        }
        val file = File(folder, "mimamori.apk")
        val answer = try { client.newCall(Request.Builder().url(release.url).build()).execute() } catch (e: IOException) { throw Offline(e) }
        answer.use { response ->
            if (!response.isSuccessful) throw IOException("download answered ${response.code}")
            val body = response.body!!
            val size = body.contentLength()
            file.outputStream().use { out ->
                val input = body.byteStream()
                val piece = ByteArray(64 * 1024)
                var received = 0L
                while (true) {
                    val length = try { input.read(piece) } catch (e: IOException) { throw Offline(e) }
                    if (length < 0) break
                    out.write(piece, 0, length)
                    received += length
                    if (size > 0) _state.update { it.copy(progress = (received * 100 / size).toInt()) }
                }
                if (size >= 0 && received != size) throw Offline(IOException("incomplete download"))
            }
        }
        return file
    }

    /** Android checks the signature again when installing; this fails earlier and more clearly. */
    private fun verify(context: Context, file: File, release: Release) {
        if (!sameDigest(file, release.sha256)) throw AnotherFile()
        val update = info(context, file) ?: throw IOException("not an app")
        val own = info(context, null)!!
        if (update.packageName != context.packageName) throw SecurityException("another app: ${update.packageName}")
        if (PackageInfoCompat.getLongVersionCode(update) <= PackageInfoCompat.getLongVersionCode(own)) throw IOException("not newer")
        if (signers(update).isEmpty() || signers(update) != signers(own)) throw SecurityException("signed with another key")
    }

    /** True too if GitHub did not say it. */
    fun sameDigest(file: File, sha256: String?): Boolean {
        if (sha256 == null) return true
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val piece = ByteArray(64 * 1024)
            while (true) {
                val length = input.read(piece)
                if (length < 0) break
                digest.update(piece, 0, length)
            }
        }
        return digest.digest().hex() == sha256
    }

    /** Of a file, or of this app. The old signatures too: Android 9 and 10 leave the new ones of a file empty. */
    @Suppress("DEPRECATION")
    private fun info(context: Context, file: File?): PackageInfo? {
        val packages = context.packageManager
        val flags = PackageManager.GET_SIGNATURES or if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else 0
        return if (file == null) packages.getPackageInfo(context.packageName, flags) else packages.getPackageArchiveInfo(file.path, flags)
    }

    @VisibleForTesting fun signersOf(context: Context, file: File?) = info(context, file)?.let(::signers).orEmpty()

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> {
        val signatures = (if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else null)?.takeIf { it.isNotEmpty() } ?: info.signatures
        return signatures.orEmpty().map { sha256(it.toByteArray()).hex() }.toSet()
    }

    private fun commit(context: Context, file: File) {
        val installer = context.packageManager.packageInstaller
        val parameters = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        parameters.setAppPackageName(context.packageName)
        if (Build.VERSION.SDK_INT >= 31) parameters.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = installer.createSession(parameters)
        installer.openSession(id).use { session ->
            session.openWrite("mimamori", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val answer = Intent(context, UpdateReceiver::class.java)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            session.commit(PendingIntent.getBroadcast(context, id, answer, flags).intentSender)
        }
    }

    /** The highest version above [current] with an APK, in GitHub's list of releases. */
    fun newest(json: String, current: String): Release? = Json.parseToJsonElement(json).jsonArray.mapNotNull { element ->
        val release = element.jsonObject
        val version = release.getValue("tag_name").jsonPrimitive.content.removePrefix("v")
        fun address(asset: JsonObject) = asset.getValue("browser_download_url").jsonPrimitive.content
        val asset = release["assets"]?.jsonArray?.map { it.jsonObject }
            ?.firstOrNull { address(it).startsWith("https://github.com/oluengo/mimamori/") && address(it).endsWith("/mimamori-$version.apk") }
        val isDraft = release["draft"]?.jsonPrimitive?.content == "true"
        if (asset == null || isDraft || number(version) == null) null else Release(version, address(asset), digest(asset))
    }.filter { compare(it.version, current) > 0 }.maxWithOrNull { a, b -> compare(a.version, b.version) }

    private fun digest(asset: JsonObject): String? = (asset["digest"] as? JsonPrimitive)?.content?.lowercase()
        ?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.takeIf { Regex("[0-9a-f]{64}").matches(it) }

    private fun number(version: String): List<Int>? = version.split(".").map { it.toIntOrNull() ?: return null }

    private fun compare(a: String, b: String): Int {
        val left = number(a) ?: return -1
        val right = number(b) ?: return 1
        for (i in 0 until maxOf(left.size, right.size)) {
            val difference = left.getOrElse(i) { 0 }.compareTo(right.getOrElse(i) { 0 })
            if (difference != 0) return difference
        }
        return 0
    }
}

/** Android's answers while it installs an update. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION ->
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)?.let(Updater::ask) ?: Updater.finished(UpdateProblem.OTHER)
            PackageInstaller.STATUS_SUCCESS -> Updater.finished(null)
            else -> {
                Log.w("Mimamori", "Update refused: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                Updater.finished(UpdateProblem.OTHER)
            }
        }
    }
}

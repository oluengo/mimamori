package io.github.oluengo.mimamori.live

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Base64
import io.github.oluengo.mimamori.PairRequest
import io.github.oluengo.mimamori.Peer
import io.github.oluengo.mimamori.Permission
import io.github.oluengo.mimamori.account.CameraInfo
import io.github.oluengo.mimamori.account.People
import io.github.oluengo.mimamori.clips.Box
import io.github.oluengo.mimamori.clips.Clip
import io.github.oluengo.mimamori.clips.Recording
import io.github.oluengo.mimamori.tor.OnionLive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/** What the camera says about itself. */
data class CameraStatus(
    val name: String,
    val armed: Boolean,
    val byHand: Boolean,
    val recording: Recording,
    /** On this phone's [SystemClock.elapsedRealtime]. */
    val recordingSince: Long,
    val lines: Int,
    val sensitivity: Int,
    val ignoredZone: Long,
    /** What this viewer may do. */
    val can: Set<Permission>,
    val hasTorch: Boolean,
    val torch: Boolean,
    val night: Night,
    /** It is using its night exposure right now. */
    val nightNow: Boolean,
    /** How much light there is, in numbers. */
    val light: String,
    /** Account that gets the alerts of this viewer, or empty; null if the camera is too old. */
    val alerts: String?,
    /** Whether browsers can reach it; null if the camera is too old. */
    val web: Boolean?,
    /** The camera wants this viewer to come through [address] from now on; 0 if not. */
    val move: Long,
    val address: String,
    /** This viewer decides everything, people included. */
    val master: Boolean,
    val clips: Int,
    val bytes: Long,
    /** Bytes left in the camera's phone, if too few. */
    val lowSpace: Long?,
    /** Recordings the gallery has not taken yet. */
    val waiting: Int,
    val battery: Int,
    val charging: Boolean,
    val temperature: Float,
) {
    companion object {
        fun parse(json: JsonObject): CameraStatus {
            fun value(key: String) = json.getValue(key).jsonPrimitive.content
            return CameraStatus(
                name = value("name"),
                armed = value("armed").toBoolean(),
                byHand = value("hand").toBoolean(),
                recording = Recording.valueOf(value("rec")),
                recordingSince = SystemClock.elapsedRealtime() - value("recMs").toLong(),
                lines = value("lines").toInt(),
                sensitivity = value("sens").toInt(),
                ignoredZone = value("zone").toULong(16).toLong(),
                // Older cameras do not say.
                can = json["can"]?.let { can -> Permission.parse(can.jsonPrimitive.content) } ?: setOf(Permission.FULL),
                hasTorch = json["hasTorch"]?.jsonPrimitive?.content == "true",
                torch = json["torch"]?.jsonPrimitive?.content == "true",
                night = Night.entries.find { it.name == json["night"]?.jsonPrimitive?.content } ?: Night.OFF,
                nightNow = json["nightNow"]?.jsonPrimitive?.content == "true",
                light = json["light"]?.jsonPrimitive?.content.orEmpty(),
                alerts = json["alerts"]?.jsonPrimitive?.content,
                web = json["web"]?.jsonPrimitive?.content?.toBoolean(),
                move = json["move"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0,
                address = json["address"]?.jsonPrimitive?.content.orEmpty(),
                master = json["master"]?.jsonPrimitive?.content == "true",
                clips = value("clips").toInt(),
                bytes = value("bytes").toLong(),
                lowSpace = json["low"]?.jsonPrimitive?.content?.toLongOrNull()?.takeIf { it >= 0 },
                waiting = json["waiting"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
                battery = value("battery").toInt(),
                charging = value("charging").toBoolean(),
                temperature = value("temp").toFloat(),
            )
        }
    }
}

/** A clip on its way here; [file] once it is complete. */
data class Download(
    val clip: Clip,
    val received: Long = 0,
    val file: File? = null,
    val failed: Boolean = false,
    /** To play it, and not one of many to save. */
    val shown: Boolean = true,
)

/** Adding somebody to the camera from here. */
data class RemoteLinking(val tor: Boolean, val qr: String?, val blocked: Boolean, val request: PairRequest?)

data class RemoteState(
    val connected: Boolean = false,
    val status: CameraStatus? = null,
    val motion: Box? = null,
    val clips: List<Clip>? = null,
    /** Only with full control. */
    val people: List<Peer>? = null,
    /** Only for the master, while it adds somebody. */
    val linking: RemoteLinking? = null,
    /** Whether the test alert went out. */
    val alertSent: Boolean? = null,
    /** Message relays of the account that did not take it. */
    val alertRefused: String = "",
    val pictures: Map<String, Bitmap> = emptyMap(),
    val download: Download? = null,
)

/** Viewer side of the controls. Main thread. */
class RemoteCamera(app: Application) {
    private val cache = File(app.cacheDir, "clips")
    private var folder = cache
    private val writer = Executors.newSingleThreadExecutor()
    private var channel: ControlChannel? = null
    private val asked = mutableSetOf<String>()

    // Only on the writer thread, except the number.
    @Volatile private var number = 0
    private var output: OutputStream? = null
    private var received = 0L
    private var reportedAt = 0L

    /** When it last said something, on [SystemClock.elapsedRealtime]; 0 if not in this connection. */
    var heardAt = 0L
        private set
    private var video = true

    private val _state = MutableStateFlow(RemoteState())
    val state = _state.asStateFlow()

    /** Short name of the camera. */
    val id: String get() = folder.name

    /** Each camera keeps its watched clips apart. */
    fun use(camera: String) {
        folder = File(cache, camera.take(16)).apply { mkdirs() }
    }

    fun alerts(account: String) {
        _state.update { it.copy(alertSent = null) }
        order("alerts", "to" to JsonPrimitive(account))
    }

    fun testAlert() {
        _state.update { it.copy(alertSent = null) }
        order("alert_test")
    }

    /** Gives this camera the settings and people of another one. The people have to be accepted there. */
    fun copyFrom(info: CameraInfo) {
        info.settings.forEach { (key, value) -> set(key, value) }
        if (info.people.isNotEmpty()) order("people", "list" to People.toJson(info.people))
    }

    /** Only for the master. With [tor] null, as last time. */
    fun link(on: Boolean, tor: Boolean? = null) {
        val values = listOfNotNull("on" to JsonPrimitive(on), tor?.let { "tor" to JsonPrimitive(it) })
        order("link", *values.toTypedArray())
        if (!on) _state.update { it.copy(linking = null) }
    }

    fun answer(request: PairRequest, permissions: Set<Permission>?) = order(
        "link_answer",
        "pubkey" to JsonPrimitive(request.pubkey),
        "nonce" to JsonPrimitive(request.nonce),
        "ok" to JsonPrimitive(permissions != null),
        "can" to JsonPrimitive(Permission.text(permissions.orEmpty())),
    )

    fun change(person: Peer) = order("person", *(People.toJson(listOf(person)).single().jsonObject.toList().toTypedArray()))

    fun remove(person: Peer) = order("person_del", "pubkey" to JsonPrimitive(person.pubkey))

    fun video(on: Boolean) {
        video = on
        order("video", "on" to JsonPrimitive(on))
    }

    fun attach(channel: org.webrtc.DataChannel) {
        this.channel?.close()
        this.channel = DataControl(channel, onOpen = { WebRtc.onMain(::opened) }, onText = { WebRtc.onMain { receive(it) } }, onBytes = ::receivePiece)
    }

    /** Through Tor; the camera has already let this phone in. */
    fun attach(live: OnionLive) {
        channel = live
        live.onText = ::receive
        live.onBytes = ::receivePiece
        opened()
    }

    private fun opened() {
        _state.update { it.copy(connected = true) }
        if (!video) video(false)
    }

    fun detach() {
        channel?.close()
        channel = null
        heardAt = 0
        asked.clear()
        val lost = _state.value.download?.takeIf { it.file == null }
        if (lost != null) abandon()
        _state.update { it.copy(connected = false, motion = null, linking = null, download = if (lost != null) lost.copy(failed = true) else it.download) }
    }

    fun set(key: String, value: Any) {
        val json = when (value) {
            is Boolean -> JsonPrimitive(value)
            is Number -> JsonPrimitive(value)
            else -> JsonPrimitive(value.toString())
        }
        order("set", key to json)
    }

    fun record(on: Boolean) = order("rec", "on" to JsonPrimitive(on))

    fun torch(on: Boolean) = order("torch", "on" to JsonPrimitive(on))

    fun delete(clips: List<Clip>) {
        close()
        // One alone, as older cameras understand it.
        if (clips.size == 1) order("del", "id" to JsonPrimitive(clips.single().id))
        else order("del", "ids" to JsonArray(clips.map { JsonPrimitive(it.id) }))
    }

    /** Brings a clip without showing it. Null if it could not be; it waits a little if the connection is lost. */
    suspend fun fetch(clip: Clip): File? {
        try {
            repeat(2) {
                withTimeoutOrNull(30_000) { state.first { it.connected } } ?: return null
                open(clip, shown = false)
                val end = state.map { it.download }.first { it == null || it.clip.id != clip.id || it.file != null || it.failed }
                if (end != null && end.clip.id == clip.id && end.file != null) return end.file
            }
            return null
        } finally {
            close()
        }
    }

    /** Asks for the thumbnail once. */
    fun picture(id: String) {
        if (id !in _state.value.pictures && asked.add(id)) order("thumb", "id" to JsonPrimitive(id))
    }

    fun open(clip: Clip, shown: Boolean = true) {
        val file = File(folder, "${clip.id}.mp4")
        if (file.length() == clip.size) {
            _state.update { it.copy(download = Download(clip, clip.size, file, shown = shown)) }
            return
        }
        // Keep only a few watched clips here; they stay on the camera.
        folder.listFiles()?.sortedByDescending { it.lastModified() }?.drop(10)?.forEach { it.delete() }
        val part = File(folder, "part")
        val current = ++number
        writer.execute {
            output?.close()
            output = part.outputStream()
            received = 0
        }
        _state.update { it.copy(download = Download(clip, shown = shown)) }
        order("get", "id" to JsonPrimitive(clip.id), "n" to JsonPrimitive(current))
    }

    fun close() {
        if (_state.value.download?.file == null) {
            order("stop")
            abandon()
        }
        _state.update { it.copy(download = null) }
    }

    private fun abandon() {
        number++
        writer.execute {
            output?.close()
            output = null
        }
    }

    private fun receivePiece(data: ByteArray) {
        val from = ByteBuffer.wrap(data).int
        writer.execute {
            val out = output
            if (from != number || out == null) return@execute
            out.write(data, 4, data.size - 4)
            received += data.size - 4
            val clip = _state.value.download?.clip ?: return@execute
            val now = SystemClock.elapsedRealtime()
            val complete = received >= clip.size
            if (!complete && now - reportedAt < 100) return@execute
            reportedAt = now
            var file: File? = null
            if (complete) {
                out.close()
                output = null
                file = File(folder, "${clip.id}.mp4").also { File(folder, "part").renameTo(it) }
            }
            _state.update { if (it.download?.clip?.id == clip.id) it.copy(download = it.download?.copy(received = received, file = file)) else it }
        }
    }

    private fun order(type: String, vararg values: Pair<String, JsonElement>) {
        channel?.send(JsonObject(mapOf("t" to JsonPrimitive(type)) + values).toString())
    }

    private fun receive(text: String) {
        heardAt = SystemClock.elapsedRealtime()
        runCatching {
            val json = Json.parseToJsonElement(text).jsonObject
            fun value(key: String) = json.getValue(key).jsonPrimitive.content
            when (value("t")) {
                "status" -> _state.update {
                    it.copy(status = CameraStatus.parse(json))
                }
                "link" -> {
                    fun text(key: String) = json[key]?.jsonPrimitive?.content.orEmpty()
                    val request = if (text("nonce").isEmpty()) null else PairRequest(text("pubkey"), text("nonce"), text("name"), text("code"))
                    val linking = if (text("open") != "true") null else RemoteLinking(text("tor") == "true", text("qr").ifEmpty { null }, text("blocked") == "true", request)
                    _state.update { it.copy(linking = linking) }
                }
                "people" -> _state.update { it.copy(people = People.parse(json["list"])) }
                "alert" -> _state.update { it.copy(alertSent = json["sent"]?.jsonPrimitive?.content == "true", alertRefused = json["refused"]?.jsonPrimitive?.content.orEmpty()) }
                "motion" -> {
                    val sides = (json["box"] as? JsonArray)?.map { it.jsonPrimitive.float }
                    _state.update { it.copy(motion = sides?.let { s -> Box(s[0], s[1], s[2], s[3]) }) }
                }
                "clips" -> _state.update { it.copy(clips = json.getValue("list").jsonArray.map { clip -> Clip.fromJson(clip.jsonObject) }) }
                "thumb" -> {
                    val data = Base64.decode(value("jpg"), Base64.DEFAULT)
                    val picture = BitmapFactory.decodeByteArray(data, 0, data.size)
                    if (picture != null) _state.update { it.copy(pictures = it.pictures + (value("id") to picture)) }
                }
                "gone" -> if (value("n").toInt() == number) {
                    abandon()
                    _state.update { it.copy(download = it.download?.copy(failed = true)) }
                }
            }
        }.onFailure { android.util.Log.w("Mimamori", "Bad message from the camera", it) }
    }

    fun release() {
        detach()
        writer.shutdown()
    }
}

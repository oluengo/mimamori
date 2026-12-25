package io.github.oluengo.mimamori.live

import android.content.Context
import android.os.SystemClock
import android.text.format.DateUtils
import android.util.Base64
import android.util.Log
import io.github.oluengo.mimamori.CITRINE_PORT
import io.github.oluengo.mimamori.Mode
import io.github.oluengo.mimamori.Peer
import io.github.oluengo.mimamori.Permission
import io.github.oluengo.mimamori.PhoneState
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.Store
import io.github.oluengo.mimamori.Tailscale
import io.github.oluengo.mimamori.account.Alerts
import io.github.oluengo.mimamori.account.People
import io.github.oluengo.mimamori.allows
import io.github.oluengo.mimamori.clips.Box
import io.github.oluengo.mimamori.clips.ClipStore
import io.github.oluengo.mimamori.clips.Recorder
import io.github.oluengo.mimamori.clips.Recording
import io.github.oluengo.mimamori.nostr.Nip19
import io.github.oluengo.mimamori.tor.Onion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.webrtc.EglBase
import java.nio.ByteBuffer

/** Camera side of the controls: keeps watch, records and does what approved viewers ask. Main thread. */
class CameraControl(
    private val context: Context,
    private val store: Store,
    egl: EglBase.Context,
    private val scope: CoroutineScope,
    /** The camera has to stay open even if nobody watches, and in how many lines. */
    private val onNeed: (open: Boolean, lines: Int) -> Unit,
    /** Whether a viewer needs the video now, or only the controls. */
    private val onVideo: (viewer: String, on: Boolean) -> Unit,
    private val onLight: (torch: Boolean, night: Night) -> Unit,
    private val onChange: () -> Unit,
    /** Something moves while keeping watch. It may come very often. */
    private val onMovement: () -> Unit,
) {
    private val clips = ClipStore(context)
    private val channels = mutableMapOf<String, ControlChannel>()
    private val transfers = mutableMapOf<String, Job>()
    private var recordingSince = 0L
    private var motion: Box? = null
    private val hasTorch = PhoneCamera.hasTorch(context)
    private var torch = false
    private var nightNow = false
    private val alerts = Alerts(store.privateKey(Mode.CAMERA))
    private var alertedAt = 0L
    private var testedAt = 0L

    var recording = Recording.NONE
        private set
    var byHand = false
        private set

    /** Clips and their size, for the screens. */
    var clipCount = 0
        private set
    var clipBytes = 0L
        private set
    var lastMotion = 0L
        private set

    val recorder = Recorder(
        context, egl, clips,
        onRecording = { WebRtc.onMain { recordingChanged(it) } },
        onMotion = { WebRtc.onMain { motionChanged(it) } },
        onClip = { WebRtc.onMain(::clipsChanged) },
    )

    init {
        recorder.sensitivity = store.sensitivity
        recorder.ignored = store.ignoredZone
        recorder.arm(store.armed)
        onLight(false, store.night)
        countClips()
        scope.launch {
            while (isActive) {
                val before = clips.list().size
                launch(Dispatchers.IO) { clips.clean() }.join()
                if (clips.list().size != before) clipsChanged()
                delay(60 * 60_000L)
            }
        }
        need()
    }

    fun setArmed(on: Boolean) {
        store.armed = on
        recorder.arm(on)
        need()
        broadcast()
    }

    private fun setByHand(on: Boolean) {
        byHand = on
        recorder.recordByHand(on)
        need()
        broadcast()
    }

    /** The camera could not open or was closed by the phone. */
    fun release() {
        channels.keys.toList().forEach(::detach)
        recorder.release()
    }

    fun attach(viewer: String, channel: ControlChannel) {
        detach(viewer)
        channels[viewer] = channel
    }

    fun opened(viewer: String) {
        channels[viewer]?.send(status(viewer).toString())
        sendClipList(viewer)
        sendPeople(viewer)
    }

    fun detach(viewer: String) {
        transfers.remove(viewer)?.cancel()
        channels.remove(viewer)?.close()
        // Nobody left to turn it off.
        if (channels.isEmpty() && torch) setTorch(false)
    }

    /** Asked every time, so that a change counts at once. */
    private fun permissions(viewer: String) = store.viewers.find { it.pubkey == viewer }?.permissions.orEmpty()

    /** The viewers, or what they may do, have changed. */
    fun permissionsChanged() {
        onChange()
        transfers.keys.filter { !permissions(it).allows(Permission.CLIPS) }.forEach { transfers.remove(it)?.cancel() }
        broadcast()
        channels.keys.forEach {
            sendClipList(it)
            sendPeople(it)
        }
    }

    fun receive(viewer: String, text: String) {
        val order = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        fun text(key: String) = (order[key] as? JsonPrimitive)?.content.orEmpty()
        val can = permissions(viewer)
        val type = text("t")
        val needed = when (type) {
            // Each value has its own.
            "set", "stop", "video" -> null
            "torch" -> Permission.NIGHT
            "thumb", "get", "alerts", "alert_test" -> Permission.CLIPS
            else -> Permission.FULL
        }
        if (needed != null && !can.allows(needed)) return
        when (type) {
            "set" -> set(order, can)
            "torch" -> setTorch((order["on"] as? JsonPrimitive)?.booleanOrNull == true)
            "rec" -> setByHand((order["on"] as? JsonPrimitive)?.booleanOrNull == true)
            "thumb" -> clips.thumbnail(text("id"))?.let {
                val picture = Base64.encodeToString(it, Base64.NO_WRAP)
                channels[viewer]?.send(message("thumb", "id" to JsonPrimitive(text("id")), "jpg" to JsonPrimitive(picture)).toString())
            }
            "get" -> send(viewer, text("id"), (order["n"] as? JsonPrimitive)?.intOrNull ?: return)
            "alerts" -> setAlerts(viewer, text("to"))
            "alert_test" -> testAlert(viewer)
            "people" -> {
                val known = store.viewers.map { it.pubkey }.toSet()
                proposed = People.parse(order["list"]).filter { it.pubkey !in known }.distinctBy { it.pubkey }
                onChange()
            }
            "video" -> onVideo(viewer, (order["on"] as? JsonPrimitive)?.booleanOrNull != false)
            "stop" -> transfers.remove(viewer)?.cancel()
            "del" -> scope.launch {
                val ids = (order["ids"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: listOf(text("id"))
                launch(Dispatchers.IO) { ids.forEach(clips::delete) }.join()
                clipsChanged()
            }
        }
    }

    /** People a viewer asks to add. They only count once accepted on this phone. */
    var proposed = emptyList<Peer>()
        private set

    fun answerProposed(accept: Boolean) {
        if (accept) {
            val known = store.viewers.map { it.pubkey }.toSet()
            store.viewers += proposed.filter { it.pubkey !in known }
        }
        proposed = emptyList()
        onChange()
        permissionsChanged()
    }

    private fun setAlerts(viewer: String, account: String) {
        if (account.isNotEmpty() && Nip19.key(account) != account) return
        store.viewers = store.viewers.map { if (it.pubkey == viewer) it.copy(alerts = account) else it }
        broadcast()
    }

    private fun testAlert(viewer: String) {
        val account = store.viewers.find { it.pubkey == viewer }?.alerts.orEmpty()
        val now = SystemClock.elapsedRealtime()
        if (account.isEmpty() || now - testedAt < 5000) return
        testedAt = now
        scope.launch {
            val sent = alerts.send(account, context.getString(R.string.alert_test, store.cameraName), tries = 1)
            channels[viewer]?.send(message("alert", "sent" to JsonPrimitive(sent)).toString())
        }
    }

    /** One message every five minutes at most, however much moves. */
    private fun alert() {
        val now = SystemClock.elapsedRealtime()
        if (alertedAt != 0L && now - alertedAt < ALERT_EVERY) return
        val accounts = store.viewers.filter { it.alerts.isNotEmpty() && it.permissions.allows(Permission.CLIPS) }.map { it.alerts }.distinct()
        if (accounts.isEmpty()) return
        alertedAt = now
        val hour = DateUtils.formatDateTime(context, System.currentTimeMillis(), DateUtils.FORMAT_SHOW_TIME)
        val text = context.getString(R.string.alert_motion, store.cameraName, hour)
        accounts.forEach { account -> scope.launch { if (!alerts.send(account, text)) Log.w("Mimamori", "Alert not sent") } }
    }

    private fun set(order: JsonObject, can: Set<Permission>) {
        fun value(key: String): JsonPrimitive? {
            val needed = when (key) {
                "armed" -> Permission.WATCH
                "night" -> Permission.NIGHT
                else -> Permission.FULL
            }
            return (order[key] as? JsonPrimitive)?.takeIf { can.allows(needed) }
        }
        value("armed")?.booleanOrNull?.let { on ->
            store.armed = on
            recorder.arm(on)
        }
        value("lines")?.intOrNull?.takeIf { it in LINES }?.let { store.lines = it }
        value("sens")?.intOrNull?.let {
            store.sensitivity = it.coerceIn(1, 10)
            recorder.sensitivity = store.sensitivity
        }
        value("zone")?.content?.toULongOrNull(16)?.let {
            store.ignoredZone = it.toLong()
            recorder.ignored = store.ignoredZone
        }
        value("night")?.content?.let { name -> Night.entries.find { it.name == name } }?.let {
            store.night = it
            onLight(torch, it)
        }
        value("web")?.booleanOrNull?.let { store.web = it }
        value("name")?.content?.trim()?.take(40)?.takeIf { it.isNotEmpty() }?.let { store.cameraName = it }
        need()
        broadcast()
    }

    private fun setTorch(on: Boolean) {
        torch = on && hasTorch
        recorder.relearn()
        onLight(torch, store.night)
        broadcast()
    }

    fun nightChanged(on: Boolean) {
        if (on == nightNow) return
        nightNow = on
        recorder.relearn()
        broadcast()
    }

    private fun need() {
        onNeed(store.armed || byHand, store.lines)
        onChange()
    }

    private fun recordingChanged(now: Recording) {
        if (recording == Recording.NONE) recordingSince = System.currentTimeMillis()
        if (now == Recording.MOTION && recording != Recording.MOTION) {
            alert()
            onMovement()
        }
        recording = now
        onChange()
        broadcast()
    }

    private fun motionChanged(box: Box?) {
        motion = box
        // Also while it was already recording: a long movement is told again, as often as allowed.
        if (box != null && store.armed) onMovement()
        val value: JsonElement = box?.let { JsonArray(listOf(it.left, it.top, it.right, it.bottom).map(::JsonPrimitive)) } ?: JsonNull
        channels.values.forEach { it.send(message("motion", "box" to value).toString()) }
    }

    private fun clipsChanged() {
        countClips()
        onChange()
        broadcast()
        channels.keys.forEach(::sendClipList)
    }

    private fun countClips() {
        clips.list().let { all ->
            clipCount = all.size
            clipBytes = all.sumOf { it.size }
            lastMotion = all.firstOrNull { !it.byHand }?.start ?: 0
        }
    }

    /** Also called every now and then, for the battery and the temperature. */
    fun broadcast() {
        if (channels.isEmpty()) return
        channels.forEach { (viewer, channel) -> channel.send(status(viewer).toString()) }
    }

    /** For this phone's own screens. */
    fun ownStatus(): CameraStatus = CameraStatus.parse(status(setOf(Permission.FULL)))

    fun setOwn(key: String, value: Any) {
        val json = when (value) {
            is Boolean -> JsonPrimitive(value)
            is Number -> JsonPrimitive(value)
            else -> JsonPrimitive(value.toString())
        }
        set(JsonObject(mapOf(key to json)), setOf(Permission.FULL))
    }

    private fun status(viewer: String): JsonObject {
        val peer = store.viewers.find { it.pubkey == viewer }
        val status = status(peer?.permissions.orEmpty(), peer?.alerts.orEmpty())
        if (peer == null || peer.move == 0L) return status
        // It still has to go from Tailscale to Tor, or back: this tells it where.
        val address = if (peer.tor) Onion.address.value else Tailscale.address()?.let { "$it:$CITRINE_PORT" }
        return if (address == null) status else JsonObject(status + mapOf("move" to JsonPrimitive(peer.move), "address" to JsonPrimitive("ws://$address")))
    }

    private fun status(can: Set<Permission>, account: String = ""): JsonObject {
        val seesClips = can.allows(Permission.CLIPS)
        val phone = PhoneState.read(context)
        return message(
            "status",
            "name" to JsonPrimitive(store.cameraName),
            "armed" to JsonPrimitive(store.armed),
            "hand" to JsonPrimitive(byHand),
            "rec" to JsonPrimitive(recording.name),
            "recMs" to JsonPrimitive(if (recording == Recording.NONE) 0 else System.currentTimeMillis() - recordingSince),
            "lines" to JsonPrimitive(store.lines),
            "sens" to JsonPrimitive(store.sensitivity),
            "zone" to JsonPrimitive(store.ignoredZone.toULong().toString(16)),
            "hasTorch" to JsonPrimitive(hasTorch),
            "torch" to JsonPrimitive(torch),
            "night" to JsonPrimitive(store.night.name),
            "nightNow" to JsonPrimitive(nightNow),
            "light" to JsonPrimitive(PhoneCamera.reading),
            "can" to JsonPrimitive(Permission.text(can)),
            "alerts" to JsonPrimitive(account),
            "web" to JsonPrimitive(store.web),
            "clips" to JsonPrimitive(if (seesClips) clipCount else 0),
            "bytes" to JsonPrimitive(if (seesClips) clipBytes else 0),
            "battery" to JsonPrimitive(phone.level),
            "charging" to JsonPrimitive(phone.charging),
            "temp" to JsonPrimitive(phone.temperature),
        )
    }

    /** For the backup of whoever has full control. */
    private fun sendPeople(viewer: String) {
        if (permissions(viewer).allows(Permission.FULL)) channels[viewer]?.send(message("people", "list" to People.toJson(store.viewers)).toString())
    }

    private fun sendClipList(viewer: String) {
        val list = if (permissions(viewer).allows(Permission.CLIPS)) clips.list().take(500) else emptyList()
        channels[viewer]?.send(message("clips", "list" to JsonArray(list.map { it.toJson() })).toString())
    }

    private fun message(type: String, vararg values: Pair<String, JsonElement>) = JsonObject(mapOf("t" to JsonPrimitive(type)) + values)

    /** Sends a clip in pieces, each with the number of the request, without filling up the connection. */
    private fun send(viewer: String, id: String, number: Int) {
        val channel = channels[viewer] ?: return
        transfers.remove(viewer)?.cancel()
        transfers[viewer] = scope.launch(Dispatchers.IO) {
            try {
                val input = clips.open(id)
                if (input == null) {
                    channel.send(message("gone", "n" to JsonPrimitive(number)).toString())
                    WebRtc.onMain(::clipsChanged)
                    return@launch
                }
                input.use {
                    val piece = ByteArray(PIECE)
                    while (isActive) {
                        val length = it.read(piece)
                        if (length < 0) break
                        while (isActive && (channel.waiting() ?: return@launch) > MAX_WAITING) delay(10)
                        val packet = ByteBuffer.allocate(4 + length).putInt(number).put(piece, 0, length).array()
                        if (!channel.send(packet)) return@launch
                    }
                }
            } catch (e: java.io.IOException) {
                Log.w("Mimamori", "Cannot send the clip", e)
                channel.send(message("gone", "n" to JsonPrimitive(number)).toString())
            }
        }
    }

    companion object {
        val LINES = listOf(480, 720, 1080)
        private const val ALERT_EVERY = 5 * 60_000L
        private const val PIECE = 16_000
        private const val MAX_WAITING = 512_000L
    }
}

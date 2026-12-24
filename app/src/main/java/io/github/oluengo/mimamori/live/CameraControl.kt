package io.github.oluengo.mimamori.live

import android.content.Context
import android.util.Base64
import android.util.Log
import io.github.oluengo.mimamori.PhoneState
import io.github.oluengo.mimamori.Store
import io.github.oluengo.mimamori.clips.Box
import io.github.oluengo.mimamori.clips.ClipStore
import io.github.oluengo.mimamori.clips.Recorder
import io.github.oluengo.mimamori.clips.Recording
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
    private val onLight: (torch: Boolean, night: Night) -> Unit,
    private val onChange: () -> Unit,
) {
    private val clips = ClipStore(context)
    private val channels = mutableMapOf<String, ControlChannel>()
    private val transfers = mutableMapOf<String, Job>()
    private var recordingSince = 0L
    private var motion: Box? = null
    private val hasTorch = PhoneCamera.hasTorch(context)
    private var torch = false
    private var nightNow = false

    var recording = Recording.NONE
        private set
    var byHand = false
        private set

    /** Clips and their size, for the screens. */
    var clipCount = 0
        private set
    var clipBytes = 0L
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
        channels[viewer]?.send(status().toString())
        channels[viewer]?.send(clipList().toString())
    }

    fun detach(viewer: String) {
        transfers.remove(viewer)?.cancel()
        channels.remove(viewer)?.close()
        // Nobody left to turn it off.
        if (channels.isEmpty() && torch) setTorch(false)
    }

    fun receive(viewer: String, text: String) {
        val order = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        fun text(key: String) = (order[key] as? JsonPrimitive)?.content.orEmpty()
        when (text("t")) {
            "set" -> set(order)
            "torch" -> setTorch((order["on"] as? JsonPrimitive)?.booleanOrNull == true)
            "rec" -> setByHand((order["on"] as? JsonPrimitive)?.booleanOrNull == true)
            "thumb" -> clips.thumbnail(text("id"))?.let {
                val picture = Base64.encodeToString(it, Base64.NO_WRAP)
                channels[viewer]?.send(message("thumb", "id" to JsonPrimitive(text("id")), "jpg" to JsonPrimitive(picture)).toString())
            }
            "get" -> send(viewer, text("id"), (order["n"] as? JsonPrimitive)?.intOrNull ?: return)
            "stop" -> transfers.remove(viewer)?.cancel()
            "del" -> scope.launch {
                launch(Dispatchers.IO) { clips.delete(text("id")) }.join()
                clipsChanged()
            }
        }
    }

    private fun set(order: JsonObject) {
        fun value(key: String) = (order[key] as? JsonPrimitive)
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
        recording = now
        onChange()
        broadcast()
    }

    private fun motionChanged(box: Box?) {
        motion = box
        val value: JsonElement = box?.let { JsonArray(listOf(it.left, it.top, it.right, it.bottom).map(::JsonPrimitive)) } ?: JsonNull
        channels.values.forEach { it.send(message("motion", "box" to value).toString()) }
    }

    private fun clipsChanged() {
        countClips()
        onChange()
        broadcast()
        val list = clipList().toString()
        channels.values.forEach { it.send(list) }
    }

    private fun countClips() {
        clips.list().let { all ->
            clipCount = all.size
            clipBytes = all.sumOf { it.size }
        }
    }

    /** Also called every now and then, for the battery and the temperature. */
    fun broadcast() {
        if (channels.isEmpty()) return
        val text = status().toString()
        channels.values.forEach { it.send(text) }
    }

    private fun status(): JsonObject {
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
            "clips" to JsonPrimitive(clipCount),
            "bytes" to JsonPrimitive(clipBytes),
            "battery" to JsonPrimitive(phone.level),
            "charging" to JsonPrimitive(phone.charging),
            "temp" to JsonPrimitive(phone.temperature),
        )
    }

    private fun clipList() = message("clips", "list" to JsonArray(clips.list().take(500).map { it.toJson() }))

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
        private const val PIECE = 16_000
        private const val MAX_WAITING = 512_000L
    }
}

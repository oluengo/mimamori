package io.github.oluengo.mimamori.clips

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.util.AtomicFile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A recording. [start] is in milliseconds since 1970. */
data class Clip(val id: String, val start: Long, val durationMs: Long, val size: Long, val byHand: Boolean, val uri: String = "") {
    fun toJson() = JsonObject(
        mapOf(
            "id" to JsonPrimitive(id),
            "start" to JsonPrimitive(start),
            "ms" to JsonPrimitive(durationMs),
            "size" to JsonPrimitive(size),
            "hand" to JsonPrimitive(byHand),
        ),
    )

    companion object {
        fun fromJson(json: JsonObject) = Clip(
            id = json.getValue("id").jsonPrimitive.content,
            start = json.getValue("start").jsonPrimitive.long,
            durationMs = json.getValue("ms").jsonPrimitive.long,
            size = json.getValue("size").jsonPrimitive.long,
            byHand = json.getValue("hand").jsonPrimitive.content == "true",
            uri = json["uri"]?.jsonPrimitive?.content.orEmpty(),
        )
    }
}

/** The camera's recordings: videos in Movies/Mimamori, and a private index with their thumbnails. */
class ClipStore(private val context: Context) {
    private val index = AtomicFile(File(context.filesDir, "clips.json"))
    private val thumbnails = File(context.filesDir, "thumbnails").apply { mkdirs() }
    private var clips: List<Clip> = runCatching {
        Json.parseToJsonElement(String(index.readFully())).jsonArray.map { Clip.fromJson(it.jsonObject) }
    }.getOrDefault(emptyList())

    /** Newest first. */
    @Synchronized fun list(): List<Clip> = clips

    /** Moves a finished recording to the gallery. Slow: not on the main thread. */
    fun add(recording: File, start: Long, durationMs: Long, byHand: Boolean): Clip {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.ROOT).format(Date(start))
        val uri = Gallery.save(context, "$stamp.mp4", video = true) { out -> recording.inputStream().use { it.copyTo(out) } }
        val clip = Clip(start.toString(), start, durationMs, recording.length(), byHand, uri.toString())
        runCatching { saveThumbnail(recording, clip) }
        synchronized(this) {
            clips = (listOf(clip) + clips).sortedByDescending { it.start }
            save()
        }
        clean()
        return clip
    }

    fun open(id: String): InputStream? = find(id)?.let { clip ->
        val stream = runCatching { context.contentResolver.openInputStream(Uri.parse(clip.uri)) }.getOrNull()
        // Deleted from another app: forget it.
        if (stream == null) forget(clip)
        stream
    }

    fun thumbnail(id: String): ByteArray? = find(id)?.let { runCatching { File(thumbnails, "${it.id}.jpg").readBytes() }.getOrNull() }

    fun delete(id: String) {
        val clip = find(id) ?: return
        runCatching { Gallery.delete(context, Uri.parse(clip.uri)) }
        forget(clip)
    }

    /** Deletes what is older than 7 days, and the oldest while there is too much or the phone is nearly full. */
    fun clean(now: Long = System.currentTimeMillis()) {
        list().filter { now - it.start > MAX_AGE }.forEach { delete(it.id) }
        while (true) {
            val current = list()
            val free = StatFs(Environment.getExternalStorageDirectory().path).availableBytes
            if (current.isEmpty() || (current.sumOf { it.size } <= MAX_BYTES && free >= MIN_FREE)) return
            delete(current.last().id)
        }
    }

    @Synchronized private fun find(id: String) = clips.find { it.id == id }

    @Synchronized private fun forget(clip: Clip) {
        clips = clips.filter { it.id != clip.id }
        File(thumbnails, "${clip.id}.jpg").delete()
        save()
    }

    private fun save() {
        val json = JsonArray(clips.map { JsonObject(it.toJson() + ("uri" to JsonPrimitive(it.uri))) }).toString()
        val out = index.startWrite()
        out.write(json.toByteArray())
        index.finishWrite(out)
    }

    private fun saveThumbnail(recording: File, clip: Clip) {
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(recording.path)
            // Past the seconds before the movement, where something is happening.
            val at = if (clip.byHand) 0L else minOf(clip.durationMs, 6000L) * 1000
            val picture = reader.getFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return
            val height = 240 * picture.height / picture.width
            val out = ByteArrayOutputStream()
            Bitmap.createScaledBitmap(picture, 240, height, true).compress(Bitmap.CompressFormat.JPEG, 70, out)
            File(thumbnails, "${clip.id}.jpg").writeBytes(out.toByteArray())
        } finally {
            reader.release()
        }
    }

    companion object {
        const val MAX_AGE = 7L * 24 * 60 * 60 * 1000
        const val MAX_BYTES = 10_000_000_000L
        private const val MIN_FREE = 1_000_000_000L
    }
}

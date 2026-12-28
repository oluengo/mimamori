package io.github.oluengo.mimamori.clips

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.util.AtomicFile
import android.util.Log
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
    private val index by lazy { AtomicFile(File(context.filesDir, "clips.json")) }
    private val thumbnails by lazy { File(context.filesDir, "thumbnails").apply { mkdirs() } }

    /** Finished recordings on their way to the gallery. They stay here until it takes them. */
    private val waiting by lazy { File(context.filesDir, "waiting").apply { mkdirs() } }
    @Volatile private var clips: List<Clip> = emptyList()
    private var loaded = false

    /** Newest first. In memory, for any thread; empty until [load]. */
    fun list(): List<Clip> = clips

    /** Reads the index, once. This and everything below touches the disk: not on the main thread. */
    @Synchronized fun load() {
        if (loaded) return
        clips = runCatching {
            Json.parseToJsonElement(String(index.readFully())).jsonArray.map { Clip.fromJson(it.jsonObject) }
        }.getOrDefault(emptyList())
        waitingCount = waiting.list()?.size ?: 0
        loaded = true
    }

    /** How many the gallery has not taken yet. */
    @Volatile var waitingCount = 0
        private set

    /** The bytes left, if there is less room than there should be and no old recordings to delete; or null. */
    @Volatile var lowSpace: Long? = null
        private set

    /** Takes a finished recording, and the ones that were waiting, to the gallery. Slow: not on the main thread. */
    fun add(recording: File, start: Long, durationMs: Long, byHand: Boolean) {
        val file = File(waiting, "$start-$durationMs-$byHand.mp4")
        if (!recording.renameTo(file)) recording.copyTo(file, overwrite = true)
        waitingCount = waiting.list()?.size ?: 0
        saveWaiting()
    }

    /** Whether all of them are in the gallery. */
    fun saveWaiting(): Boolean = synchronized(waiting) {
        load()
        for (file in waiting.listFiles().orEmpty().sortedBy { it.name }) {
            val parts = file.nameWithoutExtension.split('-')
            val start = parts[0].toLong()
            // It was already there: the phone was turned off just then, for example.
            if (find(start.toString()) == null) try {
                save(file, start, parts[1].toLong(), parts[2].toBoolean())
            } catch (e: Exception) {
                Log.w("Mimamori", "Cannot save the clip; it will be tried again", e)
                return false
            }
            file.delete()
            waitingCount = waiting.list()?.size ?: 0
        }
        true
    }

    private fun save(recording: File, start: Long, durationMs: Long, byHand: Boolean) {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.ROOT).format(Date(start))
        val uri = Gallery.save(context, "$stamp.mp4", video = true) { out -> recording.inputStream().use { it.copyTo(out) } }
        val clip = Clip(start.toString(), start, durationMs, recording.length(), byHand, uri.toString())
        runCatching { saveThumbnail(recording, clip) }
        synchronized(this) {
            val before = clips
            clips = (listOf(clip) + clips).sortedByDescending { it.start }
            try {
                save()
            } catch (e: Exception) {
                // Without its line in the index it would be lost there.
                clips = before
                runCatching { Gallery.delete(context, uri) }
                throw e
            }
        }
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

    /** Deletes what [expired] says, and looks at how much room is left. */
    fun clean(now: Long = System.currentTimeMillis()) {
        load()
        expired(list(), now, freeBytes()).forEach { delete(it.id) }
        synchronized(waiting) {
            waiting.listFiles().orEmpty().filter { now - it.name.substringBefore('-').toLong() > MAX_AGE }.forEach { it.delete() }
            waitingCount = waiting.list()?.size ?: 0
        }
        lowSpace = freeBytes().takeIf { it < MIN_FREE }
    }

    private fun freeBytes() = StatFs(Environment.getExternalStorageDirectory().path).availableBytes

    @Synchronized private fun find(id: String): Clip? {
        load()
        return clips.find { it.id == id }
    }

    @Synchronized private fun forget(clip: Clip) {
        clips = clips.filter { it.id != clip.id }
        File(thumbnails, "${clip.id}.jpg").delete()
        save()
    }

    private fun save() {
        val json = JsonArray(clips.map { JsonObject(it.toJson() + ("uri" to JsonPrimitive(it.uri))) }).toString()
        val out = index.startWrite()
        try {
            out.write(json.toByteArray())
            index.finishWrite(out)
        } catch (e: Exception) {
            index.failWrite(out)
            throw e
        }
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
        const val MIN_FREE = 1_000_000_000L

        /** For lack of room, neither the newest ones nor those of the last day are ever deleted. */
        const val KEEP_NEWEST = 20
        const val KEEP_RECENT = 24L * 60 * 60 * 1000

        /**
         * Which of [clips], newest first, have to go: those older than 7 days, the oldest while they
         * take too much, and the oldest while the phone is nearly full. For this last reason, none if
         * it would not be enough: what fills the phone is something else.
         */
        fun expired(clips: List<Clip>, now: Long, free: Long): List<Clip> {
            val (old, kept) = clips.partition { now - it.start > MAX_AGE }
            val left = kept.toMutableList()
            val gone = old.toMutableList()
            var bytes = left.sumOf { it.size }
            while (bytes > MAX_BYTES) {
                val last = left.removeAt(left.lastIndex)
                bytes -= last.size
                gone += last
            }
            var room = free + gone.sumOf { it.size }
            val spare = left.drop(KEEP_NEWEST).filter { now - it.start > KEEP_RECENT }
            if (room + spare.sumOf { it.size } < MIN_FREE) return gone
            for (clip in spare.asReversed()) {
                if (room >= MIN_FREE) break
                gone += clip
                room += clip.size
            }
            return gone
        }
    }
}

package io.github.oluengo.mimamori.clips

import android.content.Context
import io.github.oluengo.mimamori.live.RemoteCamera
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Brings several clips from their cameras and saves them in this phone, one after another. Main thread. */
class ClipBatch(context: Context, private val scope: CoroutineScope) {
    /** [done] of [total] are saved; [failed] could not be. */
    data class Progress(val done: Int, val failed: Int, val total: Int) {
        val finished get() = done + failed == total
    }

    private val app = context.applicationContext
    private var job: Job? = null
    private val _progress = MutableStateFlow<Progress?>(null)

    /** Null when there is nothing to tell. */
    val progress = _progress.asStateFlow()

    fun save(clips: List<Pair<RemoteCamera, Clip>>) {
        if (job?.isActive == true || clips.isEmpty()) return
        _progress.value = Progress(0, 0, clips.size)
        job = scope.launch {
            clips.forEach { (camera, clip) ->
                val file = camera.fetch(clip)
                val saved = file != null && save(app, file, clip)
                _progress.value = _progress.value?.let { if (saved) it.copy(done = it.done + 1) else it.copy(failed = it.failed + 1) }
            }
        }
    }

    /** Stops, or forgets how it ended. */
    fun close() {
        job?.cancel()
        job = null
        _progress.value = null
    }

    companion object {
        /** Copies a clip that is already here to this phone's gallery. */
        suspend fun save(context: Context, file: File, clip: Clip): Boolean = withContext(Dispatchers.IO) {
            val name = SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.ROOT).format(Date(clip.start)) + ".mp4"
            runCatching { Gallery.save(context, name, video = true) { out -> file.inputStream().use { it.copyTo(out) } } }.isSuccess
        }
    }
}

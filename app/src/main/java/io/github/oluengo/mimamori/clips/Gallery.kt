package io.github.oluengo.mimamori.clips

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.VisibleForTesting
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** Saves pictures and videos in this phone's "Mimamori" folders, where any app can open them. */
object Gallery {
    /** For the device tests: as if there were no room, for example. */
    @VisibleForTesting @Volatile var fails = false

    fun save(context: Context, name: String, video: Boolean, write: (OutputStream) -> Unit): Uri {
        if (fails) throw IOException("test")
        val folder = if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
        if (Build.VERSION.SDK_INT < 29) {
            // Older Android would need a storage permission for the shared folders.
            val file = File(File(context.getExternalFilesDir(folder), "Mimamori").apply { mkdirs() }, name)
            file.outputStream().use(write)
            return Uri.fromFile(file)
        }
        val resolver = context.contentResolver
        val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, if (video) "video/mp4" else "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/Mimamori")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = requireNotNull(resolver.insert(collection, values)) { "cannot create $name" }
        try {
            requireNotNull(resolver.openOutputStream(uri)).use(write)
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }

    fun delete(context: Context, uri: Uri) {
        if (uri.scheme == "file") uri.path?.let { File(it).delete() } else context.contentResolver.delete(uri, null, null)
    }
}

package io.github.oluengo.mimamori.tor

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import org.webrtc.EglBase
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoFrame
import java.nio.ByteBuffer

/** The other end of [OnionVideo]: from what arrives to pictures on screen. */
class OnionPicture(egl: EglBase.Context, private val onFrame: (VideoFrame) -> Unit, private val onKeyNeeded: () -> Unit) {
    private val thread = HandlerThread("onion picture").apply { start() }
    private val handler = Handler(thread.looper)
    private val helper: SurfaceTextureHelper? = SurfaceTextureHelper.create("onion texture", egl)
    private val surface = helper?.let { Surface(it.surfaceTexture) }
    private var codec: MediaCodec? = null
    private var width = 0
    private var height = 0
    private var time = 0L

    init {
        helper?.startListening { onFrame(it) }
    }

    fun receive(packet: ByteArray) {
        handler.post {
            try {
                decode(packet)
            } catch (e: Exception) {
                Log.w("Mimamori", "Cannot show what came by Tor", e)
                close()
                onKeyNeeded()
            }
        }
    }

    private fun decode(packet: ByteArray) {
        val head = ByteBuffer.wrap(packet)
        head.get()
        val key = head.get().toInt() == 1
        head.int
        val w = head.short.toInt()
        val h = head.short.toInt()
        if (codec == null || w != width || h != height) {
            if (!key) return onKeyNeeded()
            open(w, h)
        }
        val codec = codec ?: return
        val index = codec.dequeueInputBuffer(500_000)
        check(index >= 0) { "the decoder is stuck" }
        val size = packet.size - OnionVideo.HEADER
        codec.getInputBuffer(index)!!.apply {
            clear()
            put(packet, OnionVideo.HEADER, size)
        }
        // Shown as soon as it is ready; the time only has to grow.
        time += 66_000
        codec.queueInputBuffer(index, 0, size, time, 0)
        val info = MediaCodec.BufferInfo()
        var patience = 40_000L
        while (true) {
            val out = codec.dequeueOutputBuffer(info, patience)
            if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue
            if (out < 0) return
            codec.releaseOutputBuffer(out, info.size > 0)
            patience = 0
        }
    }

    private fun open(w: Int, h: Int) {
        close()
        helper?.setTextureSize(w, h)
        val settings = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h)
        if (Build.VERSION.SDK_INT >= 30) settings.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
            configure(settings, surface, null, 0)
            start()
        }
        width = w
        height = h
    }

    private fun close() {
        codec?.let {
            runCatching { it.stop() }
            it.release()
        }
        codec = null
    }

    fun release() {
        handler.post(::close)
        thread.quitSafely()
        thread.join(2000)
        helper?.stopListening()
        surface?.release()
        helper?.dispose()
    }
}

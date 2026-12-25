package io.github.oluengo.mimamori.tor

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import org.webrtc.EglBase
import org.webrtc.GlRectDrawer
import org.webrtc.VideoFrame
import org.webrtc.VideoFrameDrawer
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Compresses the camera for one viewer in Tor, as much as its connection needs. */
class OnionVideo(private val sharedEgl: EglBase.Context, private val send: (ByteArray) -> Boolean) {
    private val thread = HandlerThread("onion video").apply { start() }
    private val handler = Handler(thread.looper)
    private val queued = AtomicInteger()
    private val flow = Flow()

    /** 480, 720 or 1080; here it never goes over 720. */
    @Volatile var lines = 720
    @Volatile var active = true

    // Only on its thread.
    private var codec: MediaCodec? = null
    private var egl: EglBase? = null
    private var drawer: VideoFrameDrawer? = null
    private var shader: GlRectDrawer? = null
    private var width = 0
    private var height = 0
    private var rate = 0
    private var number = 0
    private var small = false
    private var wantsKey = false
    private var head: ByteArray? = null
    private var lastFrameNs = 0L

    /** The viewer has everything up to that one. */
    fun arrived(number: Int) = flow.arrived(number, now())

    /** The viewer needs a whole picture to begin from. */
    fun key() {
        handler.post { wantsKey = true }
    }

    fun onFrame(frame: VideoFrame) {
        if (!active || queued.get() >= 2) return
        frame.retain()
        queued.incrementAndGet()
        val posted = handler.post {
            try {
                encode(frame)
            } catch (e: Exception) {
                Log.w("Mimamori", "Cannot compress for Tor", e)
                close()
            } finally {
                frame.release()
                queued.decrementAndGet()
            }
        }
        if (!posted) {
            frame.release()
            queued.decrementAndGet()
        }
    }

    /** Waits until the frames received so far are done; the camera must not close before. */
    fun flush() {
        val done = CountDownLatch(1)
        if (handler.post(done::countDown)) done.await(2, TimeUnit.SECONDS)
    }

    fun release() {
        active = false
        handler.post(::close)
        thread.quitSafely()
        thread.join(2000)
    }

    private fun encode(frame: VideoFrame) {
        // Left out before compressing: the ones that follow do not miss it.
        if (!flow.fits(now())) return
        // With little room, a smaller clean picture is better than a big one full of squares.
        if (flow.rate < 350_000) small = true else if (flow.rate > 700_000) small = false
        val full = minOf(lines, 720)
        val target = if (small) minOf(full, 360) else full
        val short = minOf(frame.rotatedWidth, frame.rotatedHeight)
        val w = (frame.rotatedWidth.toLong() * target / short).toInt() and 1.inv()
        val h = (frame.rotatedHeight.toLong() * target / short).toInt() and 1.inv()
        if (codec == null || w != width || h != height) open(w, h)
        if (frame.timestampNs <= lastFrameNs) return
        lastFrameNs = frame.timestampNs
        adjust()
        val surface = egl ?: return
        surface.makeCurrent()
        drawer?.drawFrame(frame, shader, null, 0, 0, width, height)
        surface.swapBuffers(frame.timestampNs)
        drain()
    }

    private fun adjust() {
        val codec = codec ?: return
        val changes = Bundle()
        if (flow.rate != rate) {
            rate = flow.rate
            changes.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, rate)
        }
        if (wantsKey) {
            wantsKey = false
            changes.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
        }
        if (!changes.isEmpty) codec.setParameters(changes)
    }

    private fun drain() {
        val codec = codec ?: return
        val info = MediaCodec.BufferInfo()
        // Waits a little for this same picture, instead of sending it with the next one.
        var patience = 30_000L
        while (true) {
            val index = codec.dequeueOutputBuffer(info, patience)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue
            if (index < 0) return
            val buffer = codec.getOutputBuffer(index)
            if (buffer != null && info.size > 0) {
                val data = ByteArray(info.size)
                buffer.position(info.offset)
                buffer.get(data)
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                    head = data
                } else {
                    patience = 0
                    leave(data, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
                }
            }
            codec.releaseOutputBuffer(index, false)
        }
    }

    private fun leave(data: ByteArray, key: Boolean) {
        val head = head.takeIf { key }
        val packet = ByteBuffer.allocate(HEADER + (head?.size ?: 0) + data.size)
            .put(VIDEO).put((if (key) 1 else 0).toByte()).putInt(++number).putShort(width.toShort()).putShort(height.toShort())
        head?.let(packet::put)
        packet.put(data)
        flow.sent(number, now())
        send(packet.array())
    }

    private fun open(w: Int, h: Int) {
        close()
        rate = flow.rate
        val settings = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, rate)
            setInteger(MediaFormat.KEY_FRAME_RATE, 15)
            // Nothing gets lost on the way, so whole pictures, which weigh much more, are hardly needed.
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 20)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec = encoder
        encoder.configure(settings, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        egl = EglBase.create(sharedEgl, EglBase.CONFIG_RECORDABLE).apply {
            createSurface(encoder.createInputSurface())
            makeCurrent()
        }
        encoder.start()
        drawer = VideoFrameDrawer()
        shader = GlRectDrawer()
        width = w
        height = h
    }

    private fun close() {
        drawer?.release()
        shader?.release()
        egl?.release()
        codec?.let {
            runCatching { it.stop() }
            it.release()
        }
        drawer = null
        shader = null
        egl = null
        codec = null
        head = null
        lastFrameNs = 0
    }

    private fun now() = SystemClock.elapsedRealtime()

    companion object {
        /** First byte of what goes with the texts: a picture, or a piece of a clip. */
        const val VIDEO: Byte = 0
        const val PIECE: Byte = 1

        /** Kind, whether it is whole, number, width and height. */
        const val HEADER = 10
    }
}

package io.github.oluengo.mimamori.clips

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import org.webrtc.EglBase
import org.webrtc.GlRectDrawer
import org.webrtc.VideoFrame
import org.webrtc.VideoFrameDrawer
import org.webrtc.VideoSink
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

enum class Recording { NONE, MOTION, BY_HAND }

/**
 * Watches the camera's frames and records clips. While armed, the last seconds are always kept
 * already compressed in memory, so that a clip begins before the movement.
 *
 * Callbacks arrive on its own threads.
 */
class Recorder(
    private val context: Context,
    private val sharedEgl: EglBase.Context,
    private val store: ClipStore,
    private val onRecording: (Recording) -> Unit,
    private val onMotion: (Box?) -> Unit,
    private val onClip: () -> Unit,
) : VideoSink {
    private class Sample(val data: ByteArray, val timeUs: Long, val key: Boolean)

    private val folder = File(context.cacheDir, "recording").apply {
        deleteRecursively()
        mkdirs()
    }
    private val thread = HandlerThread("recorder").apply { start() }
    private val handler = Handler(thread.looper)
    private val saver = Executors.newSingleThreadExecutor()
    private val detector = MotionDetector()
    private val queued = java.util.concurrent.atomic.AtomicInteger()

    // Settings, set from any thread.
    @Volatile var sensitivity = 6
    @Volatile var ignored = 0L
    @Volatile private var armed = false
    @Volatile private var byHand = false

    // From here on, only on the recorder thread.
    private var codec: MediaCodec? = null
    private var egl: EglBase? = null
    private var drawer: VideoFrameDrawer? = null
    private var shader: GlRectDrawer? = null
    private var stamp: Stamp? = null
    private var width = 0
    private var height = 0
    private var format: MediaFormat? = null
    private val recent = ArrayDeque<Sample>()
    private var lastFrameUs = 0L
    private var analyzedAt = 0L
    private var settledAt = 0L
    private var moved: Box? = null
    private var motionAt = 0L
    private var wanted = Recording.NONE
    private var writing: Writing? = null

    private class Writing(val muxer: MediaMuxer, val file: File, val track: Int, val firstUs: Long, val startedAt: Long) {
        var lastUs = firstUs
        var hand = false
    }

    fun arm(on: Boolean) {
        armed = on
        handler.post {
            unsettle()
            if (!on) motionAt = 0
            update()
        }
    }

    fun recordByHand(on: Boolean) {
        byHand = on
        handler.post(::update)
    }

    /** The picture is going to look different, though nothing moved. */
    fun relearn() {
        handler.post(::unsettle)
    }

    /** Starts or prolongs a clip as if something had moved. */
    fun motion() {
        handler.post {
            motionAt = SystemClock.elapsedRealtime()
            update()
        }
    }

    override fun onFrame(frame: VideoFrame) {
        if (!armed && !byHand) return
        // If the phone falls behind, lose a frame rather than pile them up.
        if (queued.get() >= 3) return
        frame.retain()
        queued.incrementAndGet()
        val posted = handler.post {
            try {
                process(frame)
            } catch (e: Exception) {
                Log.w("Mimamori", "Recording failed", e)
                closeEncoder()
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

    /** The camera closes: finishes the current clip. */
    fun cameraClosed() {
        handler.post {
            closeEncoder()
            unsettle()
            motionAt = 0
        }
    }

    fun release() {
        armed = false
        byHand = false
        handler.post { closeEncoder() }
        thread.quitSafely()
        thread.join(3000)
        saver.shutdown()
        saver.awaitTermination(10, TimeUnit.SECONDS)
    }

    private fun process(frame: VideoFrame) {
        val now = SystemClock.elapsedRealtime()
        if (settledAt == 0L) settledAt = now + SETTLING
        if (armed && now >= settledAt && now - analyzedAt >= ANALYSIS_INTERVAL) {
            analyzedAt = now
            setMoved(detector.analyze(luma(frame), frame.rotation, sensitivity, ignored))
            if (moved != null) motionAt = now
        }
        update()
        encode(frame)
    }

    /** Decides whether a clip has to start or end. */
    private fun update() {
        val now = SystemClock.elapsedRealtime()
        val before = wanted
        wanted = when {
            byHand -> Recording.BY_HAND
            armed && motionAt != 0L && now - motionAt < AFTER_MOTION -> Recording.MOTION
            else -> Recording.NONE
        }
        writing?.let {
            if (wanted == Recording.BY_HAND) it.hand = true
            if (wanted == Recording.NONE || now - it.startedAt > MAX_CLIP) finishClip()
        }
        if (!armed && !byHand) closeEncoder()
        if (wanted != before) onRecording(wanted)
    }

    /** The camera takes a moment to adjust to the light, which looks like movement. */
    private fun unsettle() {
        settledAt = 0
        detector.reset()
        setMoved(null)
    }

    private fun setMoved(box: Box?) {
        if (box == moved) return
        moved = box
        onMotion(box)
    }

    private fun luma(frame: VideoFrame): ByteArray {
        val size = MotionDetector.SIZE
        val small = frame.buffer.cropAndScale(0, 0, frame.buffer.width, frame.buffer.height, size, size)
        val picture = requireNotNull(small.toI420())
        small.release()
        val out = ByteArray(size * size)
        val source: ByteBuffer = picture.dataY
        for (row in 0 until size) {
            source.position(row * picture.strideY)
            source.get(out, row * size, size)
        }
        picture.release()
        return out
    }

    private fun encode(frame: VideoFrame) {
        val w = frame.rotatedWidth and 1.inv()
        val h = frame.rotatedHeight and 1.inv()
        if (codec == null || w != width || h != height) {
            if (codec != null) unsettle()
            openEncoder(w, h)
        }
        val timeUs = frame.timestampNs / 1000
        if (timeUs <= lastFrameUs) return
        lastFrameUs = timeUs
        val surface = egl ?: return
        surface.makeCurrent()
        drawer?.drawFrame(frame, shader, null, 0, 0, width, height)
        stamp?.draw(width, height)
        surface.swapBuffers(frame.timestampNs)
        drain()
    }

    private fun drain() {
        val codec = codec ?: return
        val info = MediaCodec.BufferInfo()
        while (true) {
            val index = codec.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                format = codec.outputFormat
                continue
            }
            if (index < 0) return
            val buffer = codec.getOutputBuffer(index)
            if (buffer != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                val data = ByteArray(info.size)
                buffer.position(info.offset)
                buffer.get(data)
                keep(Sample(data, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0))
            }
            codec.releaseOutputBuffer(index, false)
        }
    }

    private fun keep(sample: Sample) {
        recent += sample
        // A clip can only begin at a key frame: drop the oldest group once the next one is old enough.
        while (true) {
            val next = recent.indexOfFirst { it.key && it !== recent.first() }
            if (next < 0 || recent[next].timeUs > sample.timeUs - BEFORE_MOTION_US) break
            repeat(next) { recent.removeFirst() }
        }
        val clip = writing
        if (clip != null) write(clip, sample) else if (wanted != Recording.NONE) startClip()
    }

    private fun startClip() {
        val format = format ?: return
        val from = if (wanted == Recording.BY_HAND) recent.indexOfLast { it.key } else recent.indexOfFirst { it.key }
        if (from < 0) return
        val samples = recent.drop(from)
        val file = File(folder, "${System.nanoTime()}.mp4")
        val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val track = muxer.addTrack(format)
        muxer.start()
        val clip = Writing(muxer, file, track, samples.first().timeUs, SystemClock.elapsedRealtime())
        clip.hand = wanted == Recording.BY_HAND
        writing = clip
        samples.forEach { write(clip, it) }
    }

    private fun write(clip: Writing, sample: Sample) {
        val info = MediaCodec.BufferInfo()
        info.set(0, sample.data.size, sample.timeUs - clip.firstUs, if (sample.key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
        clip.muxer.writeSampleData(clip.track, ByteBuffer.wrap(sample.data), info)
        clip.lastUs = sample.timeUs
    }

    private fun finishClip() {
        val clip = writing ?: return
        writing = null
        // The next clip must not repeat what this one already has.
        recent.clear()
        val finished = runCatching { clip.muxer.stop() }.isSuccess
        runCatching { clip.muxer.release() }
        val duration = (clip.lastUs - clip.firstUs) / 1000
        val start = System.currentTimeMillis() - duration
        saver.execute {
            try {
                if (finished && duration > 0) {
                    store.add(clip.file, start, duration, clip.hand)
                    onClip()
                }
            } catch (e: Exception) {
                Log.w("Mimamori", "Cannot save the clip", e)
            } finally {
                clip.file.delete()
            }
        }
    }

    private fun openEncoder(w: Int, h: Int) {
        closeEncoder()
        val lines = minOf(w, h)
        val settings = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate(lines))
            setInteger(MediaFormat.KEY_FRAME_RATE, 15)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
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
        stamp = Stamp(context)
        width = w
        height = h
    }

    private fun closeEncoder() {
        finishClip()
        drawer?.release()
        shader?.release()
        stamp?.release()
        egl?.release()
        codec?.let {
            runCatching { it.stop() }
            it.release()
        }
        drawer = null
        shader = null
        stamp = null
        egl = null
        codec = null
        format = null
        recent.clear()
        lastFrameUs = 0
    }

    companion object {
        private const val ANALYSIS_INTERVAL = 300L
        private const val SETTLING = 4000L
        private const val BEFORE_MOTION_US = 5_000_000L
        private const val AFTER_MOTION = 15_000L
        private const val MAX_CLIP = 5 * 60_000L

        fun bitrate(lines: Int) = when {
            lines >= 1080 -> 4_000_000
            lines >= 720 -> 2_500_000
            else -> 1_200_000
        }
    }
}

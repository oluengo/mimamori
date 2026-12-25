package io.github.oluengo.mimamori.live

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.view.Display
import android.view.Surface
import org.webrtc.CapturerObserver
import org.webrtc.SurfaceTextureHelper
import org.webrtc.TextureBufferImpl
import org.webrtc.VideoFrame
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * The phone's camera, with control over its light and its exposure, which WebRTC's own capturer
 * does not give. Works on the thread of [helper]; [stop] waits until the camera is closed.
 */
class PhoneCamera(
    private val context: Context,
    private val helper: SurfaceTextureHelper,
    private val observer: CapturerObserver,
    private val width: Int,
    private val height: Int,
    private val fps: Int,
    private val onFailure: () -> Unit,
    /** It switched to or from its night exposure. */
    private val onNight: (Boolean) -> Unit,
) {
    private val manager = context.getSystemService(CameraManager::class.java)
    private val id = backCamera(manager)
    private val features = manager.getCameraCharacteristics(id)
    private val sensorRotation = features[CameraCharacteristics.SENSOR_ORIENTATION] ?: 0
    private val isFront = features[CameraCharacteristics.LENS_FACING] == CameraMetadata.LENS_FACING_FRONT
    private val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
    private val opened = CountDownLatch(1)

    @Volatile private var closed = false
    @Volatile private var torch = false
    @Volatile private var night = Night.AUTO

    // From here on, only on the camera thread.
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var surface: Surface? = null
    private var automatic: Exposure? = null
    private var measuredAt = 0L
    private var applied: Exposure? = null
    private var control = nightControl()
    private val assist = NightAssist()
    private var ignored = 0
    private var wasNight = false
    private var firstAt = 0L

    @SuppressLint("MissingPermission")
    fun start() {
        val sizes = features[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]!!.getOutputSizes(SurfaceTexture::class.java)
        val size = sizes.minBy { abs(it.width - width) + abs(it.height - height) }
        helper.setTextureSize(size.width, size.height)
        surface = Surface(helper.surfaceTexture)
        helper.startListening(::deliver)
        try {
            manager.openCamera(id, deviceEvents, helper.handler)
        } catch (e: Exception) {
            opened.countDown()
            throw e
        }
    }

    fun light(torch: Boolean, night: Night) {
        this.torch = torch
        this.night = night
        helper.handler.post(::request)
    }

    fun stop() {
        closed = true
        // Closing while it opens would leave the camera taken.
        opened.await(3, TimeUnit.SECONDS)
        val done = CountDownLatch(1)
        helper.handler.post {
            runCatching { session?.close() }
            runCatching { device?.close() }
            session = null
            device = null
            surface?.release()
            surface = null
            done.countDown()
        }
        done.await(3, TimeUnit.SECONDS)
        helper.stopListening()
        observer.onCapturerStopped()
    }

    private fun fail(reason: String) {
        Log.w("Mimamori", "Camera: $reason")
        if (!closed) onFailure()
    }

    private val deviceEvents = object : CameraDevice.StateCallback() {
        override fun onOpened(camera: CameraDevice) {
            device = camera
            opened.countDown()
            if (closed) return
            try {
                @Suppress("DEPRECATION")
                camera.createCaptureSession(listOf(surface), sessionEvents, helper.handler)
            } catch (e: Exception) {
                fail("no session, $e")
            }
        }

        override fun onDisconnected(camera: CameraDevice) {
            camera.close()
            opened.countDown()
            fail("disconnected")
        }

        override fun onError(camera: CameraDevice, error: Int) {
            camera.close()
            opened.countDown()
            fail("error $error")
        }
    }

    private val sessionEvents = object : CameraCaptureSession.StateCallback() {
        override fun onConfigured(created: CameraCaptureSession) {
            if (closed) return
            session = created
            observer.onCapturerStarted(true)
            request()
        }

        override fun onConfigureFailed(created: CameraCaptureSession) = fail("session refused")
    }

    private val results = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            val time = result[CaptureResult.SENSOR_EXPOSURE_TIME] ?: return
            applied?.let {
                if (request[CaptureRequest.SENSOR_EXPOSURE_TIME] == it.timeNs) obeyed(it.timeNs, time)
                return
            }
            val iso = result[CaptureResult.SENSOR_SENSITIVITY] ?: return
            automatic = Exposure(time, iso)
        }
    }

    /** Some phones accept a long exposure and then make a short one: theirs does it better. */
    private fun obeyed(asked: Long, made: Long) {
        ignored = if (made < asked / 2) ignored + 1 else 0
        if (ignored < 15 || control == null) return
        Log.w("Mimamori", "Camera: asked for $asked ns, made $made ns; using its automatic exposure")
        control = null
        request()
    }

    private fun request() {
        val session = session ?: return
        val target = surface ?: return
        if (closed) return
        try {
            val request = session.device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
            request.addTarget(target)
            request[CaptureRequest.CONTROL_AF_MODE] = focus()
            if (torch && hasTorch(features)) request[CaptureRequest.FLASH_MODE] = CameraMetadata.FLASH_MODE_TORCH
            val exposure = control?.exposure
            if (exposure == null) {
                request[CaptureRequest.CONTROL_AE_MODE] = CameraMetadata.CONTROL_AE_MODE_ON
                if (control == null && assist.on) {
                    slowest()?.let { request[CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE] = it }
                    features[CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE]?.let { request[CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION] = compensation(it) }
                } else {
                    pace()?.let { request[CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE] = it }
                }
            } else {
                // Without this, the template's 30 pictures per second keep many phones from exposing any longer.
                slowest()?.let { request[CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE] = it }
                request[CaptureRequest.CONTROL_AE_MODE] = CameraMetadata.CONTROL_AE_MODE_OFF
                request[CaptureRequest.SENSOR_EXPOSURE_TIME] = exposure.timeNs
                request[CaptureRequest.SENSOR_SENSITIVITY] = exposure.iso
                request[CaptureRequest.SENSOR_FRAME_DURATION] = maxOf(exposure.timeNs, 1_000_000_000L / fps)
            }
            applied = exposure
            session.setRepeatingRequest(request.build(), results, helper.handler)
        } catch (e: Exception) {
            fail("request refused, $e")
        }
    }

    private fun focus(): Int {
        val modes = features[CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES] ?: intArrayOf()
        return if (CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO in modes) CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO else CameraMetadata.CONTROL_AF_MODE_OFF
    }

    /** The range closest to the wanted speed; among equals, the one that can slow down for light. */
    private fun pace(): Range<Int>? = features[CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES]
        ?.minWithOrNull(compareBy({ abs(it.upper - fps) }, { it.lower }))

    private fun slowest(): Range<Int>? = features[CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES]
        ?.minWithOrNull(compareBy({ it.lower }, { abs(it.upper - fps) }))

    /** Up to one and a half steps brighter. */
    private fun compensation(range: Range<Int>): Int {
        val step = features[CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP]?.toFloat()?.takeIf { it > 0 } ?: return 0
        return (1.5f / step).toInt().coerceIn(range.lower, range.upper)
    }

    private fun nightControl(): NightControl? {
        val abilities = features[CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES] ?: intArrayOf()
        if (CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR !in abilities) return null
        val times = features[CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE] ?: return null
        val gains = features[CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE] ?: return null
        return NightControl(times.lower, minOf(times.upper, LONGEST), gains.lower, minOf(gains.upper, HIGHEST_ISO))
    }

    private fun deliver(frame: VideoFrame) {
        if (closed) return
        measure(frame)
        // The same correction WebRTC's capturer makes: the texture comes turned by the sensor.
        val turn = Matrix().apply {
            preTranslate(.5f, .5f)
            if (isFront) preScale(-1f, 1f)
            preRotate(-sensorRotation.toFloat())
            preTranslate(-.5f, -.5f)
        }
        val source = frame.buffer as TextureBufferImpl
        val degrees = display.rotation * 90
        val rotation = (sensorRotation + if (isFront) degrees else 360 - degrees) % 360
        val upright = VideoFrame(source.applyTransformMatrix(turn, source.width, source.height), rotation, frame.timestampNs)
        observer.onFrameCaptured(upright)
        upright.release()
    }

    private fun measure(frame: VideoFrame) {
        val now = SystemClock.elapsedRealtime()
        if (now - measuredAt < 700) return
        measuredAt = now
        val small = frame.buffer.cropAndScale(0, 0, frame.buffer.width, frame.buffer.height, SAMPLE, SAMPLE)
        val picture = small.toI420()
        small.release()
        if (picture == null) return
        var sum = 0L
        for (y in 0 until SAMPLE) for (x in 0 until SAMPLE) sum += picture.dataY.get(y * picture.strideY + x).toInt() and 0xff
        picture.release()
        val brightness = sum / (SAMPLE * SAMPLE).toFloat()
        if (firstAt == 0L) firstAt = now
        if (this.control != null && automatic == null && now - firstAt > 4000) {
            // Without knowing how it exposes there is nothing to begin from.
            Log.w("Mimamori", "Camera: it does not tell its exposure; using its automatic one")
            this.control = null
        }
        val used = applied ?: automatic
        reading = "${brightness.toInt()}/255" + if (used == null) "" else " · ${used.timeNs / 1_000_000} ms · ISO ${used.iso}"
        val control = control
        val before = control?.exposure to assist.on
        val on = if (control != null) control.update(now, night, brightness, automatic) != null else assist.update(now, night, brightness, automatic)
        if (control?.exposure to assist.on != before) request()
        if (on != wasNight) onNight(on)
        wasNight = on
    }

    companion object {
        /** Light of the last picture and how it was exposed, to know what happens in each phone. */
        @Volatile var reading = ""
            private set

        private const val SAMPLE = 32
        private const val LONGEST = 200_000_000L
        private const val HIGHEST_ISO = 6400

        private fun backCamera(manager: CameraManager) = manager.cameraIdList.let { ids ->
            ids.firstOrNull { manager.getCameraCharacteristics(it)[CameraCharacteristics.LENS_FACING] == CameraMetadata.LENS_FACING_BACK } ?: ids.first()
        }

        private fun hasTorch(features: CameraCharacteristics) = features[CameraCharacteristics.FLASH_INFO_AVAILABLE] == true

        fun hasTorch(context: Context): Boolean = runCatching {
            val manager = context.getSystemService(CameraManager::class.java)
            hasTorch(manager.getCameraCharacteristics(backCamera(manager)))
        }.getOrDefault(false)
    }
}

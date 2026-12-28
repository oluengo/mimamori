package io.github.oluengo.mimamori

import android.Manifest
import android.app.Application
import android.os.Environment
import android.os.StatFs
import android.system.Os
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import io.github.oluengo.mimamori.clips.ClipStore
import io.github.oluengo.mimamori.clips.Gallery
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile

/** Recordings are not lost when the phone is nearly full, nor when the gallery fails. */
@RunWith(AndroidJUnit4::class)
class RecordingsOnDeviceTest {
    @get:Rule val permissions: GrantPermissionRule =
        GrantPermissionRule.grant(Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS)

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val store = Store(app)
    private val filler = File(app.filesDir, "filler")
    private val free get() = StatFs(Environment.getExternalStorageDirectory().path).availableBytes

    private fun onMain(action: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(action)

    private fun waitFor(what: String, seconds: Int = 40, condition: () -> Boolean) {
        repeat(seconds * 10) {
            if (condition()) return
            Thread.sleep(100)
        }
        throw AssertionError("Timed out waiting for $what")
    }

    private fun deleteAll() = ClipStore(app).run {
        load()
        list().forEach { delete(it.id) }
    }

    @Before fun prepare() = deleteAll()

    @After fun reset() {
        Gallery.fails = false
        filler.delete()
        if (CameraService.state.value.running) {
            CameraService.stop(app)
            waitFor("the service to stop") { !CameraService.state.value.running }
        }
        store.mode = null
        deleteAll()
    }

    /** 0.8 GB free and 300 MB of recordings: with the ones that may be deleted there would not be enough. */
    @Test fun aFullPhoneDoesNotDeleteThemAll() {
        val clips = ClipStore(app)
        val video = File(app.cacheDir, "clip.mp4").apply { writeBytes(ByteArray(12_000_000)) }
        val now = System.currentTimeMillis()
        repeat(25) { clips.add(video.copyTo(File(app.cacheDir, "copy.mp4"), overwrite = true), now - it * 5 * 3600_000L, 20_000, byHand = false) }
        assertEquals(25, clips.list().size)

        RandomAccessFile(filler, "rw").use { Os.posix_fallocate(it.fd, 0, free - 800_000_000) }
        assertTrue("free: $free", free in 500_000_000..999_000_000)
        clips.clean()
        assertEquals("left with $free free", 25, clips.list().size)
        assertTrue(clips.open(clips.list().last().id) != null)
        assertTrue("${clips.lowSpace}", clips.lowSpace!! in 1..999_999_999)

        // With room again, there is nothing to warn about.
        filler.delete()
        clips.clean()
        assertTrue(clips.lowSpace == null && clips.list().size == 25)
    }

    @Test fun aFailureOfTheGalleryLosesNothing() {
        store.mode = Mode.CAMERA
        store.cameraOn = true
        store.armed = false
        ActivityScenario.launch(MainActivity::class.java).use { waitFor("the service") { CameraService.state.value.running } }
        fun record() {
            onMain { CameraService.current!!.setArmed(true) }
            Thread.sleep(6000)
            onMain { CameraService.current!!.recorder.motion() }
            waitFor("the recording") { CameraService.state.value.recording }
            Thread.sleep(3000)
            onMain { CameraService.current!!.setArmed(false) }
        }
        fun videos() = listOf(app.cacheDir, app.filesDir).flatMap { it.walk().toList() }.filter { it.extension == "mp4" }.toSet()
        val before = videos()
        Gallery.fails = true
        record()
        Thread.sleep(4000)
        assertEquals(0 to 1, CameraService.state.value.run { clips to waiting })
        val kept = videos() - before
        assertEquals("the recording is still in the phone", 1, kept.size)

        // The next one takes it to the gallery too.
        Gallery.fails = false
        record()
        waitFor("both") { CameraService.state.value.clips == 2 }
        assertTrue(!kept.single().exists())
        assertEquals(0, CameraService.state.value.waiting)
    }
}

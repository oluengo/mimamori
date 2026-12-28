package io.github.oluengo.mimamori

import android.Manifest
import android.app.Application
import android.graphics.Color
import android.media.MediaMetadataRetriever
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import io.github.oluengo.mimamori.clips.Clip
import io.github.oluengo.mimamori.clips.ClipBatch
import io.github.oluengo.mimamori.clips.Recording
import io.github.oluengo.mimamori.live.LiveModel
import io.github.oluengo.mimamori.live.Night
import io.github.oluengo.mimamori.nostr.Keys
import io.github.oluengo.mimamori.nostr.hex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real video from the emulator's camera, through the service, to a viewer. Needs ci/relay.mjs. */
@RunWith(AndroidJUnit4::class)
class LiveOnDeviceTest {
    @get:Rule val permissions: GrantPermissionRule =
        GrantPermissionRule.grant(Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS)

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val store = Store(app)
    private val viewerKey = Keys.publicKey(store.privateKey(Mode.VIEWER)).hex()
    private val camera = Peer(Keys.publicKey(store.privateKey(Mode.CAMERA)).hex(), "Camera", "ws://127.0.0.1:4869")

    private fun onMain(action: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(action)

    private fun waitFor(what: String, seconds: Int = 60, condition: () -> Boolean) {
        repeat(seconds * 10) {
            if (condition()) return
            Thread.sleep(100)
        }
        throw AssertionError("Timed out waiting for $what; camera: ${CameraService.state.value}")
    }

    @Before fun link() {
        store.mode = Mode.CAMERA
        store.cameraOn = true
        store.cameras = emptyList()
        store.armed = false
        store.lines = 720
        store.ignoredZone = 0
        store.night = Night.AUTO
        store.viewers = listOf(Peer(viewerKey, "Viewer", permissions = setOf(Permission.FULL)))
    }

    @After fun reset() {
        CameraService.stop(app)
        waitFor("the service to stop") { !CameraService.state.value.running }
        store.mode = null
        store.viewers = emptyList()
    }

    @Test fun viewerSeesTheCameraWithTheAppInTheBackground() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("the service") { CameraService.state.value.relayUp }
        }
        // The activity is gone; only the service is left, as with the screen off.
        lateinit var viewer: LiveModel
        onMain { viewer = LiveModel(app).also { it.start(camera) } }
        waitFor("live video: ${viewer.state.value}") { viewer.state.value.live && viewer.state.value.lines == 720 }
        waitFor("the camera to count it") { CameraService.state.value.watching == 1 }

        // Off screen: connected, but without video; and back.
        onMain { viewer.show(false) }
        Thread.sleep(12_000)
        assertTrue(viewer.state.value.live && viewer.remote.state.value.connected)
        val frames = java.util.concurrent.atomic.AtomicInteger()
        viewer.screen = org.webrtc.VideoSink { frames.incrementAndGet() }
        Thread.sleep(2000)
        assertEquals(0, frames.get())
        onMain { viewer.show(true) }
        waitFor("video back on screen") { frames.get() > 5 }
        assertTrue(viewer.state.value.live)
        viewer.screen = null

        onMain { viewer.stop() }
        waitFor("the camera to rest") { CameraService.state.value.watching == 0 }

        onMain { viewer.start(camera) }
        waitFor("live video again") { viewer.state.value.live }

        store.viewers = emptyList()
        waitFor("the removed viewer to be cut off") { viewer.state.value.denied }
        onMain { viewer.stop() }
    }

    @Test fun aBrowserNotUsedForLongIsShutOut() {
        val month = 31L * 24 * 60 * 60_000
        val browser = store.viewers.single().copy(web = true, seen = System.currentTimeMillis() - month)
        store.viewers = listOf(browser)
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("the service") { CameraService.state.value.relayUp }
        }
        lateinit var viewer: LiveModel
        onMain { viewer = LiveModel(app).also { it.start(camera) } }
        waitFor("being shut out") { viewer.state.value.denied }
        assertEquals(browser, store.viewers.single())

        // Approved again, it comes in, and that day is written down.
        store.viewers = listOf(browser.copy(seen = System.currentTimeMillis() - month / 2))
        onMain {
            viewer.stop()
            viewer.start(camera)
        }
        waitFor("live video") { viewer.state.value.live }
        assertTrue(System.currentTimeMillis() - store.viewers.single().seen < 120_000)
        onMain { viewer.stop() }
    }

    @Test fun recordsAndSendsClips() {
        // The clips' files are never read where the screens are drawn.
        val slow = java.util.Collections.synchronizedList(mutableListOf<String>())
        val policy = android.os.StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites()
            .penaltyListener(java.util.concurrent.Executors.newSingleThreadExecutor()) { violation ->
                if (violation.stackTrace.any { "ClipStore" in it.className }) slow += violation.stackTrace.first { "ClipStore" in it.className }.toString()
            }.build()
        onMain { android.os.StrictMode.setThreadPolicy(policy) }
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("the service") { CameraService.state.value.relayUp }
        }
        lateinit var viewer: LiveModel
        onMain { viewer = LiveModel(app).also { it.start(camera) } }
        val remote = viewer.remote
        waitFor("the controls") { viewer.state.value.live && remote.state.value.status != null && remote.state.value.clips != null }
        val before = remote.state.value.clips!!.map { it.id }.toSet()
        fun fresh() = remote.state.value.clips!!.filter { it.id !in before }

        // By hand, at another resolution.
        onMain { remote.set("lines", 480) }
        waitFor("480p") { viewer.state.value.lines == 480 && remote.state.value.status!!.lines == 480 }
        onMain { remote.record(true) }
        waitFor("the recording") { remote.state.value.status!!.recording == Recording.BY_HAND }
        Thread.sleep(4000)
        onMain { remote.record(false) }
        waitFor("the clip") { fresh().size == 1 }
        check(fresh().single(), viewer, byHand = true, lines = 480, atLeastMs = 2500)

        // Movement, with the viewer gone: from before it to 15 seconds after.
        onMain {
            remote.set("lines", 720)
            remote.set("sens", 1)
            remote.set("armed", true)
        }
        waitFor("keeping watch") { CameraService.state.value.armed && viewer.state.value.lines == 720 }
        onMain { viewer.stop() }
        Thread.sleep(9000)
        onMain { CameraService.current!!.recorder.motion() }
        waitFor("the camera to record") { CameraService.state.value.recording }
        waitFor("the camera to finish") { !CameraService.state.value.recording }
        onMain { viewer.start(camera) }
        waitFor("the motion clip") { remote.state.value.connected && fresh().size >= 2 }
        check(fresh().first { !it.byHand }, viewer, byHand = false, lines = 720, atLeastMs = 18_000)

        onMain { remote.picture(fresh().first().id) }
        waitFor("the thumbnail") { remote.state.value.pictures.isNotEmpty() }
        onMain { remote.set("armed", false) }
        waitFor("the pause") { !CameraService.state.value.armed }

        // Several at once: to this phone, without opening them, and deleted.
        lateinit var batch: ClipBatch
        val scope = CoroutineScope(Dispatchers.Main)
        onMain { batch = ClipBatch(app, scope).also { it.save(fresh().map { clip -> remote to clip }) } }
        var shown = false
        waitFor("the clips to be saved") {
            shown = shown || remote.state.value.download?.shown == true
            batch.progress.value?.finished == true
        }
        assertEquals(ClipBatch.Progress(fresh().size, 0, fresh().size), batch.progress.value)
        assertTrue(!shown && fresh().size >= 2)
        onMain { remote.delete(fresh()) }
        waitFor("the clips to be deleted") { fresh().isEmpty() }
        onMain { viewer.stop() }
        waitFor("the camera to rest") { CameraService.state.value.watching == 0 }
        onMain { android.os.StrictMode.setThreadPolicy(android.os.StrictMode.ThreadPolicy.LAX) }
        assertEquals(emptyList<String>(), slow.distinct())
    }

    /** Brings the clip and checks that it is a proper video. */
    private fun check(clip: Clip, viewer: LiveModel, byHand: Boolean, lines: Int, atLeastMs: Long) {
        assertEquals(byHand, clip.byHand)
        onMain { viewer.remote.open(clip) }
        waitFor("the clip to arrive") { viewer.remote.state.value.download?.file != null }
        val file = viewer.remote.state.value.download!!.file!!
        assertEquals(clip.size, file.length())
        val reader = MediaMetadataRetriever()
        reader.setDataSource(file.path)
        fun read(key: Int) = reader.extractMetadata(key)!!.toInt()
        val shortSide = minOf(read(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH), read(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT))
        assertEquals(lines, shortSide)
        val duration = read(MediaMetadataRetriever.METADATA_KEY_DURATION)
        assertTrue("$duration ms", duration >= atLeastMs)
        val frame = reader.getFrameAtTime(1_000_000)!!
        // Bottom left, white letters on a dark box: nothing else there can be that light.
        val margin = lines / 45
        val letters = lines / 28
        val light = (margin until margin + letters * 9).sumOf { x ->
            (1..letters).count { y -> Color.luminance(frame.getPixel(x, frame.height - margin - y)) > .6f }
        }
        assertTrue("the date is not there: $light", light > lines / 8)
        reader.release()
        onMain { viewer.remote.close() }
    }

    @Test fun lowLightAndTorch() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("the service") { CameraService.state.value.relayUp }
        }
        lateinit var viewer: LiveModel
        onMain { viewer = LiveModel(app).also { it.start(camera) } }
        val remote = viewer.remote
        waitFor("the controls") { viewer.state.value.live && remote.state.value.status != null }
        onMain { remote.set("night", Night.ON.name) }
        waitFor("the night exposure") { remote.state.value.status!!.nightNow }
        Thread.sleep(5000)
        waitFor("video in low light") { viewer.state.value.live }
        if (remote.state.value.status!!.hasTorch) {
            onMain { remote.torch(true) }
            waitFor("the light") { remote.state.value.status!!.torch }
            Thread.sleep(3000)
            waitFor("video with the light") { viewer.state.value.live }
            onMain { remote.torch(false) }
            waitFor("the light to go off") { !remote.state.value.status!!.torch }
        }
        onMain { remote.set("night", Night.AUTO.name) }
        waitFor("automatic to end it in a lit room") { !remote.state.value.status!!.nightNow }
        onMain { remote.set("night", Night.ON.name) }
        waitFor("the night exposure again") { remote.state.value.status!!.nightNow }
        onMain { remote.set("night", Night.OFF.name) }
        waitFor("the normal exposure") { !remote.state.value.status!!.nightNow }
        onMain { remote.set("night", Night.AUTO.name) }
        onMain { viewer.stop() }
    }

    @Test fun cameraEnforcesPermissions() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("the service") { CameraService.state.value.relayUp }
        }
        fun allow(vararg permissions: Permission) = onMain {
            store.viewers = listOf(Peer(viewerKey, "Viewer", permissions = permissions.toSet()))
            CameraService.current!!.permissionsChanged()
        }
        lateinit var viewer: LiveModel
        allow()
        onMain { viewer = LiveModel(app).also { it.start(camera) } }
        val remote = viewer.remote
        fun status() = remote.state.value.status!!
        waitFor("the controls") { viewer.state.value.live && remote.state.value.status != null }
        assertEquals(emptySet<Permission>(), status().can)

        // Everything an app without buttons for it could still send.
        val name = store.cameraName
        onMain {
            remote.set("armed", true)
            remote.set("night", Night.ON.name)
            remote.set("lines", 480)
            remote.set("name", "Mine")
            remote.torch(true)
            remote.record(true)
        }
        Thread.sleep(4000)
        assertEquals(listOf(false, 720, name), listOf(store.armed, store.lines, store.cameraName))
        assertEquals(Night.AUTO, store.night)
        assertTrue(!status().torch && !status().byHand && viewer.state.value.live)

        // Given while connected, and only that.
        allow(Permission.WATCH)
        waitFor("the permission") { status().can == setOf(Permission.WATCH) }
        onMain {
            remote.set("lines", 480)
            remote.set("armed", true)
        }
        waitFor("keeping watch") { status().armed }
        assertEquals(720, store.lines)

        allow()
        waitFor("the permission to go") { status().can.isEmpty() }
        onMain { remote.set("armed", false) }
        Thread.sleep(2000)
        assertTrue(store.armed)
        onMain { viewer.stop() }
    }
}

package io.github.oluengo.mimamori

import android.app.Application
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.oluengo.mimamori.nostr.Keys
import io.github.oluengo.mimamori.nostr.Nip19
import io.github.oluengo.mimamori.nostr.hex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Needs a relay at 127.0.0.1:4869: see ci/relay.mjs. */
@RunWith(AndroidJUnit4::class)
class PairingOnDeviceTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val store = Store(app)

    @Before fun reset() {
        store.mode = null
        store.viewers = emptyList()
        store.cameras = emptyList()
    }

    private fun onMain(action: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(action)

    private fun <T> waitFor(what: String, value: () -> T?): T {
        repeat(300) {
            value()?.let { return it }
            Thread.sleep(100)
        }
        throw AssertionError("Timed out waiting for $what")
    }

    private fun link(answer: (CameraModel) -> Unit): Pair<CameraModel, ViewerModel> {
        lateinit var camera: CameraModel
        lateinit var viewer: ViewerModel
        val code = Nip19.nprofile(Keys.publicKey(store.privateKey(Mode.CAMERA)), "ws://127.0.0.1:4869")
        onMain {
            camera = CameraModel(app).also { it.start() }
            viewer = ViewerModel(app).also { it.connect(code) }
        }
        val request = waitFor("the request") { camera.state.value.request }
        assertEquals((viewer.state.value as ViewerState.Waiting).code, request.code)
        onMain { answer(camera) }
        return camera to viewer
    }

    @Test fun approvedViewerIsLinkedAndRemembered() {
        val (camera, viewer) = link { it.approve(setOf(Permission.CLIPS)) }
        waitFor("the link") { viewer.state.value as? ViewerState.Linked }
        assertEquals(listOf(Keys.publicKey(store.privateKey(Mode.VIEWER)).hex()), Store(app).viewers.map { it.pubkey })
        assertEquals(setOf(Permission.CLIPS), Store(app).viewers.single().permissions)
        assertEquals(listOf(Keys.publicKey(store.privateKey(Mode.CAMERA)).hex()), Store(app).cameras.map { it.pubkey })
        onMain { camera.stop() }
    }

    @Test fun rejectedViewerIsNotLinked() {
        val (camera, viewer) = link { it.reject() }
        waitFor("the rejection") { (viewer.state.value as? ViewerState.Scan)?.takeIf { it.error == ScanError.REJECTED } }
        assertTrue(Store(app).viewers.isEmpty() && Store(app).cameras.isEmpty())
        onMain { camera.stop() }
    }

    @Test fun everyScreenOpens() {
        for (mode in listOf(null, Mode.CAMERA, Mode.VIEWER)) {
            store.mode = mode
            ActivityScenario.launch(MainActivity::class.java).use {
                Thread.sleep(3000)
                assertTrue("$mode", it.state.isAtLeast(Lifecycle.State.STARTED))
            }
        }
    }
}

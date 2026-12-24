package io.github.oluengo.mimamori

import android.Manifest
import android.app.Application
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import io.github.oluengo.mimamori.live.LiveModel
import io.github.oluengo.mimamori.nostr.Keys
import io.github.oluengo.mimamori.nostr.hex
import org.junit.After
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
        store.viewers = listOf(Peer(viewerKey, "Viewer"))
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

        onMain { viewer.stop() }
        waitFor("the camera to rest") { CameraService.state.value.watching == 0 }

        onMain { viewer.start(camera) }
        waitFor("live video again") { viewer.state.value.live }

        store.viewers = emptyList()
        waitFor("the removed viewer to be cut off") { viewer.state.value.denied }
        onMain { viewer.stop() }
    }
}

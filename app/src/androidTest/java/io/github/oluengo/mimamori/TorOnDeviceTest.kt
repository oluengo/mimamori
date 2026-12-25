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
import io.github.oluengo.mimamori.tor.Onion
import io.github.oluengo.mimamori.tor.Tor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * Everything a person does who comes through Tor. Here the address is this same phone, without
 * Tor in between; with the argument `tor=yes` it is the real network, which may be slow.
 */
@RunWith(AndroidJUnit4::class)
class TorOnDeviceTest {
    @get:Rule val permissions: GrantPermissionRule =
        GrantPermissionRule.grant(Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS)

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val real = InstrumentationRegistry.getArguments().getString("tor") == "yes"
    private val store = Store(app)
    private val viewerKey = Keys.publicKey(store.privateKey(Mode.VIEWER)).hex()

    private fun onMain(action: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(action)

    private fun waitFor(what: String, seconds: Int = if (real) 180 else 40, condition: () -> Boolean) {
        val from = System.currentTimeMillis()
        repeat(seconds * 10) {
            if (condition()) {
                android.util.Log.i("Mimamori", "Tor test: $what in ${System.currentTimeMillis() - from} ms")
                return
            }
            Thread.sleep(100)
        }
        throw AssertionError("Timed out waiting for $what; camera: ${CameraService.state.value}, address: ${Onion.address.value}, tor: ${Tor.ready.value}")
    }

    @Before fun prepare() {
        Tor.pretend = !real
        store.mode = Mode.CAMERA
        store.cameraOn = true
        store.cameraName = "Salon"
        store.armed = false
        store.lines = 720
        store.viewers = emptyList()
        store.cameras = emptyList()
    }

    @After fun reset() {
        CameraService.stop(app)
        waitFor("the service to stop", 40) { !CameraService.state.value.running }
        store.mode = null
        store.pairTor = false
        store.viewers = emptyList()
        store.cameras = emptyList()
        Thread.sleep(500)
        Tor.pretend = false
    }

    @Test fun somebodyLinksAndWatches() {
        ActivityScenario.launch(MainActivity::class.java).use { waitFor("the service", 40) { CameraService.state.value.running } }

        lateinit var camera: CameraModel
        lateinit var viewer: ViewerModel
        onMain {
            camera = CameraModel(app).also { it.choose(true) }
            camera.start()
            viewer = ViewerModel(app)
        }
        waitFor("the address") { camera.state.value.qr != null }
        assertTrue(Onion.address.value!!.contains(".onion") && store.pairTor)
        assertTrue("${Tor.steps.value}", Tor.steps.value.any { it.text == R.string.tor_on })
        onMain { viewer.connect(camera.state.value.qr!!) }
        waitFor("the request") { camera.state.value.request != null }
        assertEquals((viewer.state.value as ViewerState.Waiting).code, camera.state.value.request!!.code)
        onMain { camera.approve(setOf(Permission.FULL)) }
        waitFor("the link") { viewer.state.value is ViewerState.Linked }
        assertTrue(store.viewers.single().tor && Tor.isOnion(store.cameras.single().relay))
        // The address stays without that screen.
        onMain { camera.stop() }
        assertNotNull(Onion.address.value)

        val pictures = AtomicInteger()
        lateinit var live: LiveModel
        onMain {
            live = LiveModel(app)
            live.screen = org.webrtc.VideoSink { pictures.incrementAndGet() }
            live.start(store.cameras.single())
        }
        waitFor("live video") { live.state.value.live && live.state.value.lines >= 360 }
        val remote = live.remote
        waitFor("the state") { remote.state.value.status != null && remote.state.value.clips != null }
        waitFor("the camera to count it") { CameraService.state.value.watching == 1 }
        pictures.set(0)
        Thread.sleep(5000)
        android.util.Log.i("Mimamori", "Tor test: ${pictures.get()} pictures in 5 s, ${live.state.value.lines} lines")
        assertTrue("${pictures.get()}", pictures.get() > 20)

        // Off screen, only the state; and back.
        onMain { live.show(false) }
        Thread.sleep(2500)
        pictures.set(0)
        Thread.sleep(2000)
        assertEquals(0, pictures.get())
        assertTrue(remote.state.value.connected)
        onMain { live.show(true) }
        waitFor("video back") { pictures.get() > 5 }

        // Orders and clips go the same way.
        onMain { remote.record(true) }
        waitFor("the recording") { remote.state.value.status!!.byHand }
        Thread.sleep(3000)
        val before = remote.state.value.clips!!.size
        onMain { remote.record(false) }
        waitFor("the clip") { remote.state.value.clips!!.size > before }
        val clip = remote.state.value.clips!!.first()
        val file = runBlocking { withTimeout(180_000) { CoroutineScope(Dispatchers.Main).async { remote.fetch(clip) }.await() } }
        assertEquals(clip.size, file!!.length())
        onMain { remote.delete(listOf(clip)) }

        // Back after leaving, and not after being removed.
        onMain { live.stop() }
        waitFor("the camera to rest") { CameraService.state.value.watching == 0 }
        onMain { live.start(store.cameras.single()) }
        waitFor("live video again") { live.state.value.live }
        store.viewers = store.viewers.map { it.copy(permissions = emptySet()) } + Peer("c6047f9441ed7d6d3045406e95c07cd85c778e4b8cef3ca7abac09b95c709ee5", "Other", tor = true)
        store.viewers = store.viewers.filter { it.pubkey != viewerKey }
        waitFor("the removed one to be shut out") { live.state.value.denied }
        onMain { live.stop() }
    }

    /** The whole app as a viewer, with the camera behind. */
    @Test fun changesTheWayOfSomebodyAlreadyLinked() {
        Tor.pretend = true
        val local = "ws://127.0.0.1:4869"
        store.viewers = listOf(Peer(viewerKey, "Me", permissions = setOf(Permission.FULL)))
        ActivityScenario.launch(MainActivity::class.java).use { waitFor("the service", 40) { CameraService.state.value.relayUp } }
        store.updateAsked = true
        store.mode = Mode.VIEWER
        // It begins at an address that does not work, as if Tailscale was missing, and goes back.
        store.cameras = listOf(Peer(Keys.publicKey(store.privateKey(Mode.CAMERA)).hex(), "Salon", "ws://127.0.0.1:9", other = local))
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("the address that works", 60) { store.cameras.single().run { relay == local && other.isEmpty() } && CameraService.state.value.watching == 1 }

            lateinit var people: CameraModel
            onMain {
                people = CameraModel(app)
                people.change(store.viewers.single().copy(tor = true))
            }
            assertTrue(store.viewers.single().move != 0L)
            waitFor("the viewer to come through Tor", 60) { Tor.isOnion(store.cameras.single().relay) && store.viewers.single().run { tor && move == 0L } }
            waitFor("the live view there", 40) { CameraService.state.value.watching == 1 && store.cameras.single().other.isEmpty() }

            // Back to Tailscale, which this phone does not have: it waits, and what there was still works.
            onMain { people.change(store.viewers.single().copy(tor = false)) }
            Thread.sleep(6000)
            assertTrue(store.viewers.single().move != 0L && Tor.isOnion(store.cameras.single().relay))
            assertEquals(1, CameraService.state.value.watching)
        }
    }

    @Test fun strangersGetNothing() {
        Tor.pretend = true
        store.viewers = listOf(Peer("c6047f9441ed7d6d3045406e95c07cd85c778e4b8cef3ca7abac09b95c709ee5", "Other", tor = true))
        ActivityScenario.launch(MainActivity::class.java).use { waitFor("the address", 40) { Onion.address.value != null } }
        val camera = Peer(Keys.publicKey(store.privateKey(Mode.CAMERA)).hex(), "Salon", "ws://" + Onion.address.value)
        lateinit var live: LiveModel
        onMain { live = LiveModel(app).also { it.start(camera) } }
        waitFor("the refusal", 40) { live.state.value.denied }
        assertTrue(live.remote.state.value.status == null)
        onMain { live.stop() }
    }
}

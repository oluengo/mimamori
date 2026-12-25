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
import io.github.oluengo.mimamori.nostr.Net
import io.github.oluengo.mimamori.nostr.hex
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The master manages people from its phone; nobody else can. Needs ci/relay.mjs. */
@RunWith(AndroidJUnit4::class)
class MasterOnDeviceTest {
    @get:Rule val permissions: GrantPermissionRule =
        GrantPermissionRule.grant(Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS)

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val store = Store(app)
    private val url = "ws://127.0.0.1:4869"
    private val cameraKey = Keys.publicKey(store.privateKey(Mode.CAMERA))
    private val me = Peer(Keys.publicKey(store.privateKey(Mode.VIEWER)).hex(), "Me", permissions = setOf(Permission.FULL))
    private val anna = Peer("c6047f9441ed7d6d3045406e95c07cd85c778e4b8cef3ca7abac09b95c709ee5", "Anna", permissions = setOf(Permission.FULL))

    private fun onMain(action: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(action)

    private fun waitFor(what: String, seconds: Int = 40, condition: () -> Boolean) {
        repeat(seconds * 10) {
            if (condition()) return
            Thread.sleep(100)
        }
        throw AssertionError("Timed out waiting for $what; people: ${store.viewers}")
    }

    @Before fun link() {
        store.mode = Mode.CAMERA
        store.cameraOn = true
        store.armed = false
        store.pairTor = false
        store.viewers = listOf(me, anna)
    }

    @After fun reset() {
        CameraService.stop(app)
        waitFor("the service to stop") { !CameraService.state.value.running }
        store.mode = null
        store.viewers = emptyList()
    }

    @Test fun managesPeopleFromAfar() {
        ActivityScenario.launch(MainActivity::class.java).use { waitFor("the service") { CameraService.state.value.relayUp } }
        lateinit var viewer: LiveModel
        onMain { viewer = LiveModel(app).also { it.start(Peer(cameraKey.hex(), "Camera", url)) } }
        val remote = viewer.remote
        waitFor("the controls") { remote.state.value.connected && remote.state.value.status != null && remote.state.value.people?.size == 2 }

        // Full control is not enough.
        assertFalse(remote.state.value.status!!.master)
        onMain {
            remote.remove(anna)
            remote.change(anna.copy(name = "Other", permissions = emptySet()))
            remote.link(true)
        }
        Thread.sleep(2500)
        assertEquals(listOf(me, anna), store.viewers)
        assertNull(remote.state.value.linking)

        lateinit var here: CameraModel
        onMain {
            here = CameraModel(app)
            here.chooseMaster(me)
        }
        waitFor("being the master") { remote.state.value.status!!.master }
        onMain { remote.change(anna.copy(name = "Ana", permissions = setOf(Permission.CLIPS))) }
        waitFor("the change") { store.viewers.last().run { name == "Ana" && permissions == setOf(Permission.CLIPS) } }
        waitFor("the change here") { remote.state.value.people?.last()?.name == "Ana" }

        // Somebody new asks, and is accepted from here.
        onMain { remote.link(true, false) }
        waitFor("the door open") { remote.state.value.linking != null }
        val key = Keys.generate()
        val nonce = "07".repeat(16)
        waitFor("the request") {
            runBlocking { Net.publish(listOf(url), Pairing.seal(key, cameraKey, Message(Pairing.REQUEST, nonce, "Papa"))) }
            remote.state.value.linking?.request != null
        }
        val request = remote.state.value.linking!!.request!!
        assertEquals("Papa" to Pairing.code(cameraKey, Keys.publicKey(key), nonce), request.name to request.code)
        // An answer to another request does nothing.
        onMain { remote.answer(request.copy(nonce = "08".repeat(16)), setOf(Permission.FULL)) }
        Thread.sleep(1000)
        assertEquals(2, store.viewers.size)
        onMain { remote.answer(request, setOf(Permission.WATCH)) }
        waitFor("the new person") { store.viewers.any { it.pubkey == Keys.publicKey(key).hex() && it.permissions == setOf(Permission.WATCH) && !it.master } }
        onMain { remote.link(false) }

        // It cannot leave the camera without itself, and the camera can.
        onMain {
            remote.remove(me)
            remote.remove(anna)
        }
        waitFor("one less") { store.viewers.size == 2 }
        assertTrue(store.viewers.isMaster(me.pubkey))
        onMain { here.remove(me) }
        waitFor("the master to be out") { viewer.state.value.denied }
        onMain { viewer.stop() }
    }
}

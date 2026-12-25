package io.github.oluengo.mimamori

import android.Manifest
import android.app.Application
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import io.github.oluengo.mimamori.account.Snapshot
import io.github.oluengo.mimamori.account.Vault
import io.github.oluengo.mimamori.nostr.Event
import io.github.oluengo.mimamori.nostr.Keys
import io.github.oluengo.mimamori.nostr.Net
import io.github.oluengo.mimamori.nostr.Nip44
import io.github.oluengo.mimamori.nostr.hex
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The camera's side of web/test/e2e.mjs, which drives a browser outside the emulator. */
@RunWith(AndroidJUnit4::class)
class WebViewerOnDeviceTest {
    @get:Rule val permissions: GrantPermissionRule =
        GrantPermissionRule.grant(Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS)

    /** Not the one the camera uses as its own. */
    private val public = "ws://127.0.0.1:4870"
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val store = Store(app)
    private val relays = Net.defaults
    private lateinit var pairing: CameraModel

    private fun onMain(action: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(action)

    private fun waitFor(what: String, seconds: Int = 120, condition: () -> Boolean) {
        repeat(seconds * 10) {
            if (condition()) return
            Thread.sleep(100)
        }
        throw AssertionError("Timed out waiting for $what; camera: ${CameraService.state.value}")
    }

    @After fun reset() {
        Net.defaults = relays
        CameraService.stop(app)
        waitFor("the service to stop") { !CameraService.state.value.running }
        store.web = false
        store.armed = false
        store.mode = null
        store.viewers = emptyList()
    }

    @Test fun aBrowserUsesTheCamera() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("web") == "yes")
        Net.defaults = listOf(public)
        store.mode = Mode.CAMERA
        store.cameraOn = true
        store.armed = false
        store.web = true
        store.viewers = emptyList()
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("the service") { CameraService.state.value.relayUp }
        }
        onMain { pairing = CameraModel(app).also { it.start() } }

        val user = ByteArray(32) { 5 }
        val userPubkey = Keys.publicKey(user)
        val camera = Peer(Keys.publicKey(store.privateKey(Mode.CAMERA)).hex(), "Salon", "ws://100.64.0.1:4869")
        val copy = Vault.lock(Snapshot(listOf(camera), emptyMap(), "LIGHT", "BLUE").toString(), Vault.key("secreto12"))
        val content = Nip44.encrypt(copy, Nip44.conversationKey(user, userPubkey))
        assertEquals(1, runBlocking { Net.publish(listOf(public), Event.create(user, 30078, listOf(listOf("d", "mimamori-backup")), content)) })

        waitFor("the browser to ask") { pairing.state.value.request != null }
        assertEquals(true, pairing.state.value.request!!.name.startsWith("Chrome"))
        // As a person would: with time for the number to be read on the other side.
        Thread.sleep(3000)
        onMain { pairing.approve(setOf(Permission.FULL)) }
        waitFor("the browser to watch") { CameraService.state.value.watching == 1 }
        waitFor("a recording") { CameraService.state.value.recording }
        val before = CameraService.state.value.clips
        waitFor("its clip") { CameraService.state.value.clips == before + 1 }
        waitFor("the browser to delete it") { CameraService.state.value.clips == before }
        waitFor("the browser to come back and keep watch") { store.armed }
        Thread.sleep(3000)
        onMain { pairing.stop() }
    }
}

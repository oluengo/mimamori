package io.github.oluengo.mimamori

import android.Manifest
import android.app.Application
import android.content.Intent
import android.net.VpnService
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import io.github.oluengo.mimamori.live.LiveModel
import io.github.oluengo.mimamori.live.WebRtc
import io.github.oluengo.mimamori.nostr.Keys
import io.github.oluengo.mimamori.nostr.hex
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Live view with only the address of a VPN set up like Tailscale's (see TestVpn). */
@RunWith(AndroidJUnit4::class)
class TailscaleOnDeviceTest {
    @get:Rule val permissions: GrantPermissionRule =
        GrantPermissionRule.grant(Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS)

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val store = Store(app)
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun waitFor(what: String, condition: () -> Boolean) {
        repeat(600) {
            if (condition()) return
            Thread.sleep(100)
        }
        throw AssertionError("Timed out waiting for $what")
    }

    @After fun reset() {
        WebRtc.onlyTailscale = false
        ActivityScenario.launch(MainActivity::class.java).use {
            app.startService(Intent(app, TestVpn::class.java).setAction(TestVpn.STOP))
            waitFor("the VPN to stop") { Tailscale.address() == null }
        }
        CameraService.stop(app)
        waitFor("everything to stop") { !CameraService.state.value.running }
        store.mode = null
        store.viewers = emptyList()
    }

    @Test fun videoGoesThroughTheVpn() {
        instrumentation.uiAutomation.executeShellCommand("appops set ${app.packageName} ACTIVATE_VPN allow").close()
        waitFor("permission for the VPN") { VpnService.prepare(app) == null }
        assertNull(Tailscale.address())
        WebRtc.onlyTailscale = true
        store.mode = Mode.CAMERA
        store.cameraOn = true
        store.viewers = listOf(Peer(Keys.publicKey(store.privateKey(Mode.VIEWER)).hex(), "Viewer"))
        ActivityScenario.launch(MainActivity::class.java).use {
            app.startService(Intent(app, TestVpn::class.java))
            waitFor("the VPN") { Tailscale.address() != null }
            waitFor("the service") { CameraService.state.value.relayUp }
        }
        lateinit var viewer: LiveModel
        val camera = Peer(Keys.publicKey(store.privateKey(Mode.CAMERA)).hex(), "Camera", "ws://127.0.0.1:4869")
        instrumentation.runOnMainSync { viewer = LiveModel(app).also { it.start(camera) } }
        waitFor("live video") { viewer.state.value.live }
        instrumentation.runOnMainSync { viewer.stop() }
    }
}

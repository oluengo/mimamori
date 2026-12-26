package io.github.oluengo.mimamori

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.service.notification.StatusBarNotification
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import io.github.oluengo.mimamori.nostr.Keys
import io.github.oluengo.mimamori.nostr.hex
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Movement at the camera ends as a notification on the viewer's phone; here both are the same. Needs ci/relay.mjs. */
@RunWith(AndroidJUnit4::class)
class NotifyOnDeviceTest {
    @get:Rule val permissions: GrantPermissionRule =
        GrantPermissionRule.grant(Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS)

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val store = Store(app)
    private val viewerKey = Keys.publicKey(store.privateKey(Mode.VIEWER)).hex()
    private val cameraKey = Keys.publicKey(store.privateKey(Mode.CAMERA)).hex()
    private val notifications = app.getSystemService(NotificationManager::class.java)

    private fun onMain(action: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(action)

    private fun waitFor(what: String, seconds: Int = 60, condition: () -> Boolean) {
        repeat(seconds * 10) {
            if (condition()) return
            Thread.sleep(100)
        }
        throw AssertionError("Timed out waiting for $what; camera: ${CameraService.state.value}, connected: ${ViewerService.connected.value}")
    }

    private fun shown(): StatusBarNotification? = notifications.activeNotifications.find { it.id == ViewerService.MOTION_ID && it.tag == cameraKey }

    @Before fun link() {
        store.mode = Mode.CAMERA
        store.cameraOn = true
        store.cameraName = "Salon"
        store.armed = false
        store.notify = false
        store.viewers = listOf(Peer(viewerKey, "Viewer", permissions = setOf(Permission.CLIPS)))
        store.cameras = listOf(Peer(cameraKey, "Salon", "ws://127.0.0.1:4869"))
    }

    @After fun reset() {
        store.notify = false
        ViewerService.update(app)
        CameraService.stop(app)
        waitFor("the services to stop") { !CameraService.state.value.running && ViewerService.connected.value.isEmpty() }
        notifications.cancelAll()
        store.armed = false
        store.mode = null
        store.viewers = emptyList()
        store.cameras = emptyList()
        MainActivity.toShow.value = null
    }

    @Test fun movementEndsAsANotification() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("the camera") { CameraService.state.value.relayUp }
            // From here on, this phone is also the viewer.
            store.mode = Mode.VIEWER
            store.notify = true
            onMain { ViewerService.update(app) }
            waitFor("the camera to know") { ViewerService.connected.value == setOf(cameraKey) && store.viewers.single().notify }
        }
        // The app is closed: only the services are left.
        assertNull(shown())
        onMain { ViewerService.tryIt() }
        assertEquals(NoticeTest.WAITING, ViewerService.test.value)
        waitFor("the test") { ViewerService.test.value == NoticeTest.ARRIVED }
        waitFor("its notification") { notifications.activeNotifications.any { it.id == ViewerService.TEST_ID } }
        assertNull(shown())
        val before = System.currentTimeMillis()
        onMain {
            CameraService.current!!.setArmed(true)
            CameraService.current!!.recorder.motion()
        }
        waitFor("the notification") { shown() != null }
        val notification = shown()!!.notification
        assertEquals(app.getString(R.string.motion_in, "Salon"), notification.extras.getString("android.title"))
        assertTrue(notification.`when` in before - 1000..System.currentTimeMillis())

        // Answered, so it is not repeated; and another movement so soon does not count.
        notifications.cancelAll()
        Thread.sleep(35_000)
        assertNull(shown())

        // Turned off, the camera stops telling.
        store.notify = false
        onMain { ViewerService.update(app) }
        waitFor("the camera to forget it") { !store.viewers.single().notify }
        assertFalse(ViewerService.connected.value.contains(cameraKey))
    }
}

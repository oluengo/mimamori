package io.github.oluengo.mimamori

import android.Manifest
import android.app.Application
import android.content.Context
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import io.github.oluengo.mimamori.update.Updater
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import kotlin.concurrent.thread

/** The order of the settings, looking for updates by hand, and the question of the first time. */
@RunWith(AndroidJUnit4::class)
class SettingsOnDeviceTest {
    @get:Rule val permissions: GrantPermissionRule =
        GrantPermissionRule.grant(Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS)

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val store = Store(app)
    private val ui get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val github = Updater.address
    private val prefs = app.getSharedPreferences("mimamori", Context.MODE_PRIVATE)

    @Before fun prepare() {
        store.viewers = listOf(Peer("c6047f9441ed7d6d3045406e95c07cd85c778e4b8cef3ca7abac09b95c709ee5", "Anna", permissions = setOf(Permission.WATCH)))
        store.cameras = listOf(Peer("79be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798", "Salon", "ws://127.0.0.1:4869"))
        store.cameraOn = false
        store.updateAsked = true
        store.ownOpen = false
        store.autoUpdate = false
        Updater.turnedOff(store)
    }

    @After fun reset() {
        Updater.address = github
        Updater.turnedOff(store)
        store.mode = null
        store.viewers = emptyList()
        store.cameras = emptyList()
        store.cameraOn = true
        store.updateAsked = true
        store.autoUpdate = false
    }

    private fun nodes(): List<AccessibilityNodeInfo> {
        val all = mutableListOf<AccessibilityNodeInfo>()
        fun add(node: AccessibilityNodeInfo?) {
            node ?: return
            all += node
            for (i in 0 until node.childCount) add(node.getChild(i))
        }
        // What was on screen before scrolling stays in its memory otherwise.
        if (Build.VERSION.SDK_INT >= 34) ui.clearCache()
        add(ui.rootInActiveWindow)
        return all
    }

    private fun AccessibilityNodeInfo.says() = text?.toString() ?: contentDescription?.toString()

    private fun text(id: Int, vararg values: Any) = app.getString(id, *values)

    private fun isThere(text: String) = nodes().any { it.says() == text }

    private fun see(text: String, seconds: Int = 20) {
        repeat(seconds * 5) {
            if (isThere(text)) return
            Thread.sleep(200)
        }
        throw AssertionError("Not on screen: $text; there is ${nodes().mapNotNull { it.says() }}")
    }

    private fun scroll() {
        val size = app.resources.displayMetrics
        ui.executeShellCommand("input swipe ${size.widthPixels / 2} ${size.heightPixels * 3 / 4} ${size.widthPixels / 2} ${size.heightPixels / 4} 300").close()
        Thread.sleep(1500)
    }

    private fun tap(text: String) {
        repeat(6) {
            var node = nodes().firstOrNull { it.says() == text }
            while (node != null && !node.isClickable) node = node.parent
            if (node != null) {
                node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                Thread.sleep(700)
                return
            }
            scroll()
        }
        throw AssertionError("Nothing to tap: $text; there is ${nodes().mapNotNull { it.says() }}")
    }

    /** Titles in the order they are shown, from top to bottom. */
    private fun order(titles: List<Int>): List<String> {
        val wanted = titles.map { text(it) }
        val seen = linkedSetOf<String>()
        repeat(4) {
            seen += nodes().mapNotNull { it.says() }.filter { it in wanted }
            scroll()
        }
        return seen.toList()
    }

    private val common = listOf(R.string.general, R.string.nostr, R.string.updates, R.string.privacy, R.string.about)

    @Test fun cameraSettingsAreInOrder() {
        store.mode = Mode.CAMERA
        val titles = listOf(R.string.mode_camera, R.string.alerts, R.string.recordings, R.string.people, R.string.web_viewer) + common
        ActivityScenario.launch(MainActivity::class.java).use {
            see(text(R.string.tab_settings))
            tap(text(R.string.tab_settings))
            // Folded, and it says what there is inside.
            val header = (listOf(R.string.app_name) + titles.take(5)).joinToString(" · ") { text(it) }
            see(header)
            assertFalse(isThere(text(R.string.recordings)))
            tap(header)
            see(text(R.string.recordings))
            assertTrue(store.ownOpen)
            assertEquals(titles.map { text(it) }, order(titles))
        }
    }

    @Test fun viewerSettingsAreInOrder() {
        store.mode = Mode.VIEWER
        val titles = listOf(R.string.cameras, R.string.alerts, R.string.people, R.string.web_viewer) + common
        ActivityScenario.launch(MainActivity::class.java).use {
            see(text(R.string.tab_settings))
            tap(text(R.string.tab_settings))
            // Folded, and it says what there is inside.
            val header = (listOf(R.string.app_name) + titles.take(4)).joinToString(" · ") { text(it) }
            see(header)
            assertFalse(isThere(text(R.string.cameras)))
            tap(header)
            see(text(R.string.cameras))
            assertTrue(store.ownOpen)
            assertEquals(titles.map { text(it) }, order(titles))
            for (title in listOf(R.string.privacy, R.string.general, R.string.nostr, R.string.updates)) {
                tap(text(title))
                see(text(R.string.back))
                tap(text(R.string.back))
            }
        }
    }

    /** What GitHub would answer. */
    private fun serve(json: String): ServerSocket {
        val server = ServerSocket(0)
        thread(isDaemon = true) {
            runCatching {
                while (true) server.accept().use { socket ->
                    val reader = socket.getInputStream().bufferedReader()
                    while (reader.readLine().isNotEmpty()) Unit
                    val body = json.toByteArray()
                    socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray() + body)
                }
            }
        }
        Updater.address = "http://127.0.0.1:${server.localPort}/"
        return server
    }

    private fun release(version: String) =
        """{"tag_name":"v$version","draft":false,"assets":[{"browser_download_url":"https://github.com/oluengo/mimamori/releases/download/v$version/mimamori-$version.apk"}]}"""

    @Test fun looksForUpdatesByHandWithTheNoticeOff() {
        store.mode = Mode.VIEWER
        ActivityScenario.launch(MainActivity::class.java).use {
            see(text(R.string.tab_settings))
            tap(text(R.string.tab_settings))
            tap(text(R.string.updates))
            see(text(R.string.update_note))
            assertFalse(store.autoUpdate)

            serve("[${release(BuildConfig.VERSION_NAME)},${release("0.1.0")}]").use {
                tap(text(R.string.look_now))
                see(text(R.string.up_to_date, BuildConfig.VERSION_NAME))
            }
            // Nobody listens there any more.
            tap(text(R.string.look_now))
            see(text(R.string.look_failed))
            serve("[${release(BuildConfig.VERSION_NAME)},${release("99.0.0")}]").use {
                tap(text(R.string.look_now))
                see(text(R.string.update_found, "99.0.0"))
                see(text(R.string.update))
            }
            assertFalse(store.autoUpdate)
        }
    }

    @Test fun asksOnceAboutUpdates() {
        store.mode = Mode.VIEWER
        store.updateAsked = false
        ActivityScenario.launch(MainActivity::class.java).use {
            see(text(R.string.ask_update_tell))
            tap(text(R.string.yes))
            assertTrue(store.autoUpdate && store.updateAsked)
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            see(text(R.string.tab_settings))
            assertFalse(isThere(text(R.string.ask_update_tell)))
        }
        store.mode = Mode.CAMERA
        store.updateAsked = false
        store.autoUpdate = false
        ActivityScenario.launch(MainActivity::class.java).use {
            see(text(R.string.ask_update_alone))
            tap(text(R.string.no))
            assertTrue(!store.autoUpdate && store.updateAsked)
        }
    }

    @Test fun whoHadUpdatesOnKeepsThem() {
        fun settled(before: Boolean?): Pair<Boolean, Boolean> {
            prefs.edit().remove("auto_update_settled").remove("update_asked").remove("auto_update").commit()
            if (before != null) prefs.edit().putBoolean("auto_update", before).commit()
            store.settleUpdates()
            return store.autoUpdate to store.updateAsked
        }
        store.mode = Mode.VIEWER
        assertEquals("they were on without having touched it", true to true, settled(null))
        assertEquals(true to true, settled(true))
        assertEquals("turned off: asked once", false to false, settled(false))
    }
}

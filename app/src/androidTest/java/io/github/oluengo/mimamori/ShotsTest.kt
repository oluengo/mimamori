package io.github.oluengo.mimamori
import android.Manifest
import android.app.Application
import android.app.LocaleManager
import android.graphics.Bitmap
import android.os.LocaleList
import android.util.Base64
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import io.github.oluengo.mimamori.nostr.Keys
import io.github.oluengo.mimamori.nostr.Nip19
import io.github.oluengo.mimamori.nostr.hex
import org.junit.Rule
import org.junit.Test
class ShotsTest {
    @get:Rule val p: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS)
    private val ui get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private fun demo(x: String) { ui.executeShellCommand("am broadcast -a com.android.systemui.demo -e command $x").close(); Thread.sleep(300) }
    private fun shot(name: String) {
        ui.executeShellCommand("settings put global sysui_demo_allowed 1").close(); demo("enter"); demo("clock -e hhmm 1000"); demo("notifications -e visible false"); demo("battery -e level 100 -e plugged false"); demo("network -e wifi show -e level 4"); Thread.sleep(700)
        val b = ui.takeScreenshot()
        val s = Bitmap.createScaledBitmap(b.copy(Bitmap.Config.ARGB_8888, false), 900, 900 * b.height / b.width, true)
        val o = java.io.ByteArrayOutputStream(); s.compress(Bitmap.CompressFormat.JPEG, 88, o)
        Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP).chunked(3000).forEachIndexed { i, c -> Log.i("SHOT", "$name:$i:$c"); Thread.sleep(5) }
    }
    private fun desc(text: String) = tap(text)
    private fun tap(text: String) {
        fun find(n: android.view.accessibility.AccessibilityNodeInfo?): android.graphics.Rect? {
            if (n == null) return null
            if (n.text?.toString() == text || n.contentDescription?.toString() == text) return android.graphics.Rect().also(n::getBoundsInScreen)
            for (i in 0 until n.childCount) find(n.getChild(i))?.let { return it }
            return null
        }
        ui.clearCache()
        val r = find(ui.rootInActiveWindow) ?: ui.windows.firstNotNullOfOrNull { find(it.root) }
        if (r == null) { Log.i("SHOT", "missing $text"); return }
        ui.executeShellCommand("input tap ${r.centerX()} ${r.centerY()}").close(); Thread.sleep(2500)
    }
    private fun main(a: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(a)
    private fun wait(what: String, s: Int = 60, c: () -> Boolean) { repeat(s * 5) { if (c()) return; Thread.sleep(200) }; Log.i("SHOT", "missing $what") }
    @Test fun shots() {
        val app = ApplicationProvider.getApplicationContext<Application>(); val store = Store(app)
        app.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags("en")
        val me = Keys.publicKey(store.privateKey(Mode.VIEWER)).hex()
        val cam = Peer(Keys.publicKey(store.privateKey(Mode.CAMERA)).hex(), "Living room", "ws://127.0.0.1:4869")
        store.settleUpdates(); store.updateAsked = true; store.lines = 720
        store.theme = io.github.oluengo.mimamori.ui.Theme.LIGHT; store.armed = false; store.ownOpen = true; store.pairTor = true
        store.mode = Mode.CAMERA; store.cameraOn = true; store.cameraName = "Living room"
        store.viewers = listOf(Peer(me, "Anna", permissions = setOf(Permission.FULL)),
            Peer("79be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798", "Dad", permissions = setOf(Permission.WATCH, Permission.CLIPS), tor = true),
            Peer("c6047f9441ed7d6d3045406e95c07cd85c778e4b8cef3ca7abac09b95c709ee5", "Chrome on the laptop", permissions = emptySet(), web = true))
        ActivityScenario.launch(MainActivity::class.java).use {
            wait("service") { CameraService.state.value.relayUp }
            lateinit var v: io.github.oluengo.mimamori.live.LiveModel
            main { v = io.github.oluengo.mimamori.live.LiveModel(app).also { it.start(cam) } }
            wait("controls") { v.state.value.live && v.remote.state.value.status != null }
            repeat(2) { main { v.remote.record(true) }; Thread.sleep(12000); main { v.remote.record(false) }; Thread.sleep(4000) }
            main { v.remote.set("armed", true) }; Thread.sleep(8000)
            main { CameraService.current!!.recorder.motion() }; Thread.sleep(2000)
            shot("c1camera")
            main { v.remote.set("armed", false) }; Thread.sleep(3000)
            if (CameraService.state.value.recording) main { v.remote.record(false) }
            wait("end of clip", 40) { !CameraService.state.value.recording }
            main { v.remote.set("armed", true) }; Thread.sleep(700); shot("c2camera")
            main { v.stop() }
            tap("Settings"); shot("c3settings"); tap("People and permissions"); shot("c4people"); tap("Choose Anna"); shot("c5master"); tap("Add somebody"); Thread.sleep(3000); shot("c6add"); tap("Tailscale"); shot("c7add")
        }
        store.mode = Mode.VIEWER; store.cameras = listOf(cam); store.notify = false
        ActivityScenario.launch(MainActivity::class.java).use {
            wait("watching") { CameraService.state.value.watching > 0 }
            Thread.sleep(4000); tap("Not now"); Thread.sleep(3000); shot("d1live")
            tap("Clips"); Thread.sleep(8000); shot("d3clips"); tap("Settings"); shot("d4settings")
        }
        store.mode = null; CameraService.stop(app); Thread.sleep(2000)
        ActivityScenario.launch(MainActivity::class.java).use { Thread.sleep(2500); shot("e1mode") }
        store.cameras = emptyList(); store.viewers = emptyList()
    }
}

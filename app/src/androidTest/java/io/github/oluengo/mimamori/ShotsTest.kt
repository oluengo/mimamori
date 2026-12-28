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
        app.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags("es")
        store.settleUpdates(); store.updateAsked = true; store.theme = io.github.oluengo.mimamori.ui.Theme.LIGHT; store.ownOpen = false
        store.mode = null; store.viewers = emptyList()
        ActivityScenario.launch(MainActivity::class.java).use { Thread.sleep(3000); shot("a1mode") }
        store.mode = Mode.CAMERA; store.cameraOn = true; store.cameraName = "Salón"; store.pairTor = false
        store.viewers = listOf(Peer("79be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798", "Oscar", permissions = setOf(Permission.FULL), tor = true))
        ActivityScenario.launch(MainActivity::class.java).use {
            wait("tor") { io.github.oluengo.mimamori.tor.CameraOnion.address.value != null }; Thread.sleep(2000); shot("a2camera")
            tap("Ajustes"); tap("Privacidad"); shot("a4privacy"); ui.executeShellCommand("input keyevent 4").close(); Thread.sleep(1500)
            tap("Mimamori"); tap("Personas y permisos"); tap("Añadir a alguien"); tap("Tailscale"); shot("a3add")
        }
        store.viewers = emptyList(); store.mode = null; CameraService.stop(app)
    }
}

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
    private fun shot(name: String) {
        val b = ui.takeScreenshot()
        val s = Bitmap.createScaledBitmap(b.copy(Bitmap.Config.ARGB_8888, false), 400, 400 * b.height / b.width, true)
        val o = java.io.ByteArrayOutputStream(); s.compress(Bitmap.CompressFormat.JPEG, 80, o)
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
    @Test fun shots() {
        val app = ApplicationProvider.getApplicationContext<Application>(); val store = Store(app)
        app.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags("es")
        val me = Keys.publicKey(store.privateKey(Mode.VIEWER)).hex()
        val cam = Peer(Keys.publicKey(store.privateKey(Mode.CAMERA)).hex(), "Salón", "ws://127.0.0.1:4869")
        val other = "79be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798"
        fun up() { ui.executeShellCommand("input swipe 160 500 160 100 300").close(); Thread.sleep(2000); ui.clearCache() }
        store.settleUpdates(); store.updateAsked = true
        store.theme = io.github.oluengo.mimamori.ui.Theme.LIGHT; store.armed = false; store.ownOpen = true; store.notify = false; store.pairTor = false
        store.mode = Mode.CAMERA; store.cameraOn = true; store.cameraName = "Salón"
        store.updateAsked = true; store.offerNotify = false
        store.viewers = listOf(Peer(me, "Oscar", permissions = setOf(Permission.FULL)))
        val clips = io.github.oluengo.mimamori.clips.ClipStore(app).apply { load() }
        val v = java.io.File(app.cacheDir, "v.mp4")
        repeat(4) { v.writeBytes(ByteArray(3_000_000)); clips.add(v, System.currentTimeMillis() - it * 5 * 3600_000L, 20_000, false) }
        io.github.oluengo.mimamori.clips.Gallery.fails = true
        repeat(2) { v.writeBytes(ByteArray(3_000_000)); clips.add(v, System.currentTimeMillis() - 1000 - it * 1000, 20_000, false) }
        val fill = java.io.File(app.filesDir, "filler")
        val free = android.os.StatFs(android.os.Environment.getExternalStorageDirectory().path).availableBytes
        java.io.RandomAccessFile(fill, "rw").use { android.system.Os.posix_fallocate(it.fd, 0, free - 800_000_000) }
        ActivityScenario.launch(MainActivity::class.java).use { Thread.sleep(5000); shot("a1home") }
        store.mode = Mode.VIEWER; store.cameras = listOf(cam)
        ActivityScenario.launch(MainActivity::class.java).use {
            repeat(40) { if (CameraService.state.value.watching == 0) Thread.sleep(500) }
            Thread.sleep(4000); shot("a2live"); tap("Clips"); shot("a3clips"); store.theme = io.github.oluengo.mimamori.ui.Theme.DARK
        }
        ActivityScenario.launch(MainActivity::class.java).use { Thread.sleep(6000); tap("Clips"); shot("a4dark") }
        io.github.oluengo.mimamori.clips.Gallery.fails = false; fill.delete()
        store.cameras = emptyList(); store.viewers = emptyList(); CameraService.stop(app); store.mode = null
    }
}

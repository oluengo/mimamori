package io.github.oluengo.mimamori

import android.Manifest
import android.app.Application
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import io.github.oluengo.mimamori.account.AccountModel
import io.github.oluengo.mimamori.live.LiveModel
import io.github.oluengo.mimamori.nostr.Event
import io.github.oluengo.mimamori.nostr.GiftWrap
import io.github.oluengo.mimamori.nostr.Keys
import io.github.oluengo.mimamori.nostr.Net
import io.github.oluengo.mimamori.nostr.Nip44
import io.github.oluengo.mimamori.nostr.Relay
import io.github.oluengo.mimamori.nostr.hex
import io.github.oluengo.mimamori.nostr.unhex
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The account, with a bunker made here: entering, backup with and without password, and alerts. Needs ci/relay.mjs. */
@RunWith(AndroidJUnit4::class)
class AccountOnDeviceTest {
    @get:Rule val permissions: GrantPermissionRule =
        GrantPermissionRule.grant(Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS)

    private val url = "ws://127.0.0.1:4869"
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val store = Store(app)
    private val user = Keys.generate()
    private val userPubkey = Keys.publicKey(user).hex()
    private val publicRelays = Net.defaults
    private lateinit var bunker: Relay

    private fun onMain(action: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(action)

    private fun waitFor(what: String, seconds: Int = 60, condition: () -> Boolean) {
        repeat(seconds * 10) {
            if (condition()) return
            Thread.sleep(100)
        }
        throw AssertionError("Timed out waiting for $what")
    }

    @Before fun prepare() {
        Net.defaults = listOf(url)
        store.cameras = emptyList()
        val filter = JsonObject(
            mapOf("kinds" to JsonArray(listOf(JsonPrimitive(24133))), "#p" to JsonArray(listOf(JsonPrimitive(userPubkey)))),
        )
        bunker = Relay(url, user, filter, onConnected = {}, onResult = { _, _, _ -> }, onEvent = ::answer).also { it.open() }
    }

    private fun answer(request: Event) {
        val shared = Nip44.conversationKey(user, request.pubkey.unhex())
        val self = Nip44.conversationKey(user, userPubkey.unhex())
        val order = Json.parseToJsonElement(Nip44.decrypt(request.content, shared)).jsonObject
        val values = order.getValue("params").jsonArray.map { it.jsonPrimitive.content }
        val result = when (order.getValue("method").jsonPrimitive.content) {
            "connect" -> values[1]
            "get_public_key" -> userPubkey
            "nip44_encrypt" -> Nip44.encrypt(values[1], self)
            "nip44_decrypt" -> Nip44.decrypt(values[1], self)
            else -> {
                val event = Json.parseToJsonElement(values[0]).jsonObject
                val tags = event.getValue("tags").jsonArray.map { tag -> tag.jsonArray.map { it.jsonPrimitive.content } }
                Event.create(user, 30078, tags, event.getValue("content").jsonPrimitive.content, event.getValue("created_at").jsonPrimitive.long).toJson().toString()
            }
        }
        val reply = JsonObject(mapOf("id" to order.getValue("id"), "result" to JsonPrimitive(result)))
        bunker.publish(Event.create(user, 24133, listOf(listOf("p", request.pubkey)), Nip44.encrypt(reply.toString(), shared)))
    }

    @After fun reset() {
        bunker.close()
        Net.defaults = publicRelays
        onMain { AccountModel(app).leave() }
        CameraService.stop(app)
        store.mode = null
        store.cameras = emptyList()
        store.viewers = emptyList()
    }

    private fun enter(): AccountModel {
        lateinit var model: AccountModel
        onMain { model = AccountModel(app).also { it.enterWithBunker("bunker://$userPubkey?relay=$url&secret=abc123") } }
        waitFor("the account: ${model.state.value}") { model.state.value.account?.pubkey == userPubkey && !model.state.value.busy }
        return model
    }

    @Test fun showsNameAndPicture() {
        // A picture of its own, served from here.
        val drawn = android.graphics.Bitmap.createBitmap(600, 600, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.RED) }
        val data = java.io.ByteArrayOutputStream().also { drawn.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        java.net.ServerSocket(0).use { server ->
            kotlin.concurrent.thread(isDaemon = true) {
                runCatching {
                    while (true) server.accept().use { socket ->
                        val reader = socket.getInputStream().bufferedReader()
                        while (reader.readLine().isNotEmpty()) Unit
                        socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: ${data.size}\r\nConnection: close\r\n\r\n".toByteArray() + data)
                    }
                }
            }
            val content = """{"name":"oscar","display_name":"Oscar","picture":"http://127.0.0.1:${server.localPort}/me.png"}"""
            runBlocking { assertEquals(1, Net.publish(listOf(url), Event.create(user, 0, emptyList(), content))) }
            val model = enter()
            waitFor("the profile") { model.state.value.profile?.name == "Oscar" }
            val image = runBlocking { model.state.value.profile!!.image(app) }!!
            assertTrue("${image.width}", image.width in 160..320 && image.getPixel(9, 9) == android.graphics.Color.RED)
            onMain { model.leave() }
            assertEquals(null, model.state.value.profile)
        }
    }

    @Test fun backsUpAndRestoresWithAPassword() {
        val salon = Peer("cd".repeat(32), "Salon", "ws://100.64.0.1:4869")
        val door = Peer("ef".repeat(32), "Door", "ws://100.64.0.2:4869")
        store.cameras = listOf(salon)
        val first = enter()
        waitFor("the first copy") { first.state.value.savedAt > 0 }

        // A change is saved by itself, and the password needs a new copy.
        store.cameras = listOf(salon, door)
        val before = first.state.value.savedAt
        onMain { first.tick() }
        waitFor("the change to be saved") { first.state.value.savedAt > before }
        val second = first.state.value.savedAt
        onMain { first.setPassword("correct horse") }
        waitFor("the copy with password") { first.state.value.savedAt > second && first.state.value.hasPassword }

        // Another phone.
        onMain { first.leave() }
        store.cameras = emptyList()
        val other = enter()
        waitFor("the copy to be found") { other.state.value.found != null }
        assertTrue(store.cameras.isEmpty())
        var restored = false
        onMain { other.restore { restored = true } }
        waitFor("the password to be asked") { other.state.value.asksPassword && !other.state.value.busy }
        onMain { other.unlock("wrong horse") { restored = true } }
        waitFor("the refusal") { other.state.value.error == R.string.wrong_password && !other.state.value.busy }
        assertFalse(restored)
        onMain { other.unlock("correct horse") { restored = true } }
        waitFor("the copy to be restored") { restored }
        assertEquals(listOf("Salon", "Door"), store.cameras.map { it.name })
        assertEquals(door.relay, store.cameras[1].relay)
    }

    /** Without network when something moves: the message goes out when it comes back. */
    @Test fun anAlertWaitsForTheNetwork() {
        val account = Keys.publicKey(Keys.generate()).hex()
        Net.defaults = listOf("ws://127.0.0.1:9")
        runBlocking {
            val back = kotlinx.coroutines.flow.MutableSharedFlow<Unit>()
            val sent = async(kotlinx.coroutines.Dispatchers.IO) { io.github.oluengo.mimamori.account.Alerts(Keys.generate()).insist(account, "Test", back, firstWait = 60_000) }
            kotlinx.coroutines.delay(3000)
            assertTrue(sent.isActive)
            Net.defaults = listOf(url)
            back.emit(Unit)
            assertTrue(kotlinx.coroutines.withTimeout(20_000) { sent.await() })
        }
    }

    @Test fun aClosedMessageRelayDoesNotStopThem() {
        val other = Keys.generate()
        val account = Keys.publicKey(other).hex()
        val lists = listOf(
            Event.create(other, 10050, listOf(listOf("relay", "ws://127.0.0.1:9")), ""),
            Event.create(other, 10002, listOf(listOf("r", url)), ""),
        )
        runBlocking {
            lists.forEach { assertEquals(1, Net.publish(listOf(url), it)) }
            val result = io.github.oluengo.mimamori.account.Alerts(Keys.generate()).send(account, "Test")
            assertEquals(io.github.oluengo.mimamori.account.Alerts.Result(true, listOf("ws://127.0.0.1:9")), result)
        }
    }

    @Test fun cameraSendsAlerts() {
        val viewerKey = Keys.publicKey(store.privateKey(Mode.VIEWER)).hex()
        val camera = Peer(Keys.publicKey(store.privateKey(Mode.CAMERA)).hex(), "Camera", url)
        store.mode = Mode.CAMERA
        store.cameraOn = true
        store.armed = false
        store.viewers = listOf(Peer(viewerKey, "Viewer", permissions = setOf(Permission.FULL)))
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("the service") { CameraService.state.value.relayUp }
        }
        lateinit var viewer: LiveModel
        onMain { viewer = LiveModel(app).also { it.start(camera) } }
        val remote = viewer.remote
        waitFor("the controls") { viewer.state.value.live && remote.state.value.status != null && remote.state.value.people?.size == 1 }
        onMain { remote.alerts(userPubkey) }
        waitFor("the account at the camera") { remote.state.value.status!!.alerts == userPubkey }
        onMain { remote.testAlert() }
        waitFor("the test alert") { remote.state.value.alertSent == true }
        assertEquals("", remote.state.value.alertRefused)

        onMain { remote.set("armed", true) }
        waitFor("keeping watch") { CameraService.state.value.armed }
        Thread.sleep(6000)
        onMain { CameraService.current!!.recorder.motion() }
        val filter = JsonObject(
            mapOf("kinds" to JsonArray(listOf(JsonPrimitive(1059))), "#p" to JsonArray(listOf(JsonPrimitive(userPubkey)))),
        )
        var texts = emptyList<String>()
        waitFor("the alert") {
            texts = runBlocking { Net.query(listOf(url), filter) }.orEmpty().mapNotNull { GiftWrap.open(it, user)?.content }
            texts.size == 2
        }
        assertTrue(texts.toString(), texts.all { store.cameraName in it })

        // People only count once accepted on the camera.
        val anna = Peer("ab".repeat(32), "Anna", permissions = setOf(Permission.WATCH))
        onMain { remote.copyFrom(io.github.oluengo.mimamori.account.CameraInfo(mapOf("lines" to "480"), listOf(anna))) }
        waitFor("the proposal") { CameraService.state.value.proposed == listOf(anna) }
        assertEquals(480, store.lines)
        assertEquals(1, store.viewers.size)
        onMain { CameraService.current!!.answerProposed(true) }
        waitFor("the people") { remote.state.value.people?.size == 2 }
        store.lines = 720
        store.armed = false
        onMain { viewer.stop() }
    }
}

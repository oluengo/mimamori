package io.github.oluengo.mimamori.nostr

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.net.URLDecoder
import java.net.URLEncoder

/** The user's Nostr account. Its private key stays in Amber or in the bunker: this app never has it. */
data class Account(
    val pubkey: String,
    /** The signer app, if it is Amber (NIP-55). */
    val signer: String? = null,
    /** Address of the bunker (NIP-46) and the key of this app for talking to it. */
    val bunker: String? = null,
    val clientKey: String? = null,
)

/** `bunker://<signer>?relay=…&secret=…` */
data class BunkerAddress(val signer: String, val relays: List<String>, val secret: String?) {
    fun withoutSecret() = "bunker://$signer?" + relays.joinToString("&") { "relay=" + URLEncoder.encode(it, "UTF-8") }

    companion object {
        fun parse(text: String): BunkerAddress? = runCatching {
            val rest = text.trim().also { require(it.startsWith("bunker://")) }.removePrefix("bunker://")
            val signer = Nip19.key(rest.substringBefore('?').trimEnd('/'))!!
            val values = rest.substringAfter('?', "").split('&').filter { '=' in it }
                .map { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            val relays = values.filter { it.first == "relay" && (it.second.startsWith("wss://") || it.second.startsWith("ws://")) }.map { it.second }
            require(relays.isNotEmpty())
            BunkerAddress(signer, relays.distinct().take(5), values.find { it.first == "secret" }?.second?.takeIf { it.isNotBlank() })
        }.getOrNull()
    }
}

/** Signs and encrypts with the user's account, through Amber or a bunker. Used from the main thread. */
class Signer(private val context: Context) {
    /** Something Amber has to ask the user; the screen opens [intent] and calls [finish]. */
    class Call(val intent: Intent, private val result: CompletableDeferred<Intent?> = CompletableDeferred()) {
        fun finish(data: Intent?) {
            result.complete(data)
        }

        suspend fun wait() = result.await()
    }

    private val _call = MutableStateFlow<Call?>(null)
    val call = _call.asStateFlow()

    /** Page where the bunker wants the user to approve. */
    private val _approval = MutableStateFlow<String?>(null)
    val approval = _approval.asStateFlow()

    fun approvalShown() {
        _approval.value = null
    }

    private val mutex = Mutex()

    fun hasAmber(): Boolean {
        val packages = context.packageManager
        val found = if (Build.VERSION.SDK_INT >= 33) {
            packages.queryIntentActivities(amber(""), PackageManager.ResolveInfoFlags.of(0))
        } else {
            packages.queryIntentActivities(amber(""), 0)
        }
        return found.isNotEmpty()
    }

    suspend fun enterWithAmber(): Account? {
        val answer = ask(amber("").putExtra("type", "get_public_key").putExtra("permissions", PERMISSIONS)) ?: return null
        val pubkey = answer.getStringExtra("result")?.let(Nip19::key) ?: return null
        return Account(pubkey, signer = answer.getStringExtra("package") ?: AMBER)
    }

    suspend fun enterWithBunker(text: String): Account? {
        val address = BunkerAddress.parse(text) ?: return null
        val key = Keys.generate()
        val rights = "sign_event:$APP_DATA,nip44_encrypt,nip44_decrypt"
        val answer = remote(address, key, "connect", listOf(address.signer, address.secret.orEmpty(), rights), 120_000) ?: return null
        if (answer != "ack" && answer != address.secret) return null
        val pubkey = remote(address, key, "get_public_key", emptyList())?.let(Nip19::key) ?: return null
        return Account(pubkey, bunker = address.withoutSecret(), clientKey = key.hex())
    }

    /** With [quiet], Amber is not opened: null if it would have to ask. */
    suspend fun sign(account: Account, event: Event, quiet: Boolean): Event? {
        val json = event.toJson().toString()
        val signed = if (account.bunker != null) {
            remote(account, "sign_event", listOf(JsonObject(event.toJson() - "id" - "sig").toString()))?.let(::parse)
        } else {
            val silent = withContext(Dispatchers.IO) { provider(account, "SIGN_EVENT", json, "") }
            val (whole, signature) = silent?.let { it["event"] to (it["result"] ?: it["signature"]) } ?: if (quiet) return null else {
                val answer = ask(request(account, json, "sign_event").putExtra("id", event.id))
                answer?.getStringExtra("event") to (answer?.getStringExtra("result") ?: answer?.getStringExtra("signature"))
            }
            whole?.let(::parse) ?: signature?.takeIf { it.length == 128 }?.let(event::signed)
        }
        // Exactly what was asked, and well signed.
        return signed?.takeIf { it.isValid() && it.pubkey == account.pubkey && it.kind == event.kind && it.content == event.content && it.tags == event.tags }
    }

    /** For the user's own eyes. */
    suspend fun encrypt(account: Account, text: String, quiet: Boolean) = convert(account, "nip44_encrypt", text, quiet)

    suspend fun decrypt(account: Account, text: String, quiet: Boolean) = convert(account, "nip44_decrypt", text, quiet)

    private suspend fun convert(account: Account, type: String, text: String, quiet: Boolean): String? {
        if (account.bunker != null) return remote(account, type, listOf(account.pubkey, text))
        withContext(Dispatchers.IO) { provider(account, type.uppercase(java.util.Locale.ROOT), text, account.pubkey) }
            ?.let { it["result"] ?: it["signature"] }?.let { return it }
        return if (quiet) null else ask(request(account, text, type).putExtra("pubkey", account.pubkey))?.getStringExtra("result")
    }

    // Amber

    private fun amber(data: String) = Intent(Intent.ACTION_VIEW, Uri.parse("nostrsigner:$data"))

    private fun request(account: Account, data: String, type: String) = amber(data)
        .setPackage(account.signer)
        .putExtra("type", type)
        .putExtra("current_user", Nip19.npub(account.pubkey.unhex()))

    /** What Amber answers without opening, if the user told it to always allow it. */
    private fun provider(account: Account, operation: String, data: String, other: String): Map<String, String>? = runCatching {
        val arguments = arrayOf(data, other, Nip19.npub(account.pubkey.unhex()))
        context.contentResolver.query(Uri.parse("content://${account.signer}.$operation"), arguments, null, null, null)?.use { row ->
            if (row.getColumnIndex("rejected") >= 0 || !row.moveToFirst()) return@use null
            row.columnNames.withIndex().mapNotNull { (index, name) -> row.getString(index)?.takeIf { it.isNotEmpty() }?.let { name to it } }.toMap()
        }
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    private suspend fun ask(intent: Intent): Intent? = mutex.withLock {
        val next = Call(intent)
        _call.value = next
        try {
            withTimeoutOrNull(180_000) { next.wait() }
        } finally {
            _call.value = null
        }
    }

    // Bunker

    private suspend fun remote(account: Account, method: String, values: List<String>): String? {
        val address = BunkerAddress.parse(account.bunker!!) ?: return null
        return remote(address, account.clientKey!!.unhex(), method, values)
    }

    private suspend fun remote(address: BunkerAddress, key: ByteArray, method: String, values: List<String>, patience: Long = 60_000): String? =
        withContext(Dispatchers.Main) {
            val shared = Nip44.conversationKey(key, address.signer.unhex())
            val id = randomBytes(8).hex()
            val body = JsonObject(
                mapOf("id" to JsonPrimitive(id), "method" to JsonPrimitive(method), "params" to JsonArray(values.map(::JsonPrimitive))),
            )
            val event = Event.create(key, REMOTE, listOf(listOf("p", address.signer)), Nip44.encrypt(body.toString(), shared))
            val filter = JsonObject(
                mapOf(
                    "kinds" to JsonArray(listOf(JsonPrimitive(REMOTE))),
                    "#p" to JsonArray(listOf(JsonPrimitive(Keys.publicKey(key).hex()))),
                    "since" to JsonPrimitive(event.createdAt - 10),
                ),
            )
            val result = CompletableDeferred<String?>()
            fun receive(from: Event) {
                if (from.pubkey != address.signer) return
                val answer = runCatching { Json.parseToJsonElement(Nip44.decrypt(from.content, shared)).jsonObject }.getOrNull() ?: return
                fun text(name: String) = (answer[name] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }
                if (text("id") != id) return
                val error = text("error")
                if (text("result") == "auth_url") {
                    if (error?.startsWith("https://") == true) _approval.value = error
                } else {
                    result.complete(if (error == null) text("result") else null)
                }
            }
            val relays = mutableListOf<Relay>()
            address.relays.forEach { url ->
                lateinit var relay: Relay
                relay = Relay(url, key, filter, onConnected = { if (it) relay.publish(event) }, onResult = { _, _, _ -> }, onEvent = ::receive)
                relays += relay
                relay.open()
            }
            try {
                withTimeoutOrNull(patience) { result.await() }
            } finally {
                relays.forEach { it.close() }
            }
        }

    private fun parse(json: String): Event? = runCatching { Event.fromJson(Json.parseToJsonElement(json).jsonObject) }.getOrNull()

    companion object {
        /** NIP-78. */
        const val APP_DATA = 30078
        private const val REMOTE = 24133
        private const val AMBER = "com.greenart7c3.nostrsigner"
        private const val PERMISSIONS = """[{"type":"sign_event","kind":$APP_DATA},{"type":"nip44_encrypt"},{"type":"nip44_decrypt"}]"""
    }
}

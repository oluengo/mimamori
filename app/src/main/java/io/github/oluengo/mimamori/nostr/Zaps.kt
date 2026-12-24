package io.github.oluengo.mimamori.nostr

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** Invoices for a Lightning address (LUD-16 and LUD-06). */
object Zaps {
    private val client by lazy { OkHttpClient() }

    suspend fun invoice(address: String, sats: Int): String = withContext(Dispatchers.IO) {
        val (name, host) = address.split("@")
        val offer = get("https://$host/.well-known/lnurlp/$name".toHttpUrl())
        val amount = sats * 1000L
        if (amount !in offer.getValue("minSendable").jsonPrimitive.long..offer.getValue("maxSendable").jsonPrimitive.long) throw IOException("amount out of range")
        val callback = offer.getValue("callback").jsonPrimitive.content.toHttpUrl()
        if (!callback.isHttps) throw IOException("not https")
        val invoice = get(callback.newBuilder().addQueryParameter("amount", amount.toString()).build()).getValue("pr").jsonPrimitive.content
        if (!matches(invoice, sats)) throw IOException("the invoice is for another amount")
        invoice
    }

    private fun get(url: HttpUrl): JsonObject = client.newCall(Request.Builder().url(url).build()).execute().use {
        if (!it.isSuccessful) throw IOException("${url.host} answered ${it.code}")
        val json = Json.parseToJsonElement(it.body!!.string()).jsonObject
        if (json["status"]?.jsonPrimitive?.content == "ERROR") throw IOException(json["reason"]?.jsonPrimitive?.content)
        json
    }

    /** Whether a mainnet invoice asks for exactly this amount. */
    fun matches(invoice: String, sats: Int): Boolean {
        val found = Regex("^lnbc(\\d+)([munp]?)1").find(invoice.lowercase()) ?: return false
        val number = found.groupValues[1].toLongOrNull() ?: return false
        // In thousandths of a satoshi; one bitcoin is 10^11 of them.
        val amount = when (found.groupValues[2]) {
            "m" -> number * 100_000_000
            "u" -> number * 100_000
            "n" -> number * 100
            "p" -> if (number % 10 == 0L) number / 10 else return false
            else -> number * 100_000_000_000
        }
        return amount == sats * 1000L
    }
}

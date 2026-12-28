package io.github.oluengo.mimamori

/** After this long without being used, a browser has to be approved again: it may no longer be its owner's. */
const val BROWSER_LASTS = 30L * 24 * 60 * 60_000

/** It is written down once in a while, and not with each message. */
private const val SEEN_EVERY = 10 * 60_000L

fun Peer.expired(now: Long = System.currentTimeMillis()) = web && seen != 0L && now - seen > BROWSER_LASTS

/** Whether [pubkey] may come in. */
fun List<Peer>.approved(pubkey: String, now: Long = System.currentTimeMillis()) = any { it.pubkey == pubkey && !it.expired(now) }

/** [pubkey] has just been used; or, without it, those linked before this was written down begin to count. */
fun List<Peer>.seen(pubkey: String?, now: Long = System.currentTimeMillis()): List<Peer> =
    if (none { it.isDue(pubkey, now) }) this else map { if (it.isDue(pubkey, now)) it.copy(seen = now) else it }

private fun Peer.isDue(who: String?, now: Long) = web && if (who == null) seen == 0L else pubkey == who && now - seen !in 0 until SEEN_EVERY

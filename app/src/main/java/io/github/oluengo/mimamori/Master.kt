package io.github.oluengo.mimamori

/*
 * The camera's phone is above the master, and the master above everybody else. These rules are
 * only applied on the camera: what a viewer says about itself never counts.
 */

/** Makes [pubkey] the only master, with full control. Browsers cannot be. */
fun List<Peer>.withMaster(pubkey: String): List<Peer> {
    if (none { it.pubkey == pubkey && !it.web }) return this
    return map { if (it.pubkey == pubkey) it.copy(master = true, permissions = setOf(Permission.FULL)) else it.copy(master = false) }
}

fun List<Peer>.isMaster(pubkey: String) = any { it.pubkey == pubkey && it.master && !it.web }

/** New name, permissions and way for one person; the rest of what is known of them stays. */
fun List<Peer>.changed(viewer: Peer): List<Peer> = map {
    if (it.pubkey != viewer.pubkey) return@map it
    it.copy(
        name = viewer.name,
        permissions = if (it.master) it.permissions else viewer.permissions,
        tor = viewer.tor,
        // To another way: its phone is told the new address, and nothing has to be scanned again.
        move = if (viewer.tor != it.tor) System.currentTimeMillis() else it.move,
    )
}

/** What the master may change from its own phone: anybody but itself, so it cannot leave the camera without it. */
fun List<Peer>.changedBy(master: String, viewer: Peer) = if (isMaster(master) && viewer.pubkey != master) changed(viewer) else this

fun List<Peer>.removedBy(master: String, pubkey: String) = if (isMaster(master) && pubkey != master) filter { it.pubkey != pubkey } else this

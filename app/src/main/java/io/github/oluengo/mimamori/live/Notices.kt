package io.github.oluengo.mimamori.live

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.oluengo.mimamori.nostr.hex
import io.github.oluengo.mimamori.nostr.randomBytes

/**
 * Tells the viewers' phones that something moved. The relay does not keep these messages, so each
 * one is repeated until its phone answers, and once more if the phone comes back later. Main thread.
 */
class Notices(
    private val scope: CoroutineScope,
    /** Viewers that want them now, and may have them. */
    private val viewers: () -> List<String>,
    /** Viewer, number of the notice, and when it moved. */
    private val send: (String, String, Long) -> Unit,
) {
    private class Notice(val nonce: String, val at: Long, val job: Job)

    private val pending = mutableMapOf<String, Notice>()
    private var toldAt = 0L

    /** One every five minutes at most, however much moves. */
    fun motion() {
        val now = SystemClock.elapsedRealtime()
        if (toldAt != 0L && now - toldAt < EVERY) return
        val to = viewers()
        if (to.isEmpty()) return
        toldAt = now
        val at = System.currentTimeMillis()
        to.forEach { viewer ->
            pending.remove(viewer)?.job?.cancel()
            val nonce = randomBytes(16).hex()
            val job = scope.launch {
                repeat(TRIES) {
                    if (viewer in viewers()) send(viewer, nonce, at)
                    delay(REPEAT)
                }
            }
            pending[viewer] = Notice(nonce, at, job)
        }
    }

    /** Its phone is listening again. */
    fun back(viewer: String) {
        val notice = pending[viewer] ?: return
        if (System.currentTimeMillis() - notice.at > OLD) pending.remove(viewer)
        else if (viewer in viewers()) send(viewer, notice.nonce, notice.at)
    }

    fun seen(viewer: String, nonce: String) {
        if (pending[viewer]?.nonce == nonce) pending.remove(viewer)?.job?.cancel()
    }

    private companion object {
        const val EVERY = 5 * 60_000L
        const val REPEAT = 30_000L
        const val TRIES = 20
        const val OLD = 60 * 60_000L
    }
}

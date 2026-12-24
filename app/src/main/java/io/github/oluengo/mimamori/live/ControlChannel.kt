package io.github.oluengo.mimamori.live

import org.webrtc.DataChannel
import java.nio.ByteBuffer

/**
 * Orders, settings and clips between the two phones, next to the video: phone to phone, never
 * through a relay. Callbacks arrive on a WebRTC thread and must not block.
 */
class ControlChannel(
    channel: DataChannel,
    private val onOpen: () -> Unit,
    private val onText: (String) -> Unit,
    private val onBytes: (ByteArray) -> Unit,
) {
    private var channel: DataChannel? = channel

    init {
        channel.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previous: Long) = Unit
            override fun onStateChange() {
                if (channel.state() == DataChannel.State.OPEN) onOpen()
            }
            override fun onMessage(buffer: DataChannel.Buffer) {
                val data = ByteArray(buffer.data.remaining()).also { buffer.data.get(it) }
                if (buffer.binary) onBytes(data) else onText(String(data))
            }
        })
        if (channel.state() == DataChannel.State.OPEN) onOpen()
    }

    @Synchronized fun send(text: String): Boolean = send(ByteBuffer.wrap(text.toByteArray()), false)

    @Synchronized fun send(bytes: ByteArray): Boolean = send(ByteBuffer.wrap(bytes), true)

    /** Bytes waiting to leave, or null once closed. */
    @Synchronized fun waiting(): Long? = channel?.takeIf { it.state() == DataChannel.State.OPEN }?.bufferedAmount()

    @Synchronized fun close() {
        channel?.unregisterObserver()
        channel?.dispose()
        channel = null
    }

    private fun send(data: ByteBuffer, binary: Boolean): Boolean {
        val open = channel?.takeIf { it.state() == DataChannel.State.OPEN } ?: return false
        return open.send(DataChannel.Buffer(data, binary))
    }
}

package io.github.oluengo.mimamori

import io.github.oluengo.mimamori.nostr.RelayAddress
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayAddressTest {
    @Test fun encryptedAnywhere() = assertTrue(RelayAddress.allowed("wss://nos.lol"))

    @Test fun withoutEncryptionOnlyInPrivateAddresses() {
        listOf("127.0.0.1:4869", "localhost:4870", "[::1]:4869", "100.64.0.1:4869", "100.127.255.1", "192.168.1.20:4869", "10.0.0.2", "172.16.0.1", "172.31.9.9", "phone.tail1234.ts.net", "abc.onion/")
            .forEach { assertTrue(it, RelayAddress.allowed("ws://$it")) }
        listOf("nos.lol", "8.8.8.8:4869", "100.63.0.1", "100.128.0.1", "172.32.0.1", "192.169.0.1", "10.evil.com", "127.0.0.1.evil.com", "evil.com/127.0.0.1", "127.0.0.1@evil.com", "evil.com?.ts.net", "evil.com#.onion", "300.1.1.1", "")
            .forEach { assertFalse(it, RelayAddress.allowed("ws://$it")) }
        assertFalse(RelayAddress.allowed("http://127.0.0.1"))
    }
}

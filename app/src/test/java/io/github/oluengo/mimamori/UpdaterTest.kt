package io.github.oluengo.mimamori

import io.github.oluengo.mimamori.update.Updater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdaterTest {
    private fun url(version: String) = "https://github.com/oluengo/mimamori/releases/download/v$version/mimamori-$version.apk"

    private fun release(version: String, url: String = url(version), draft: Boolean = false) =
        """{"tag_name":"v$version","draft":$draft,"prerelease":true,"assets":[{"browser_download_url":"$url"}]}"""

    private fun list(vararg releases: String) = releases.joinToString(",", "[", "]")

    @Test fun picksTheHighestVersion() {
        val found = Updater.newest(list(release("0.4.9"), release("0.10.0"), release("0.5.0")), "0.4.0")!!
        assertEquals("0.10.0", found.version)
        assertEquals(url("0.10.0"), found.url)
    }

    @Test fun ignoresWhatIsNotNewer() {
        assertNull(Updater.newest(list(release("0.4.0"), release("0.3.0")), "0.4.0"))
        assertNull(Updater.newest("[]", "0.4.0"))
    }

    @Test fun ignoresDraftsOtherNamesAndOtherPlaces() {
        assertNull(Updater.newest(list(release("0.5.0", draft = true)), "0.4.0"))
        assertNull(Updater.newest(list(release("nightly")), "0.4.0"))
        assertNull(Updater.newest(list(release("0.5.0", url = "https://example.com/mimamori-0.5.0.apk")), "0.4.0"))
        assertNull(Updater.newest("""[{"tag_name":"v0.5.0","assets":[]}]""", "0.4.0"))
    }

    @Test fun checksTheFileAgainstGitHub() {
        val abc = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        fun found(digest: String) = Updater.newest(list("""{"tag_name":"v0.5.0","assets":[{"browser_download_url":"${url("0.5.0")}","digest":$digest}]}"""), "0.4.0")!!.sha256
        assertEquals(abc, found("\"sha256:$abc\""))
        assertNull(found("null"))
        assertNull(found("\"md5:1234\""))
        val file = java.io.File.createTempFile("update", null).apply { writeText("abc") }
        assertEquals(listOf(true, false, true), listOf(abc, abc.reversed(), null).map { Updater.sameDigest(file, it) })
        file.delete()
    }
}

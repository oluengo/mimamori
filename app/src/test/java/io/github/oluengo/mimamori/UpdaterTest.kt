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
}

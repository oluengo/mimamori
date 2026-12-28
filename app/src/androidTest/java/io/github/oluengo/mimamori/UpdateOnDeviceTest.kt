package io.github.oluengo.mimamori

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.oluengo.mimamori.update.Updater
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** On every Android the signature of a downloaded APK can be read; some leave the new field empty. */
@RunWith(AndroidJUnit4::class)
class UpdateOnDeviceTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test fun readsTheSignatureOfAFile() {
        val own = Updater.signersOf(app, null)
        assertEquals(1, own.size)
        assertEquals(own, Updater.signersOf(app, File(app.applicationInfo.sourceDir)))
    }
}

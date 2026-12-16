package dev.apkcontainer.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ManifestFactsTest {
    @Test
    fun readsRealApks() {
        val app = ManifestFacts.read(File(System.getProperty("realApk")))
        assertEquals("dev.apkcontainer.app", app.packageName)
        assertEquals("dev.apkcontainer.app.MainActivity", app.launcherActivity)
        assertEquals("dev.apkcontainer.app.ApkContainerApp", app.applicationClass)
        assertTrue(app.hasCode)

        val stub = ManifestFacts.read(File(System.getProperty("stubApk")))
        assertEquals("dev.apkcontainer.runtime.RuntimeActivity", stub.launcherActivity)
        assertEquals(null, stub.applicationClass)
        assertTrue(stub.processNames.isEmpty())
    }
}

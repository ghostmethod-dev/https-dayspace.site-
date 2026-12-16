package dev.apkcontainer.format

import org.junit.Assert.assertEquals
import org.junit.Test

class ContainerManifestTest {
    @Test
    fun roundTrip() {
        val m = ContainerManifest(
            createdAtEpochMs = 1L,
            host = HostInfo("a.b.host", "Host"),
            source = SourceAppInfo("a.b", "App", "1.0", 3, listOf("ab")),
            apks = listOf(
                EmbeddedApk(ApkKind.BASE, null, "base.apk", "assets/apkcontainer/apks/0_base.apk", 10, "00"),
                EmbeddedApk(ApkKind.SPLIT, "config.en", "split_config.en.apk", "assets/apkcontainer/apks/1_split_config.en.apk", 5, "11"),
            ),
            packager = PackagerInfo("t", "1"),
        )
        val back = ContainerManifest.fromJson(m.toJson())
        assertEquals(m, back)
        assertEquals("config.en", back.splitApks.single().splitName)
    }

    @Test
    fun sha256KnownVector() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Sha256.of("abc".toByteArray()),
        )
    }

    @Test
    fun assetPathSanitized() {
        assertEquals("apkcontainer/apks/2_split_config.x_y.apk", ContainerLayout.apkAssetPath(2, "split_config.x y.apk"))
    }
}

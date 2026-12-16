package dev.apkcontainer.packager

import dev.apkcontainer.format.ApkKind
import dev.apkcontainer.format.BinaryXml
import dev.apkcontainer.format.ContainerLayout
import dev.apkcontainer.format.Sha256
import dev.apkcontainer.format.SourceAppInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class HostApkAssemblerTest {
    private val stub = File(System.getProperty("stubApk"))
    private val outDir = File(System.getProperty("testOutDir")).apply { mkdirs() }

    private fun stubManifest() = ZipFile(stub).use { it.getInputStream(it.getEntry("AndroidManifest.xml")).readBytes() }

    private fun fakeSplit(): File {
        val f = File(outDir, "split_config.xxhdpi.apk")
        ZipOutputStream(f.outputStream()).use { z -> z.putNextEntry(ZipEntry("res/x.txt")); z.write("split payload".toByteArray()); z.closeEntry() }
        return f
    }

    private fun spec(label: String = "My Container ✓", icon: ByteArray? = null) = HostApkAssembler.Spec(
        hostPackage = "dev.apkcontainer.host.sample_app",
        hostLabel = label,
        iconForegroundPng = icon,
        source = SourceAppInfo("dev.apkcontainer.runtime", "Sample", "1.0", 1, listOf("00")),
        packagerName = "test", packagerVersion = "1",
    )

    @Test
    fun manifestRewritePreservesStructureAndRenames() {
        val longLabel = "Контейнер 🚀 " + "x".repeat(200)
        val r = ManifestRewriter.rewrite(stubManifest(), "com.example.host", longLabel)
        assertEquals("dev.apkcontainer.runtime", r.oldPackage)
        val xml = BinaryXml.parse(r.bytes)
        assertEquals("com.example.host", xml.element("manifest")!!.attributes.first { it.name == "package" }.stringValue)
        assertEquals(longLabel, xml.element("application")!!.attributes.first { it.resourceId == BinaryXml.ATTR_LABEL }.stringValue)
        // Component class names must not be renamed.
        val acts = xml.elements.filter { it.name == "activity" }.map { e -> e.attributes.first { it.resourceId == BinaryXml.ATTR_NAME }.stringValue }
        assertEquals(listOf("dev.apkcontainer.runtime.RuntimeActivity", "dev.apkcontainer.runtime.LayoutPreviewActivity"), acts)
        // Re-parse of re-serialised output is stable.
        assertTrue(BinaryXml.parse(xml.toByteArray()).toByteArray().contentEquals(xml.toByteArray()))
    }

    @Test
    fun rejectsInvalidPackageNames() {
        listOf("nodots", "1abc.def", "a..b", "a.b-c").forEach {
            try { ManifestRewriter.rewrite(stubManifest(), it, "x"); fail("accepted $it") } catch (_: IllegalArgumentException) {}
        }
    }

    @Test
    fun signingIdentityRoundTrip() {
        val id = SigningIdentity.generate("Tester")
        val f = File(outDir, "id.p12")
        SigningIdentity.saveTo(f, "pw".toCharArray(), id)
        val back = SigningIdentity.loadFrom(f, "pw".toCharArray())
        assertEquals(id.certificateSha256, back.certificateSha256)
    }

    @Test
    fun buildsSignedVerifiedHostApk() {
        val base = File(outDir, "base.apk").apply { writeBytes(stub.readBytes()) }
        val split = fakeSplit()
        val icon = javaClass.getResourceAsStream("/icon.png")?.readBytes() ?: ZipFile(stub).use { z ->
            z.getInputStream(z.entries().asSequence().first { it.name.endsWith(HostApkAssembler.ICON_FILE) }).readBytes()
        }
        val identity = SigningIdentity.generate()
        val out = File(outDir, "host.apk")
        val log = mutableListOf<String>()
        val report = HostApkAssembler(stub).assemble(
            spec(icon = icon),
            listOf(
                HostApkAssembler.Input(ApkKind.SPLIT, "config.xxhdpi", split.name, split, Sha256.of(split)),
                HostApkAssembler.Input(ApkKind.BASE, null, "base.apk", base, Sha256.of(base)),
            ),
            identity, File(outDir, "work"), out,
        ) { _, m -> if (m.isNotEmpty()) log += m }
        log.forEach(::println)
        assertTrue(report.signatureSchemes.containsAll(listOf("v2", "v3")))
        assertEquals(identity.certificateSha256, report.signerCertSha256)
        assertEquals("base.apk", report.manifest.apks.first().originalFileName)
        assertEquals(2, report.manifest.apks.size)
        ZipFile(out).use { z ->
            val e = z.getEntry(report.manifest.baseApk.entryPath)
            assertEquals(ZipEntry.STORED, e.method)
            assertEquals(Sha256.of(base), z.getInputStream(e).use { Sha256.of(it) })
            assertTrue(z.getEntry(ContainerLayout.entryPathOf(ContainerLayout.MANIFEST_ASSET)) != null)
            assertTrue(z.entries().asSequence().none { it.name == "META-INF/CERT.RSA" })
        }
        // Independent re-verification.
        HostApkAssembler(stub).verify(out, identity.certificateSha256, spec(icon = icon))
    }

    @Test
    fun detectsInputModifiedAfterExtraction() {
        val base = File(outDir, "tampered.apk").apply { writeBytes(stub.readBytes()) }
        val recorded = Sha256.of(base)
        base.appendBytes(byteArrayOf(1))
        try {
            HostApkAssembler(stub).assemble(spec(), listOf(HostApkAssembler.Input(ApkKind.BASE, null, "base.apk", base, recorded)),
                SigningIdentity.generate(), File(outDir, "work2"), File(outDir, "bad.apk")) { _, _ -> }
            fail("tampering not detected")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("changed since extraction"))
        }
    }

    @Test
    fun refusesOriginalPackageAsHostPackage() {
        val base = File(outDir, "same.apk").apply { writeBytes(stub.readBytes()) }
        try {
            HostApkAssembler(stub).assemble(spec().copy(hostPackage = "dev.apkcontainer.runtime"),
                listOf(HostApkAssembler.Input(ApkKind.BASE, null, "base.apk", base, Sha256.of(base))),
                SigningIdentity.generate(), File(outDir, "work3"), File(outDir, "same-out.apk")) { _, _ -> }
            fail("allowed same package")
        } catch (_: IllegalArgumentException) {}
    }

    private val realApk = File(System.getProperty("realApk"))

    @Test
    fun renamesPackageScopedValuesInRealManifest() {
        val bytes = ZipFile(realApk).use { it.getInputStream(it.getEntry("AndroidManifest.xml")).readBytes() }
        val r = ManifestRewriter.rewrite(bytes, "org.example.renamed", "Renamed")
        val xml = BinaryXml.parse(r.bytes)
        val authorities = xml.elements.filter { it.name == "provider" }.map { e -> e.attributes.first { it.resourceId == BinaryXml.ATTR_AUTHORITIES }.stringValue }
        assertEquals(listOf("org.example.renamed.files", "org.example.renamed.androidx-startup"), authorities)
        val perms = xml.elements.filter { it.name == "permission" || it.name == "uses-permission" }
            .map { e -> e.attributes.first { it.resourceId == BinaryXml.ATTR_NAME }.stringValue!! }
        assertTrue(perms.contains("org.example.renamed.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"))
        assertTrue(perms.none { it.startsWith("dev.apkcontainer.app.") })
        assertTrue(perms.contains("android.permission.QUERY_ALL_PACKAGES"))
        val appClass = xml.element("application")!!.attributes.first { it.resourceId == BinaryXml.ATTR_NAME }.stringValue
        assertEquals("dev.apkcontainer.app.ApkContainerApp", appClass)
        r.renamedValues.forEach(::println)
    }

    @Test
    fun embedsRealMultiDexApk() {
        val base = File(outDir, "real-base.apk").apply { writeBytes(realApk.readBytes()) }
        val out = File(outDir, "host-real.apk")
        val rep = HostApkAssembler(stub).assemble(
            spec().copy(hostPackage = "dev.apkcontainer.host.real", source = SourceAppInfo("dev.apkcontainer.app", "APK Virtual Container", "1.0.0", 1)),
            listOf(HostApkAssembler.Input(ApkKind.BASE, null, "base.apk", base, Sha256.of(base))),
            SigningIdentity.generate(), File(outDir, "work4"), out,
        ) { _, _ -> }
        assertEquals(Sha256.of(base), rep.manifest.baseApk.sha256)
        ZipFile(out).use { z -> assertEquals(base.length(), z.getEntry(rep.manifest.baseApk.entryPath).size) }
    }
}

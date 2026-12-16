package dev.apkcontainer.packager

import com.android.apksig.ApkSigner
import com.android.apksig.ApkVerifier
import dev.apkcontainer.format.ApkKind
import dev.apkcontainer.format.BinaryXml
import dev.apkcontainer.format.ContainerLayout
import dev.apkcontainer.format.ContainerManifest
import dev.apkcontainer.format.EmbeddedApk
import dev.apkcontainer.format.HostInfo
import dev.apkcontainer.format.PackagerInfo
import dev.apkcontainer.format.Sha256
import dev.apkcontainer.format.SourceAppInfo
import java.io.File
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Builds a new, independent host APK:
 *
 *  1. copies the runtime stub APK (its own dex/resources), dropping the stub's old signature,
 *  2. rewrites the compiled manifest with the host package name and label,
 *  3. optionally replaces the stub's launcher-icon foreground bitmap,
 *  4. embeds the user-selected APK files byte-for-byte (STORED, uncompressed) as assets,
 *     together with a container manifest listing their SHA-256,
 *  5. signs the result with APK Signature Scheme v1+v2+v3 (apksig also 4-byte-aligns STORED
 *     entries and page-aligns native libraries),
 *  6. re-opens the signed output and verifies the signature, the manifest identity and every
 *     embedded file hash.
 *
 * Embedded APKs are never modified, and nothing is added that the user did not select.
 */
class HostApkAssembler(private val stubApk: File) {

    data class Input(
        val kind: ApkKind,
        val splitName: String?,
        val originalFileName: String,
        val file: File,
        /** SHA-256 recorded at extraction time; the assembler re-checks it while embedding. */
        val expectedSha256: String,
    )

    data class Spec(
        val hostPackage: String,
        val hostLabel: String,
        /** PNG to use as the adaptive-icon foreground, or null to keep the stub's icon. */
        val iconForegroundPng: ByteArray?,
        val source: SourceAppInfo,
        val packagerName: String,
        val packagerVersion: String,
        val createdAtEpochMs: Long = System.currentTimeMillis(),
    )

    data class Report(
        val output: File,
        val sizeBytes: Long,
        val sha256: String,
        val manifest: ContainerManifest,
        val signerCertSha256: String,
        val signatureSchemes: List<String>,
        val manifestChanges: List<String>,
        val checks: List<String>,
    )

    fun interface Listener {
        /** [fraction] in 0..1 for the whole build; [message] is a human readable log line. */
        fun onProgress(fraction: Float, message: String)
    }

    fun assemble(spec: Spec, inputs: List<Input>, identity: SigningIdentity, workDir: File, output: File, listener: Listener): Report {
        require(inputs.count { it.kind == ApkKind.BASE } == 1) { "Exactly one base APK is required" }
        require(spec.hostPackage != spec.source.packageName) { "Host package must differ from the original package" }
        PackageNames.requireValid(spec.hostPackage)
        workDir.mkdirs()
        val unsigned = File(workDir, "unsigned.apk").apply { delete() }
        val totalBytes = inputs.sumOf { it.file.length() }.coerceAtLeast(1)

        listener.onProgress(0.02f, "Reading runtime stub (${stubApk.length()} bytes)")
        val embedded = mutableListOf<EmbeddedApk>()
        val manifestChanges: List<String>
        var iconReplaced = false

        ZipFile(stubApk).use { stub ->
            ZipOutputStream(unsigned.outputStream().buffered(1 shl 16)).use { zos ->
                val manifestEntry = stub.getEntry("AndroidManifest.xml") ?: throw IOException("Stub has no AndroidManifest.xml")
                val rewritten = ManifestRewriter.rewrite(stub.getInputStream(manifestEntry).readBytes(), spec.hostPackage, spec.hostLabel)
                manifestChanges = rewritten.renamedValues
                manifestChanges.forEach { listener.onProgress(0.05f, "Manifest: $it") }
                writeEntry(zos, "AndroidManifest.xml", rewritten.bytes, compress = true, time = manifestEntry.time)

                for (e in stub.entries()) {
                    val name = e.name
                    if (e.isDirectory || name == "AndroidManifest.xml" || isSignatureFile(name)) continue
                    require(!name.startsWith("assets/${ContainerLayout.ASSET_DIR}/")) { "Stub unexpectedly contains container assets" }
                    val bytes = if (spec.iconForegroundPng != null && name.startsWith("res/") && name.endsWith("/$ICON_FILE")) {
                        iconReplaced = true
                        listener.onProgress(0.07f, "Icon: replaced $name")
                        spec.iconForegroundPng
                    } else {
                        stub.getInputStream(e).readBytes()
                    }
                    writeEntry(zos, name, bytes, compress = e.method == ZipEntry.DEFLATED, time = e.time)
                }
                if (spec.iconForegroundPng != null && !iconReplaced) throw IOException("Stub icon '$ICON_FILE' not found")

                var done = 0L
                inputs.sortedBy { if (it.kind == ApkKind.BASE) 0 else 1 }.forEachIndexed { index, input ->
                    val entryPath = ContainerLayout.entryPathOf(ContainerLayout.apkAssetPath(index, input.originalFileName))
                    listener.onProgress(0.1f + 0.6f * done / totalBytes, "Embedding ${input.originalFileName} → $entryPath")
                    val (size, sha) = writeStoredFile(zos, entryPath, input.file) { n ->
                        listener.onProgress(0.1f + 0.6f * (done + n) / totalBytes, "")
                    }
                    if (sha != input.expectedSha256) throw IOException("${input.originalFileName} changed since extraction: expected ${input.expectedSha256}, got $sha")
                    done += size
                    listener.onProgress(0.1f + 0.6f * done / totalBytes, "  ✓ ${input.originalFileName}: $size bytes, sha256 $sha")
                    embedded += EmbeddedApk(input.kind, input.splitName, input.originalFileName, entryPath, size, sha)
                }

                val manifest = ContainerManifest(
                    createdAtEpochMs = spec.createdAtEpochMs,
                    host = HostInfo(spec.hostPackage, spec.hostLabel),
                    source = spec.source,
                    apks = embedded,
                    packager = PackagerInfo(spec.packagerName, spec.packagerVersion),
                )
                writeEntry(zos, ContainerLayout.entryPathOf(ContainerLayout.MANIFEST_ASSET), manifest.toJson().toByteArray(), compress = true, time = spec.createdAtEpochMs)
                listener.onProgress(0.72f, "Wrote container manifest (${embedded.size} APK file(s))")
            }
        }

        listener.onProgress(0.75f, "Signing (APK Signature Scheme v2 + v3, v1 for legacy tools), cert SHA-256 ${Sha256.colonize(identity.certificateSha256).take(23)}…")
        output.parentFile?.mkdirs()
        output.delete()
        @Suppress("DEPRECATION")
        val signer = ApkSigner.SignerConfig.Builder("CONTAINER", identity.privateKey, listOf(identity.certificate)).build()
        ApkSigner.Builder(listOf(signer))
            .setInputApk(unsigned)
            .setOutputApk(output)
            .setMinSdkVersion(MIN_SDK)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .build()
            .sign()
        unsigned.delete()

        listener.onProgress(0.88f, "Verifying output…")
        val report = verify(output, identity.certificateSha256, spec)
        report.checks.forEach { listener.onProgress(0.95f, "  ✓ $it") }
        listener.onProgress(1f, "Done: ${output.name}, ${report.sizeBytes} bytes, sha256 ${report.sha256}")
        return report.copy(manifestChanges = manifestChanges)
    }

    /** Independent post-build verification of a generated host APK. */
    fun verify(apk: File, expectedCertSha256: String?, spec: Spec? = null): Report {
        val checks = mutableListOf<String>()
        val result = ApkVerifier.Builder(apk).setMinCheckedPlatformVersion(MIN_SDK).build().verify()
        if (!result.isVerified) {
            val errs = (result.errors + result.v1SchemeSigners.flatMap { it.errors } + result.v2SchemeSigners.flatMap { it.errors } + result.v3SchemeSigners.flatMap { it.errors }).joinToString("; ")
            throw IOException("Signature verification failed: $errs")
        }
        val schemes = buildList {
            if (result.isVerifiedUsingV1Scheme) add("v1")
            if (result.isVerifiedUsingV2Scheme) add("v2")
            if (result.isVerifiedUsingV3Scheme) add("v3")
        }
        val cert = result.signerCertificates.single()
        val certSha = Sha256.of(cert.encoded)
        if (expectedCertSha256 != null && certSha != expectedCertSha256) throw IOException("Unexpected signer certificate $certSha")
        checks += "APK signature valid (${schemes.joinToString("+")})"

        val manifest: ContainerManifest
        ZipFile(apk).use { zip ->
            val mf = BinaryXml.parse(zip.getInputStream(zip.getEntry("AndroidManifest.xml")).readBytes())
            val pkg = mf.element("manifest")!!.attributes.first { it.name == "package" }.stringValue
            val label = mf.element("application")!!.attributes.first { it.resourceId == BinaryXml.ATTR_LABEL }.stringValue
            if (spec != null) {
                if (pkg != spec.hostPackage) throw IOException("Output package is $pkg, expected ${spec.hostPackage}")
                if (label != spec.hostLabel) throw IOException("Output label is $label, expected ${spec.hostLabel}")
            }
            checks += "Manifest identity: package=$pkg, label=\"$label\""

            val cm = zip.getEntry(ContainerLayout.entryPathOf(ContainerLayout.MANIFEST_ASSET)) ?: throw IOException("Container manifest missing")
            manifest = ContainerManifest.fromJson(zip.getInputStream(cm).readBytes().decodeToString())
            for (e in manifest.apks) {
                val entry = zip.getEntry(e.entryPath) ?: throw IOException("Missing ${e.entryPath}")
                if (entry.method != ZipEntry.STORED) throw IOException("${e.entryPath} is compressed")
                val sha = zip.getInputStream(entry).use { Sha256.of(it) }
                if (sha != e.sha256 || entry.size != e.sizeBytes) throw IOException("Hash mismatch for ${e.entryPath}")
                checks += "${e.originalFileName}: SHA-256 matches (${e.sizeBytes} bytes)"
            }
        }
        return Report(apk, apk.length(), Sha256.of(apk), manifest, certSha, schemes, emptyList(), checks)
    }

    private fun writeEntry(zos: ZipOutputStream, name: String, bytes: ByteArray, compress: Boolean, time: Long) {
        val e = ZipEntry(name)
        if (time > 0) e.time = time
        if (compress) {
            e.method = ZipEntry.DEFLATED
        } else {
            e.method = ZipEntry.STORED
            e.size = bytes.size.toLong(); e.compressedSize = bytes.size.toLong()
            e.crc = CRC32().apply { update(bytes) }.value
        }
        zos.putNextEntry(e); zos.write(bytes); zos.closeEntry()
    }

    /** Streams a (possibly huge) file as a STORED entry; returns size and SHA-256. */
    private fun writeStoredFile(zos: ZipOutputStream, name: String, file: File, onBytes: (Long) -> Unit): Pair<Long, String> {
        val crc = CRC32()
        file.inputStream().buffered(1 shl 16).use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) { val n = input.read(buf); if (n < 0) break; crc.update(buf, 0, n) }
        }
        val e = ZipEntry(name).apply {
            method = ZipEntry.STORED; size = file.length(); compressedSize = file.length(); this.crc = crc.value
            time = file.lastModified()
        }
        zos.putNextEntry(e)
        var last = 0L
        val res = file.inputStream().use { Sha256.copyAndHash(it, zos) { n -> if (n - last > (4 shl 20)) { last = n; onBytes(n) } } }
        zos.closeEntry()
        return res
    }

    private fun isSignatureFile(name: String): Boolean {
        if (!name.startsWith("META-INF/")) return false
        val n = name.removePrefix("META-INF/").uppercase()
        if (n.contains('/')) return false
        return n == "MANIFEST.MF" || n.endsWith(".SF") || n.endsWith(".RSA") || n.endsWith(".DSA") || n.endsWith(".EC")
    }

    companion object {
        const val MIN_SDK = 26
        /** Name of the stub's adaptive-icon foreground bitmap (see runtime/src/main/res/drawable-nodpi). */
        const val ICON_FILE = "container_host_icon_fg.png"
        const val ICON_SIZE_PX = 432
    }
}

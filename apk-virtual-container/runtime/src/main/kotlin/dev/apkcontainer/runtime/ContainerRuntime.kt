package dev.apkcontainer.runtime

import android.content.Context
import dev.apkcontainer.engine.ApkSet
import dev.apkcontainer.engine.ArchiveInspection
import dev.apkcontainer.engine.ArchiveInspector
import dev.apkcontainer.engine.CompatibilityAnalyzer
import dev.apkcontainer.engine.VirtualCodeLoader
import dev.apkcontainer.format.ApkKind
import dev.apkcontainer.format.ContainerLayout
import dev.apkcontainer.format.ContainerManifest
import dev.apkcontainer.format.Sha256
import java.io.File
import java.io.IOException

/**
 * The virtual runtime pipeline executed inside a generated host APK:
 * read container manifest → verify + stage embedded APKs → parse → load resources →
 * analyse compatibility → create an isolated class loader and resolve entry-point classes.
 */
class ContainerRuntime(private val context: Context) {

    class Session(
        val manifest: ContainerManifest,
        val apks: ApkSet,
        val inspection: ArchiveInspection,
        val report: CompatibilityAnalyzer.Report,
        val loaded: VirtualCodeLoader.Loaded?,
        val loadError: Throwable?,
        val probes: List<VirtualCodeLoader.ClassProbe>,
    )

    fun interface Log { fun line(stage: Stage, text: String) }

    enum class Stage { MANIFEST, INTEGRITY, PARSE, ANALYZE, CODE, DONE }

    private val workDir = File(context.codeCacheDir, "apkcontainer")

    fun readManifest(): ContainerManifest =
        ContainerManifest.fromJson(context.assets.open(ContainerLayout.MANIFEST_ASSET).use { it.readBytes() }.decodeToString())

    fun run(log: Log): Session {
        val manifest = readManifest()
        log.line(Stage.MANIFEST, "Container format v${manifest.formatVersion}: ${manifest.source.label} (${manifest.source.packageName}) " +
            "${manifest.source.versionName ?: ""}, ${manifest.apks.size} APK file(s)")

        val apks = stage(manifest, log)

        val inspection = ArchiveInspector.inspect(context, apks)
        if (inspection.packageName != manifest.source.packageName)
            throw IOException("Embedded APK is ${inspection.packageName}, container says ${manifest.source.packageName}")
        log.line(Stage.PARSE, "Parsed ${inspection.packageName} v${inspection.versionName} (target SDK ${inspection.targetSdk}); resources loaded")

        val report = CompatibilityAnalyzer.analyze(inspection)
        log.line(Stage.ANALYZE, "${report.findings.size} findings, ${report.blockers.size} blocker(s) for full execution")

        var loaded: VirtualCodeLoader.Loaded? = null
        var loadError: Throwable? = null
        var probes = emptyList<VirtualCodeLoader.ClassProbe>()
        if (inspection.facts.hasCode && inspection.dexFiles > 0) {
            try {
                val loader = VirtualCodeLoader(context)
                loaded = loader.load(apks, File(workDir, "native"))
                log.line(Stage.CODE, "DexClassLoader created" + (loaded.abi?.let { ", ${loaded.nativeLibs} native lib(s) for $it" } ?: ""))
                val targets = buildList {
                    inspection.facts.applicationClass?.let { add(it to "Application") }
                    inspection.facts.appComponentFactory?.let { add(it to "AppComponentFactory") }
                    inspection.facts.launcherActivity?.let { add(it to "Launcher activity") }
                    inspection.activities.map { it.name }.filter { it != inspection.facts.launcherActivity }.take(12).forEach { add(it to "Activity") }
                    inspection.services.take(4).forEach { add(it.name to "Service") }
                }
                probes = loader.probe(loaded.classLoader, targets)
                log.line(Stage.CODE, "Resolved ${probes.count { it.loaded }}/${probes.size} entry-point classes in the isolated loader")
            } catch (t: Throwable) {
                loadError = t
                log.line(Stage.CODE, "Code loading failed: ${t.javaClass.simpleName}: ${t.message}")
            }
        }
        log.line(Stage.DONE, "Runtime ready")
        return Session(manifest, apks, inspection, report, loaded, loadError, probes).also { current = it }
    }

    /** Copies each embedded APK out of the host's assets into a private, read-only file after verifying its SHA-256. */
    private fun stage(manifest: ContainerManifest, log: Log): ApkSet {
        val dir = File(workDir, "staged").apply { mkdirs() }
        val keep = mutableSetOf<String>()
        val files = manifest.apks.map { apk ->
            val target = File(dir, "${apk.sha256.take(16)}_${apk.originalFileName.replace(Regex("[^A-Za-z0-9._-]"), "_")}")
            keep += target.name
            if (target.exists() && target.length() == apk.sizeBytes && Sha256.of(target) == apk.sha256) {
                log.line(Stage.INTEGRITY, "✓ ${apk.originalFileName}: staged copy re-verified (SHA-256 ${apk.sha256.take(16)}…)")
            } else {
                if (target.exists()) { target.setWritable(true); target.delete() }
                val tmp = File(dir, target.name + ".tmp")
                val (size, sha) = context.assets.open(ContainerLayout.assetPathOf(apk.entryPath)).use { input ->
                    tmp.outputStream().use { Sha256.copyAndHash(input, it) }
                }
                if (sha != apk.sha256 || size != apk.sizeBytes) {
                    tmp.delete()
                    throw IOException("Integrity failure for ${apk.originalFileName}: expected ${apk.sha256}, got $sha")
                }
                if (!tmp.renameTo(target)) throw IOException("Could not stage ${apk.originalFileName}")
                log.line(Stage.INTEGRITY, "✓ ${apk.originalFileName}: $size bytes, SHA-256 verified")
            }
            target.setReadOnly()
            apk to target
        }
        dir.listFiles()?.filter { it.name !in keep }?.forEach { it.setWritable(true); it.delete() }
        val base = files.single { it.first.kind == ApkKind.BASE }.second
        val splits = files.filter { it.first.kind == ApkKind.SPLIT }.map { ApkSet.Split(it.first.splitName, it.second) }
        return ApkSet(base, splits)
    }

    companion object {
        @Volatile var current: Session? = null
    }
}

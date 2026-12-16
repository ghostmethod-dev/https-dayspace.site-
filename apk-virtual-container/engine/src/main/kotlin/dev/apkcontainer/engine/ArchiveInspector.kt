package dev.apkcontainer.engine

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.os.Build
import java.io.File
import java.util.zip.ZipFile

/** A base APK plus its split APKs, as files on disk. */
data class ApkSet(val base: File, val splits: List<Split> = emptyList()) {
    data class Split(val name: String?, val file: File)
    val all: List<File> get() = listOf(base) + splits.map { it.file }
    val totalBytes: Long get() = all.sumOf { it.length() }
}

/**
 * Everything the container can learn about an (uninstalled) APK set through public APIs:
 * PackageManager.getPackageArchiveInfo + getResourcesForApplication, plus the raw manifest.
 */
class ArchiveInspection(
    val apks: ApkSet,
    val packageInfo: PackageInfo,
    val applicationInfo: ApplicationInfo,
    val resources: Resources,
    val label: String,
    val icon: Drawable?,
    val facts: ManifestFacts,
    val nativeAbis: Map<String, Int>,
    val dexFiles: Int,
) {
    val packageName: String get() = packageInfo.packageName
    val versionName: String? get() = packageInfo.versionName
    @Suppress("DEPRECATION")
    val versionCode: Long get() = if (Build.VERSION.SDK_INT >= 28) packageInfo.longVersionCode else packageInfo.versionCode.toLong()
    val activities get() = packageInfo.activities.orEmpty().toList()
    val services get() = packageInfo.services.orEmpty().toList()
    val receivers get() = packageInfo.receivers.orEmpty().toList()
    val providers get() = packageInfo.providers.orEmpty().toList()
    val requestedPermissions get() = packageInfo.requestedPermissions.orEmpty().toList()
    val minSdk: Int get() = applicationInfo.minSdkVersion
    val targetSdk: Int get() = applicationInfo.targetSdkVersion
}

object ArchiveInspector {

    @Suppress("DEPRECATION")
    fun inspect(context: Context, apks: ApkSet): ArchiveInspection {
        val pm = context.packageManager
        val flags = PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or
            PackageManager.GET_PROVIDERS or PackageManager.GET_PERMISSIONS or PackageManager.GET_META_DATA or
            PackageManager.GET_CONFIGURATIONS
        val path = apks.base.absolutePath
        val pi = pm.getPackageArchiveInfo(path, flags)
            ?: throw IllegalStateException("PackageManager could not parse ${apks.base.name}")
        val ai = requireNotNull(pi.applicationInfo) { "Archive has no <application>" }
        ai.sourceDir = path
        ai.publicSourceDir = path
        if (apks.splits.isNotEmpty()) {
            ai.splitSourceDirs = apks.splits.map { it.file.absolutePath }.toTypedArray()
            ai.splitPublicSourceDirs = ai.splitSourceDirs
            ai.splitNames = apks.splits.map { it.name ?: it.file.nameWithoutExtension }.toTypedArray()
        }
        // Public API: builds a Resources object backed by the archive's own resources.arsc.
        val res = pm.getResourcesForApplication(ai)
        val label = runCatching { if (ai.labelRes != 0) res.getText(ai.labelRes).toString() else null }.getOrNull()
            ?: ai.nonLocalizedLabel?.toString() ?: pi.packageName
        val icon = runCatching { if (ai.icon != 0) res.getDrawable(ai.icon, null) else null }.getOrNull()
            ?: runCatching { ai.loadIcon(pm) }.getOrNull()

        val abis = linkedMapOf<String, Int>()
        var dex = 0
        for (f in apks.all) ZipFile(f).use { z ->
            for (e in z.entries()) {
                val n = e.name
                if (n.startsWith("lib/") && n.endsWith(".so")) {
                    val abi = n.split('/').getOrNull(1) ?: continue
                    abis[abi] = (abis[abi] ?: 0) + 1
                } else if (!n.contains('/') && n.startsWith("classes") && n.endsWith(".dex")) dex++
            }
        }
        // Some protected apps ship deliberately malformed binary XML that only the platform parser accepts.
        val facts = runCatching { ManifestFacts.read(apks.base) }.getOrElse { ManifestFacts.fromPackageInfo(pi) }
        return ArchiveInspection(apks, pi, ai, res, label, icon, facts, abis, dex)
    }
}

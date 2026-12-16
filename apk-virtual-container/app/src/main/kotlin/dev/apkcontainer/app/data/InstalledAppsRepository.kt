package dev.apkcontainer.app.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import dev.apkcontainer.format.Sha256
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class ApkFileRef(val splitName: String?, val file: File) {
    val isBase get() = splitName == null
    val size: Long get() = file.length()
}

data class InstalledApp(
    val packageName: String,
    val label: String,
    val versionName: String?,
    val versionCode: Long,
    val isSystem: Boolean,
    val isUpdatedSystem: Boolean,
    val apkFiles: List<ApkFileRef>,
    val targetSdk: Int,
    val minSdk: Int,
    val lastUpdate: Long,
) {
    val totalSize: Long get() = apkFiles.sumOf { it.size }
    val splitCount: Int get() = apkFiles.count { !it.isBase }
    val readable: Boolean get() = apkFiles.all { it.file.canRead() }
}

class InstalledAppsRepository(private val context: Context) {
    private val pm get() = context.packageManager

    suspend fun loadAll(): List<InstalledApp> = withContext(Dispatchers.IO) {
        installedPackages(0).mapNotNull { toApp(it) }.filter { it.packageName != context.packageName }.sortedBy { it.label.lowercase() }
    }

    suspend fun load(packageName: String): InstalledApp? = withContext(Dispatchers.IO) {
        runCatching { toApp(packageInfo(packageName, 0)) }.getOrNull()
    }

    /** SHA-256 of the app's signing certificate(s), recorded in the container manifest for provenance. */
    @Suppress("DEPRECATION")
    fun signingCertSha256(packageName: String): List<String> = runCatching {
        if (Build.VERSION.SDK_INT >= 28) {
            val si = packageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return emptyList()
            val sigs = if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
            sigs.orEmpty().map { Sha256.of(it.toByteArray()) }
        } else {
            packageInfo(packageName, PackageManager.GET_SIGNATURES).signatures.orEmpty().map { Sha256.of(it.toByteArray()) }
        }
    }.getOrDefault(emptyList())

    @Suppress("DEPRECATION")
    private fun installedPackages(flags: Int): List<PackageInfo> =
        if (Build.VERSION.SDK_INT >= 33) pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
        else pm.getInstalledPackages(flags)

    @Suppress("DEPRECATION")
    private fun packageInfo(name: String, flags: Int): PackageInfo =
        if (Build.VERSION.SDK_INT >= 33) pm.getPackageInfo(name, PackageManager.PackageInfoFlags.of(flags.toLong()))
        else pm.getPackageInfo(name, flags)

    @Suppress("DEPRECATION")
    private fun toApp(pi: PackageInfo): InstalledApp? {
        val ai = pi.applicationInfo ?: return null
        val base = ai.sourceDir ?: return null
        val files = buildList {
            add(ApkFileRef(null, File(base)))
            ai.splitSourceDirs?.forEachIndexed { i, path ->
                add(ApkFileRef(ai.splitNames?.getOrNull(i) ?: File(path).nameWithoutExtension.removePrefix("split_"), File(path)))
            }
        }
        return InstalledApp(
            packageName = pi.packageName,
            label = ai.loadLabel(pm).toString(),
            versionName = pi.versionName,
            versionCode = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong(),
            isSystem = ai.flags and ApplicationInfo.FLAG_SYSTEM != 0,
            isUpdatedSystem = ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0,
            apkFiles = files,
            targetSdk = ai.targetSdkVersion,
            minSdk = ai.minSdkVersion,
            lastUpdate = pi.lastUpdateTime,
        )
    }
}

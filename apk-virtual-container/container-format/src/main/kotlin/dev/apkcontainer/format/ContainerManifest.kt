package dev.apkcontainer.format

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Describes everything a generated host APK carries. It is written by the packager to
 * [ContainerLayout.MANIFEST_ASSET] and read by the runtime stub, which re-verifies every
 * embedded APK against the recorded SHA-256 before using it.
 */
@Serializable
data class ContainerManifest(
    val formatVersion: Int = FORMAT_VERSION,
    val createdAtEpochMs: Long,
    val host: HostInfo,
    val source: SourceAppInfo,
    val apks: List<EmbeddedApk>,
    val packager: PackagerInfo,
) {
    val baseApk: EmbeddedApk get() = apks.first { it.kind == ApkKind.BASE }
    val splitApks: List<EmbeddedApk> get() = apks.filter { it.kind == ApkKind.SPLIT }

    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        const val FORMAT_VERSION = 1
        val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
        fun fromJson(text: String): ContainerManifest {
            val m = json.decodeFromString(serializer(), text)
            require(m.formatVersion == FORMAT_VERSION) { "Unsupported container format ${m.formatVersion}" }
            require(m.apks.count { it.kind == ApkKind.BASE } == 1) { "Container must hold exactly one base APK" }
            return m
        }
    }
}

@Serializable
data class HostInfo(val packageName: String, val label: String)

@Serializable
data class SourceAppInfo(
    val packageName: String,
    val label: String,
    val versionName: String?,
    val versionCode: Long,
    /** SHA-256 of each signing certificate of the source app, as reported by PackageManager. */
    val signingCertSha256: List<String> = emptyList(),
)

@Serializable
enum class ApkKind { @SerialName("base") BASE, @SerialName("split") SPLIT }

@Serializable
data class EmbeddedApk(
    val kind: ApkKind,
    /** Split name (e.g. "config.arm64_v8a"), null for the base APK. */
    val splitName: String? = null,
    /** Original file name on the device (base.apk, split_config.xxhdpi.apk...). */
    val originalFileName: String,
    /** Path inside the host APK, e.g. assets/apkcontainer/apks/0_base.apk */
    val entryPath: String,
    val sizeBytes: Long,
    val sha256: String,
)

@Serializable
data class PackagerInfo(val name: String, val version: String)

object ContainerLayout {
    const val ASSET_DIR = "apkcontainer"
    const val MANIFEST_ASSET = "$ASSET_DIR/container.json"
    const val APK_ASSET_DIR = "$ASSET_DIR/apks"

    /** Asset-relative path -> zip entry path. */
    fun entryPathOf(assetPath: String) = "assets/$assetPath"
    fun assetPathOf(entryPath: String) = entryPath.removePrefix("assets/")

    fun apkAssetPath(index: Int, originalFileName: String): String {
        val safe = originalFileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return "$APK_ASSET_DIR/${index}_$safe"
    }
}

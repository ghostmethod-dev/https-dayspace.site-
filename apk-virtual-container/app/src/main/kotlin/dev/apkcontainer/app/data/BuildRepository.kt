package dev.apkcontainer.app.data

import android.content.Context
import dev.apkcontainer.format.ContainerManifest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** Metadata stored next to every generated host APK. */
@Serializable
data class BuildRecord(
    val id: String,
    val apkFileName: String,
    val createdAtEpochMs: Long,
    val sizeBytes: Long,
    val sha256: String,
    val signerCertSha256: String,
    val signatureSchemes: List<String>,
    val manifestChanges: List<String>,
    val checks: List<String>,
    val container: ContainerManifest,
    val durationMs: Long,
)

class BuildRepository(context: Context) {
    val dir: File = File(context.filesDir, "builds").apply { mkdirs() }
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    private val _records = MutableStateFlow<List<BuildRecord>>(emptyList())
    val records: StateFlow<List<BuildRecord>> = _records.asStateFlow()

    fun apkFile(r: BuildRecord) = File(dir, r.apkFileName)
    fun newApkFile(id: String, hostPackage: String) = File(dir, "${hostPackage}-$id.apk")

    suspend fun refresh() = withContext(Dispatchers.IO) {
        _records.value = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty().mapNotNull { f ->
            runCatching { json.decodeFromString(BuildRecord.serializer(), f.readText()) }.getOrNull()
                ?.takeIf { apkFile(it).exists() }
        }.sortedByDescending { it.createdAtEpochMs }
    }

    suspend fun save(r: BuildRecord) = withContext(Dispatchers.IO) {
        File(dir, "${r.id}.json").writeText(json.encodeToString(BuildRecord.serializer(), r))
        refresh()
    }

    fun find(id: String): BuildRecord? = _records.value.firstOrNull { it.id == id }

    suspend fun delete(r: BuildRecord) = withContext(Dispatchers.IO) {
        apkFile(r).delete(); File(dir, "${r.id}.json").delete(); refresh()
    }
}

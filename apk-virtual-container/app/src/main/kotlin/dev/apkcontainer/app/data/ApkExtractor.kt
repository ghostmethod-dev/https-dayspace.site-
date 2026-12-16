package dev.apkcontainer.app.data

import android.content.Context
import dev.apkcontainer.format.Sha256
import java.io.File
import java.io.IOException

data class ExtractedApk(
    val splitName: String?,
    val originalFileName: String,
    val sourcePath: String,
    val file: File,
    val sizeBytes: Long,
    val sha256: String,
)

/**
 * Copies an installed app's APK files (base + every split) into this app's private storage.
 *
 * The originals are only ever opened for reading. Each copy is hashed while it is written and
 * hashed again from disk afterwards; the two SHA-256 values must match the source bytes, and the
 * source must not have changed size during the copy (e.g. because the app was updated).
 */
class ApkExtractor(private val context: Context) {

    fun interface Progress { fun on(fileIndex: Int, fileCount: Int, bytesDone: Long, bytesTotal: Long, message: String?) }

    fun extract(app: InstalledApp, progress: Progress): List<ExtractedApk> {
        val dir = File(context.cacheDir, "extract/${app.packageName}-${app.versionCode}-${System.currentTimeMillis()}")
        if (!dir.mkdirs()) throw IOException("Cannot create $dir")
        val total = app.totalSize
        var done = 0L
        return app.apkFiles.mapIndexed { index, ref ->
            val src = ref.file
            if (!src.canRead()) throw IOException("${src.path} is not readable")
            val sizeBefore = src.length()
            val dst = File(dir, src.name)
            progress.on(index, app.apkFiles.size, done, total, "Copying ${src.name} (${ref.splitName ?: "base"}) from ${src.parent}")
            val (copied, shaWhileCopying) = src.inputStream().use { input ->
                dst.outputStream().use { out -> Sha256.copyAndHash(input, out) { n -> progress.on(index, app.apkFiles.size, done + n, total, null) } }
            }
            if (copied != sizeBefore || src.length() != sizeBefore) throw IOException("${src.name} changed while copying (app updated?)")
            val shaOfCopy = Sha256.of(dst)
            if (shaOfCopy != shaWhileCopying) throw IOException("Verification failed for ${src.name}: copy hash $shaOfCopy != source hash $shaWhileCopying")
            dst.setReadOnly()
            done += copied
            progress.on(index, app.apkFiles.size, done, total, "✓ ${src.name}: $copied bytes, SHA-256 $shaOfCopy (source and copy match)")
            ExtractedApk(ref.splitName, src.name, src.path, dst, copied, shaOfCopy)
        }
    }

    fun discard(files: List<ExtractedApk>) {
        files.map { it.file.parentFile }.distinct().forEach { it?.deleteRecursively() }
    }
}

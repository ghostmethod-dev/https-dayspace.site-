package dev.apkcontainer.app.packaging

import android.content.Context
import android.net.Uri
import dev.apkcontainer.app.BuildConfig
import dev.apkcontainer.app.data.ActivityLog
import dev.apkcontainer.app.data.ApkExtractor
import dev.apkcontainer.app.data.BuildRecord
import dev.apkcontainer.app.data.BuildRepository
import dev.apkcontainer.app.data.ExtractedApk
import dev.apkcontainer.app.data.InstalledApp
import dev.apkcontainer.app.data.SigningKeyStore
import dev.apkcontainer.format.ApkKind
import dev.apkcontainer.format.SourceAppInfo
import dev.apkcontainer.packager.HostApkAssembler
import dev.apkcontainer.packager.PackageNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.coroutineContext

/** Orchestrates extract → verify → icon → assemble → sign → verify, reporting every step. */
class PackagingPipeline(
    private val context: Context,
    private val extractor: ApkExtractor,
    private val signing: SigningKeyStore,
    private val builds: BuildRepository,
    private val log: ActivityLog,
) {
    enum class Step(val label: String) {
        EXTRACT("Extract APK files"),
        VERIFY("Verify SHA-256"),
        ICON("Prepare identity"),
        ASSEMBLE("Embed into host APK"),
        SIGN("Sign host APK"),
        CHECK("Verify output"),
    }

    data class Request(
        val app: InstalledApp,
        val hostLabel: String,
        val hostPackage: String,
        val iconMode: IconMode,
        val customIcon: Uri?,
    )

    data class Progress(val step: Step, val fraction: Float, val message: String?)

    fun validate(r: Request): String? = when {
        r.hostLabel.isBlank() -> "Enter an app name"
        !PackageNames.isValid(r.hostPackage) -> "Invalid package name"
        r.hostPackage == r.app.packageName -> "Package name must differ from the original app (it is never overwritten)"
        r.hostPackage == context.packageName -> "Package name is used by this app"
        runCatching { context.packageManager.getPackageInfo(r.hostPackage, 0) }.isSuccess -> "Another installed app already uses ${r.hostPackage}"
        !r.app.readable -> "The APK files of this app are not readable"
        else -> null
    }

    suspend fun run(r: Request, onProgress: (Progress) -> Unit): BuildRecord = withContext(Dispatchers.IO) {
        val ctx = coroutineContext
        val started = System.currentTimeMillis()
        val tag = r.app.packageName
        fun emit(step: Step, f: Float, m: String?) {
            ctx.ensureActive()
            if (m != null) log.info(tag, m)
            onProgress(Progress(step, f.coerceIn(0f, 1f), m))
        }
        validate(r)?.let { throw IllegalArgumentException(it) }
        log.info(tag, "Build requested: \"${r.hostLabel}\" (${r.hostPackage}) from ${r.app.label} ${r.app.versionName} — ${r.app.apkFiles.size} APK file(s)")

        var extracted: List<ExtractedApk> = emptyList()
        try {
            emit(Step.EXTRACT, 0f, "Extracting ${r.app.apkFiles.size} file(s), ${r.app.totalSize} bytes")
            extracted = extractor.extract(r.app) { _, _, done, total, msg ->
                emit(if (msg?.startsWith("✓") == true) Step.VERIFY else Step.EXTRACT, 0.35f * done / total.coerceAtLeast(1), msg)
            }

            emit(Step.ICON, 0.36f, "Rendering icon (${r.iconMode.label})")
            val iconPng = IconRenderer.render(context, r.iconMode, context.packageManager.getApplicationIcon(r.app.packageName), r.customIcon)
                ?.let { IconRenderer.png(it) }
            val identity = signing.identity()
            emit(Step.ICON, 0.38f, "Signing key: ${identity.subject}")
            val stub = File(context.noBackupFilesDir, "runtime-stub.apk")
            context.assets.open("runtime-stub.apk").use { input -> stub.outputStream().use { input.copyTo(it) } }

            val id = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val out = builds.newApkFile(id, r.hostPackage)
            val spec = HostApkAssembler.Spec(
                hostPackage = r.hostPackage,
                hostLabel = r.hostLabel.trim(),
                iconForegroundPng = iconPng,
                source = SourceAppInfo(r.app.packageName, r.app.label, r.app.versionName, r.app.versionCode, extractorCerts(r.app)),
                packagerName = "APK Virtual Container",
                packagerVersion = BuildConfig.VERSION_NAME,
            )
            val inputs = extracted.map { HostApkAssembler.Input(if (it.splitName == null) ApkKind.BASE else ApkKind.SPLIT, it.splitName, it.originalFileName, it.file, it.sha256) }
            val report = HostApkAssembler(stub).assemble(spec, inputs, identity, File(context.cacheDir, "assemble"), out) { f, m ->
                val step = when { f < 0.75f -> Step.ASSEMBLE; f < 0.88f -> Step.SIGN; else -> Step.CHECK }
                emit(step, 0.4f + 0.6f * f, m.ifEmpty { null })
            }
            val record = BuildRecord(
                id = id, apkFileName = out.name, createdAtEpochMs = spec.createdAtEpochMs, sizeBytes = report.sizeBytes,
                sha256 = report.sha256, signerCertSha256 = report.signerCertSha256, signatureSchemes = report.signatureSchemes,
                manifestChanges = report.manifestChanges, checks = report.checks, container = report.manifest,
                durationMs = System.currentTimeMillis() - started,
            )
            builds.save(record)
            log.ok(tag, "Built ${out.name} (${report.sizeBytes} bytes) in ${record.durationMs} ms")
            record
        } catch (t: Throwable) {
            log.error(tag, "Build failed: ${t.javaClass.simpleName}: ${t.message}")
            throw t
        } finally {
            extractor.discard(extracted)
        }
    }

    private fun extractorCerts(app: InstalledApp) = dev.apkcontainer.app.data.InstalledAppsRepository(context).signingCertSha256(app.packageName)
}

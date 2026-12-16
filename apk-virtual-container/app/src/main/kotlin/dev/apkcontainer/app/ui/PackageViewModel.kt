package dev.apkcontainer.app.ui

import android.app.Application
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.apkcontainer.app.AppGraph
import dev.apkcontainer.app.data.BuildRecord
import dev.apkcontainer.app.data.InstalledApp
import dev.apkcontainer.app.packaging.IconMode
import dev.apkcontainer.app.packaging.IconRenderer
import dev.apkcontainer.app.packaging.PackagingPipeline
import dev.apkcontainer.engine.ApkSet
import dev.apkcontainer.engine.ArchiveInspector
import dev.apkcontainer.engine.CompatibilityAnalyzer
import dev.apkcontainer.packager.PackageNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException

data class HostForm(val label: String = "", val packageName: String = "", val iconMode: IconMode = IconMode.ORIGINAL_BADGED, val customIcon: Uri? = null)

sealed interface CompatState {
    data object Loading : CompatState
    data class Ready(val report: CompatibilityAnalyzer.Report, val launcher: String?, val abis: Map<String, Int>, val dexFiles: Int) : CompatState
    data class Failed(val message: String) : CompatState
}

sealed interface BuildState {
    data object Idle : BuildState
    data class Running(val step: PackagingPipeline.Step, val fraction: Float, val log: List<String>) : BuildState
    data class Done(val record: BuildRecord, val log: List<String>) : BuildState
    data class Failed(val message: String, val log: List<String>) : BuildState
}

class PackageViewModel(private val app: Application, private val graph: AppGraph, val packageName: String) : ViewModel() {
    val installed = MutableStateFlow<InstalledApp?>(null)
    val form = MutableStateFlow(HostForm())
    val compat = MutableStateFlow<CompatState>(CompatState.Loading)
    val iconPreview = MutableStateFlow<ImageBitmap?>(null)
    val formError = MutableStateFlow<String?>(null)
    val build = MutableStateFlow<BuildState>(BuildState.Idle)
    val signerFingerprint = MutableStateFlow<String?>(null)
    private var buildJob: Job? = null

    init {
        viewModelScope.launch {
            val a = graph.apps.load(packageName)
            installed.value = a
            if (a == null) { compat.value = CompatState.Failed("App is no longer installed"); return@launch }
            form.value = HostForm(label = "${a.label} Container", packageName = PackageNames.suggestHostPackage(a.packageName))
            validate(); renderIcon(); analyze(a)
            signerFingerprint.value = withContext(Dispatchers.IO) { runCatching { graph.signing.identity().certificateSha256 }.getOrNull() }
        }
    }

    private suspend fun analyze(a: InstalledApp) {
        compat.value = withContext(Dispatchers.IO) {
            runCatching {
                val set = ApkSet(a.apkFiles.first { it.isBase }.file, a.apkFiles.filter { !it.isBase }.map { ApkSet.Split(it.splitName, it.file) })
                val i = ArchiveInspector.inspect(app, set)
                CompatState.Ready(CompatibilityAnalyzer.analyze(i), i.facts.launcherActivity, i.nativeAbis, i.dexFiles)
            }.getOrElse { CompatState.Failed("${it.javaClass.simpleName}: ${it.message}") }
        }
    }

    fun edit(f: (HostForm) -> HostForm) {
        val before = form.value
        form.update(f)
        validate()
        if (before.iconMode != form.value.iconMode || before.customIcon != form.value.customIcon) viewModelScope.launch { renderIcon() }
    }

    private fun validate() {
        val a = installed.value ?: return
        val f = form.value
        formError.value = graph.pipeline.validate(PackagingPipeline.Request(a, f.label, f.packageName, f.iconMode, f.customIcon))
            ?: if (f.iconMode == IconMode.CUSTOM && f.customIcon == null) "Pick an image for the custom icon" else null
    }

    private suspend fun renderIcon() {
        val f = form.value
        iconPreview.value = withContext(Dispatchers.IO) {
            runCatching {
                IconRenderer.render(app, f.iconMode, graph.icons.drawable(packageName), f.customIcon)?.asImageBitmap()
            }.getOrNull()
        }
    }

    fun startBuild() {
        val a = installed.value ?: return
        if (build.value is BuildState.Running || formError.value != null) return
        val f = form.value
        val log = mutableListOf<String>()
        build.value = BuildState.Running(PackagingPipeline.Step.EXTRACT, 0f, emptyList())
        buildJob = viewModelScope.launch {
            try {
                val record = graph.pipeline.run(PackagingPipeline.Request(a, f.label.trim(), f.packageName.trim(), f.iconMode, f.customIcon)) { p ->
                    synchronized(log) { p.message?.let { log += it } }
                    build.value = BuildState.Running(p.step, p.fraction, synchronized(log) { log.toList() })
                }
                build.value = BuildState.Done(record, log.toList())
            } catch (c: CancellationException) {
                graph.log.warn(packageName, "Build cancelled by user")
                build.value = BuildState.Failed("Cancelled", log.toList())
            } catch (t: Throwable) {
                build.value = BuildState.Failed("${t.javaClass.simpleName}: ${t.message}", log.toList())
            }
        }
    }

    fun cancelBuild() { buildJob?.cancel() }
    fun resetBuild() { if (build.value !is BuildState.Running) build.value = BuildState.Idle }
}

package dev.apkcontainer.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.InstallMobile
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.automirrored.outlined.Launch
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dev.apkcontainer.app.AppGraph
import dev.apkcontainer.app.graph
import dev.apkcontainer.app.data.BuildRecord
import dev.apkcontainer.format.Sha256
import dev.apkcontainer.packager.HostApkAssembler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

class BuildsViewModel(private val graph: AppGraph) : ViewModel() {
    val records = graph.builds.records
    val message = MutableStateFlow<Pair<Boolean, String>?>(null)
    val busy = MutableStateFlow(false)

    init { refresh() }
    fun refresh() = viewModelScope.launch { graph.builds.refresh() }

    private fun op(name: String, block: suspend () -> String) = viewModelScope.launch {
        busy.value = true
        try {
            val m = withContext(Dispatchers.IO) { block() }
            graph.log.ok("builds", m); message.value = true to m
        } catch (t: Throwable) {
            val m = "$name failed: ${t.message}"
            graph.log.error("builds", m); message.value = false to m
        } finally { busy.value = false }
    }

    /** Copies the APK to a user-chosen document and verifies the written bytes. */
    fun export(context: Context, r: BuildRecord, uri: Uri) = op("Export") {
        val src = graph.builds.apkFile(r)
        val (n, sha) = (runCatching { context.contentResolver.openOutputStream(uri, "wt") }.getOrNull() ?: context.contentResolver.openOutputStream(uri, "w"))?.use { out -> src.inputStream().use { Sha256.copyAndHash(it, out) } }
            ?: throw IOException("Cannot open destination")
        val readBack = context.contentResolver.openInputStream(uri)?.use { Sha256.of(it) }
        if (sha != r.sha256 || (readBack != null && readBack != r.sha256)) throw IOException("Exported file hash does not match ($readBack)")
        "Exported ${r.apkFileName} ($n bytes) — SHA-256 verified" + if (readBack == null) " while writing" else " after read-back"
    }

    fun reverify(r: BuildRecord) = op("Verification") {
        val f = graph.builds.apkFile(r)
        val rep = HostApkAssembler(f).verify(f, r.signerCertSha256)
        if (rep.sha256 != r.sha256) throw IOException("File hash changed since build")
        "Re-verified ${r.apkFileName}: " + rep.checks.joinToString("; ")
    }

    fun delete(r: BuildRecord) = op("Delete") { graph.builds.delete(r); "Deleted ${r.apkFileName}" }
}

@Composable
fun BuildsScreen(vm: BuildsViewModel, contentPadding: PaddingValues, onOpen: (String) -> Unit) {
    val records by vm.records.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refresh() }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp, contentPadding.calculateTopPadding() + 8.dp, 16.dp, contentPadding.calculateBottomPadding() + 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (records.isEmpty()) item {
            SectionCard {
                Icon(Icons.Outlined.Inventory2, null, tint = Palette.Muted)
                Text("No host APKs yet", style = MaterialTheme.typography.titleMedium)
                Text("Pick an app in the Apps tab and build a host APK. Generated files are stored privately until you export them.",
                    color = Palette.Muted, style = MaterialTheme.typography.bodySmall)
            }
        }
        items(records, key = { it.id + it.apkFileName }) { r ->
            Card(
                onClick = { onOpen(r.id) }, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth().animateItem(),
                colors = CardDefaults.cardColors(containerColor = Palette.Surface), border = BorderStroke(1.dp, Palette.Stroke),
            ) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(r.container.source.packageName, 44.dp)
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(r.container.host.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(r.container.host.packageName, style = MaterialTheme.typography.bodySmall, color = Palette.Muted, maxLines = 1)
                        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Pill(formatBytes(r.sizeBytes), Palette.Muted)
                            Pill(DateUtils.getRelativeTimeSpanString(r.createdAtEpochMs).toString(), Palette.Blue)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun BuildDetailScreen(vm: BuildsViewModel, id: String, contentPadding: PaddingValues, onDeleted: () -> Unit) {
    val records by vm.records.collectAsStateWithLifecycle()
    val msg by vm.message.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val r = records.firstOrNull { it.id == id }
    var confirmDelete by remember { mutableStateOf(false) }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")) { uri ->
        if (uri != null && r != null) vm.export(ctx, r, uri)
    }
    LaunchedEffect(id) { vm.message.value = null }
    if (r == null) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Build not found", color = Palette.Muted) }; return }
    val file = remember(r) { ctx.graph.builds.apkFile(r) }
    val hostInstalled = remember(r, msg) { runCatching { ctx.packageManager.getPackageInfo(r.container.host.packageName, 0) }.isSuccess }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = contentPadding.calculateTopPadding() + 8.dp, bottom = contentPadding.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        EnterAnimated(0) {
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(r.container.source.packageName, 56.dp)
                    Column(Modifier.padding(start = 14.dp)) {
                        Text(r.container.host.label, style = MaterialTheme.typography.titleLarge)
                        Text(r.container.host.packageName, style = Mono, color = Palette.Muted)
                    }
                }
                KeyValue("Contains", "${r.container.source.label} ${r.container.source.versionName ?: ""} (${r.container.source.packageName})")
                KeyValue("File", r.apkFileName)
                KeyValue("Size", formatBytes(r.sizeBytes))
                KeyValue("APK SHA-256", r.sha256, mono = true)
                KeyValue("Signer cert", Sha256.colonize(r.signerCertSha256), mono = true)
                KeyValue("Schemes", r.signatureSchemes.joinToString(" + "))
            }
        }
        msg?.let { (ok, m) -> SectionCard { Text(m, color = if (ok) Palette.Ok else Palette.Bad, style = MaterialTheme.typography.bodySmall) } }

        EnterAnimated(1) {
            SectionCard("Export") {
                Button({ exporter.launch(r.apkFileName) }, Modifier.fillMaxWidth().height(50.dp), enabled = !busy, shape = RoundedCornerShape(16.dp)) {
                    Icon(Icons.Outlined.SaveAlt, null); Text("  Save to device…")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Action(Icons.Outlined.Share, "Share", Modifier.weight(1f)) { share(ctx, file) }
                    Action(Icons.Outlined.InstallMobile, "Install", Modifier.weight(1f)) { install(ctx, file) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Action(Icons.Outlined.VerifiedUser, "Re-verify", Modifier.weight(1f), enabled = !busy) { vm.reverify(r) }
                    if (hostInstalled) Action(Icons.AutoMirrored.Outlined.Launch, "Open host", Modifier.weight(1f)) {
                        ctx.packageManager.getLaunchIntentForPackage(r.container.host.packageName)?.let { ctx.startActivity(it) }
                    }
                }
                Text("Installing creates a separate app (${r.container.host.packageName}). The original ${r.container.source.packageName} is not affected.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
            }
        }

        EnterAnimated(2) {
            SectionCard("Embedded files") {
                r.container.apks.forEach { a ->
                    Column {
                        Text("${a.splitName ?: "base"} — ${a.originalFileName} · ${formatBytes(a.sizeBytes)}", style = MaterialTheme.typography.bodySmall)
                        Text(a.sha256, style = Mono, color = Palette.Ok)
                    }
                }
            }
        }
        EnterAnimated(3) {
            SectionCard("Verification at build time") {
                (r.manifestChanges.map { "Manifest: $it" } + r.checks).forEach { Text("✓ $it", style = Mono, color = Palette.Text) }
            }
        }
        OutlinedButton({ confirmDelete = true }, Modifier.fillMaxWidth()) { Icon(Icons.Outlined.Delete, null, tint = Palette.Bad); Text("  Delete build", color = Palette.Bad) }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete ${r.apkFileName}?") },
        text = { Text("Only the generated file is deleted. Exported copies and installed hosts are not affected.") },
        confirmButton = { TextButton({ confirmDelete = false; vm.delete(r); onDeleted() }) { Text("Delete", color = Palette.Bad) } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text("Cancel") } },
    )
}

@Composable
private fun Action(icon: ImageVector, label: String, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(onClick, modifier.height(48.dp), enabled = enabled, shape = RoundedCornerShape(14.dp)) { Icon(icon, null); Text("  $label", maxLines = 1) }
}

private fun uriFor(ctx: Context, f: java.io.File): Uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)

private fun share(ctx: Context, f: java.io.File) {
    val i = Intent(Intent.ACTION_SEND).setType("application/vnd.android.package-archive")
        .putExtra(Intent.EXTRA_STREAM, uriFor(ctx, f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    ctx.startActivity(Intent.createChooser(i, "Share host APK"))
}

private fun install(ctx: Context, f: java.io.File) {
    if (!ctx.packageManager.canRequestPackageInstalls()) {
        ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")))
        return
    }
    val i = Intent(Intent.ACTION_VIEW).setDataAndType(uriFor(ctx, f), "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    try { ctx.startActivity(i) } catch (_: ActivityNotFoundException) { }
}

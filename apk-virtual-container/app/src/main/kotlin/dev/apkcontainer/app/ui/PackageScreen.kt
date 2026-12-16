package dev.apkcontainer.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.apkcontainer.app.packaging.IconMode
import dev.apkcontainer.engine.CompatibilityAnalyzer.Severity
import dev.apkcontainer.format.Sha256

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PackageScreen(vm: PackageViewModel, contentPadding: PaddingValues, onBuild: () -> Unit, onRunIsolated: () -> Unit) {
    val app by vm.installed.collectAsStateWithLifecycle()
    val form by vm.form.collectAsStateWithLifecycle()
    val compat by vm.compat.collectAsStateWithLifecycle()
    val icon by vm.iconPreview.collectAsStateWithLifecycle()
    val error by vm.formError.collectAsStateWithLifecycle()
    val fp by vm.signerFingerprint.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.edit { it.copy(customIcon = uri, iconMode = IconMode.CUSTOM) }
    }

    val ctx = androidx.compose.ui.platform.LocalContext.current
    val stubSize = remember { runCatching { ctx.assets.openFd("runtime-stub.apk").use { it.length } }.getOrNull() }
    val a = app
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = contentPadding.calculateTopPadding() + 8.dp, bottom = contentPadding.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (a == null) {
            Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
                if (compat is CompatState.Failed) Text((compat as CompatState.Failed).message, color = Palette.Bad) else CircularProgressIndicator()
            }
            return@Column
        }

        EnterAnimated(0) {
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    AppIcon(a.packageName, 64.dp)
                    Column(Modifier.weight(1f)) {
                        Text(a.label, style = MaterialTheme.typography.titleLarge)
                        Text(a.packageName, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("v${a.versionName} (${a.versionCode})", Palette.Blue)
                    Pill("min ${a.minSdk} · target ${a.targetSdk}", Palette.Muted)
                    Pill(formatBytes(a.totalSize), Palette.Muted)
                    if (a.isSystem) Pill("system app", Palette.Warn)
                }
            }
        }

        EnterAnimated(1) {
            SectionCard("APK files (${a.apkFiles.size}) — read-only source") {
                a.apkFiles.forEach { f ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Pill(if (f.isBase) "BASE" else "SPLIT", if (f.isBase) Palette.Accent else Palette.Blue)
                        Column(Modifier.weight(1f).padding(start = 10.dp)) {
                            Text(f.splitName ?: "base", style = MaterialTheme.typography.bodyMedium)
                            Text(f.file.path, style = Mono, color = Palette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(formatBytes(f.size), style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                    }
                }
            }
        }

        EnterAnimated(2) {
            SectionCard("Run it") {
                Text("Runs a separate, isolated copy of this app in an Android work profile managed by this app. The copy has its own data; the original app is not changed.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                Button(onRunIsolated, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp)) { Text("Run isolated copy") }
            }
        }

        EnterAnimated(2) {
            SectionCard("New host app identity") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(Modifier.size(72.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Color(0xFF10141B)), contentAlignment = Alignment.Center) {
                        val b = icon
                        if (b != null) Image(b, "Host icon preview", Modifier.size(108.dp))
                        else Icon(Icons.Outlined.Inventory2, null, tint = Palette.Accent, modifier = Modifier.size(36.dp))
                    }
                    Text("Launcher icon preview. The host gets its own package name, name and icon; the original app is never modified or replaced.",
                        style = MaterialTheme.typography.bodySmall, color = Palette.Muted, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(form.label, { v -> vm.edit { it.copy(label = v) } }, Modifier.fillMaxWidth(), label = { Text("App name") }, singleLine = true)
                OutlinedTextField(form.packageName, { v -> vm.edit { it.copy(packageName = v.trim()) } }, Modifier.fillMaxWidth(),
                    label = { Text("Package name") }, singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconMode.entries.forEach { m ->
                        FilterChip(form.iconMode == m, {
                            if (m == IconMode.CUSTOM) picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            else vm.edit { it.copy(iconMode = m) }
                        }, label = { Text(m.label) })
                    }
                }
                AnimatedVisibility(error != null) { Text(error.orEmpty(), color = Palette.Bad, style = MaterialTheme.typography.bodySmall) }
            }
        }

        EnterAnimated(3) { CompatibilityCard(compat) }

        EnterAnimated(4) {
            SectionCard("What will be packaged") {
                Bullet("Runtime stub (this project's own code" + (stubSize?.let { ", ${formatBytes(it)}" } ?: "") + ")")
                Bullet("${a.apkFiles.size} APK file(s) copied byte-for-byte as uncompressed assets, each with its SHA-256")
                Bullet("container.json listing the files and hashes")
                Bullet("Nothing else: no downloads, no injected code, no changes to the embedded APKs")
                Bullet("Signed with your on-device key" + (fp?.let { " · SHA-256 ${Sha256.colonize(it).take(29)}…" } ?: ""))
            }
        }

        Button(onClick = { vm.startBuild(); onBuild() }, enabled = error == null, modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(18.dp)) {
            Text("Build host APK", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun Bullet(t: String) = Row { Text("•  ", color = Palette.Accent); Text(t, style = MaterialTheme.typography.bodySmall) }

@Composable
fun CompatibilityCard(state: CompatState) {
    var expanded by remember { mutableStateOf(false) }
    SectionCard("Virtual runtime compatibility", Modifier.animateContentSize()) {
        when (state) {
            CompatState.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Text("  Analysing APK…", color = Palette.Muted)
            }
            is CompatState.Failed -> Text(state.message, color = Palette.Bad)
            is CompatState.Ready -> {
                val r = state.report
                Text("Inside the host: verified code + resource loading and layout preview.", style = MaterialTheme.typography.bodyMedium)
                Text("Full execution: not possible with public Android APIs (${r.blockers.size} blocker(s) below).",
                    style = MaterialTheme.typography.bodyMedium, color = Palette.Warn)
                state.launcher?.let { KeyValue("Launcher", it.substringAfterLast('.')) }
                KeyValue("Dex files", state.dexFiles.toString())
                if (state.abis.isNotEmpty()) KeyValue("Native ABIs", state.abis.keys.joinToString())
                val shown = if (expanded) r.findings else r.findings.take(3)
                shown.forEach { f -> FindingRow(f) }
                if (r.findings.size > 3) TextButton({ expanded = !expanded }) { Text(if (expanded) "Show less" else "Show all ${r.findings.size} findings") }
            }
        }
    }
}

@Composable
fun FindingRow(f: dev.apkcontainer.engine.CompatibilityAnalyzer.Finding) {
    val c = when (f.severity) { Severity.OK -> Palette.Ok; Severity.INFO -> Palette.Blue; Severity.WARNING -> Palette.Warn; Severity.BLOCKER -> Palette.Bad }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.SurfaceHigh).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Pill(f.severity.name, c); Text("  " + f.title, style = MaterialTheme.typography.titleSmall)
        }
        Text(f.detail, style = MaterialTheme.typography.bodySmall, color = Palette.Muted, modifier = Modifier.padding(top = 6.dp))
    }
}


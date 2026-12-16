package dev.apkcontainer.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.apkcontainer.app.packaging.PackagingPipeline.Step

@Composable
fun BuildScreen(vm: PackageViewModel, contentPadding: PaddingValues, onOpenResult: (String) -> Unit, onBack: () -> Unit) {
    val state by vm.build.collectAsStateWithLifecycle()
    BuildContent(state, contentPadding, onOpenResult, onCancel = { vm.cancelBuild() }, onBack = { vm.resetBuild(); onBack() })
}

@Composable
fun BuildContent(state: BuildState, contentPadding: PaddingValues, onOpenResult: (String) -> Unit, onCancel: () -> Unit, onBack: () -> Unit) {
    val log = when (val s = state) { is BuildState.Running -> s.log; is BuildState.Done -> s.log; is BuildState.Failed -> s.log; else -> emptyList() }
    val fraction = when (val s = state) { is BuildState.Running -> s.fraction; is BuildState.Done -> 1f; else -> 0f }
    val animated by animateFloatAsState(fraction, tween(250), label = "progress")
    val current = (state as? BuildState.Running)?.step
    val listState = rememberLazyListState()
    LaunchedEffect(log.size) { if (log.isNotEmpty()) listState.animateScrollToItem(log.size + 1) }

    LazyColumn(
        Modifier.fillMaxSize(), state = listState,
        contentPadding = PaddingValues(16.dp, contentPadding.calculateTopPadding() + 8.dp, 16.dp, contentPadding.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SectionCard {
                AnimatedContent(state::class, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "title") { k ->
                    Text(
                        when (k) { BuildState.Done::class -> "Host APK ready"; BuildState.Failed::class -> "Build stopped"; else -> "Building host APK…" },
                        style = MaterialTheme.typography.headlineSmall,
                    )
                }
                LinearProgressIndicator(progress = { animated }, Modifier.fillMaxWidth().height(8.dp).clip(CircleShape))
                Text("${(animated * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
                Step.entries.forEach { step ->
                    val status = when {
                        state is BuildState.Done -> 2
                        current == null -> if (state is BuildState.Failed) 0 else 0
                        step.ordinal < current.ordinal -> 2
                        step == current -> 1
                        else -> 0
                    }
                    StepRow(step.label, status)
                }
            }
        }
        when (val s = state) {
            is BuildState.Done -> item {
                SectionCard("Result") {
                    KeyValue("File", s.record.apkFileName)
                    KeyValue("Size", formatBytes(s.record.sizeBytes))
                    KeyValue("SHA-256", s.record.sha256, mono = true)
                    KeyValue("Signatures", s.record.signatureSchemes.joinToString(" + "))
                    KeyValue("Duration", "${s.record.durationMs} ms")
                    Button({ onOpenResult(s.record.id) }, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp)) { Text("Export / install") }
                }
            }
            is BuildState.Failed -> item {
                SectionCard("Error") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.ErrorOutline, null, tint = Palette.Bad); Text("  ${s.message}", color = Palette.Bad)
                    }
                    Text("Temporary copies were deleted. The original app was not touched.", style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
                    OutlinedButton(onBack, Modifier.fillMaxWidth()) { Text("Back to configuration") }
                }
            }
            is BuildState.Running -> item { OutlinedButton(onCancel, Modifier.fillMaxWidth()) { Text("Cancel") } }
            BuildState.Idle -> {}
        }
        item { Text("LOG", style = MaterialTheme.typography.labelSmall, color = Palette.Muted) }
        items(log) { line ->
            Text(line, style = Mono, color = if (line.trimStart().startsWith("✓")) Palette.Ok else Palette.Text,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.Surface).padding(8.dp))
        }
    }
}

@Composable
private fun StepRow(label: String, status: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 30.dp)) {
        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
            when (status) {
                2 -> Icon(Icons.Outlined.Check, null, tint = Palette.Ok, modifier = Modifier.size(20.dp))
                1 -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                else -> Box(Modifier.size(8.dp).clip(CircleShape).background(Palette.Stroke))
            }
        }
        Text("  $label", color = if (status == 0) Palette.Muted else Palette.Text, style = MaterialTheme.typography.bodyMedium)
    }
}

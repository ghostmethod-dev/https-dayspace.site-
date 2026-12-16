package dev.apkcontainer.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dev.apkcontainer.app.AppGraph
import dev.apkcontainer.app.data.InstalledApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AppSort(val label: String) { NAME("Name"), SIZE("Size"), UPDATED("Recently updated") }

data class AppsFilter(val query: String = "", val showSystem: Boolean = false, val splitsOnly: Boolean = false, val sort: AppSort = AppSort.NAME)

class AppsViewModel(private val graph: AppGraph) : ViewModel() {
    private val all = MutableStateFlow<List<InstalledApp>?>(null)
    val error = MutableStateFlow<String?>(null)
    val filter = MutableStateFlow(AppsFilter())

    val visible: StateFlow<List<InstalledApp>?> = combine(all, filter) { apps, f ->
        apps?.asSequence()
            ?.filter { f.showSystem || !it.isSystem || it.isUpdatedSystem }
            ?.filter { !f.splitsOnly || it.splitCount > 0 }
            ?.filter { f.query.isBlank() || it.label.contains(f.query, true) || it.packageName.contains(f.query, true) }
            ?.let { s ->
                when (f.sort) {
                    AppSort.NAME -> s.sortedBy { it.label.lowercase() }
                    AppSort.SIZE -> s.sortedByDescending { it.totalSize }
                    AppSort.UPDATED -> s.sortedByDescending { it.lastUpdate }
                }
            }?.toList()
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init { reload() }

    fun reload() = viewModelScope.launch {
        runCatching { graph.apps.loadAll() }
            .onSuccess { all.value = it; graph.log.info("explorer", "Listed ${it.size} installed packages") }
            .onFailure { error.value = it.message; all.value = emptyList(); graph.log.error("explorer", "Could not list apps: $it") }
    }

    fun update(f: (AppsFilter) -> AppsFilter) = filter.update(f)
}

@Composable
fun AppsScreen(vm: AppsViewModel, contentPadding: PaddingValues, onOpen: (String) -> Unit) {
    val apps by vm.visible.collectAsStateWithLifecycle()
    val f by vm.filter.collectAsStateWithLifecycle()
    val err by vm.error.collectAsStateWithLifecycle()
    AppsContent(apps, f, err, contentPadding, { vm.update(it) }, onOpen)
}

@Composable
fun AppsContent(
    apps: List<InstalledApp>?, f: AppsFilter, err: String?, contentPadding: PaddingValues,
    update: ((AppsFilter) -> AppsFilter) -> Unit, onOpen: (String) -> Unit,
) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp, contentPadding.calculateTopPadding() + 8.dp, 16.dp, contentPadding.calculateBottomPadding() + 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            OutlinedTextField(
                value = f.query, onValueChange = { q -> update { it.copy(query = q) } },
                modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(18.dp),
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                trailingIcon = { if (f.query.isNotEmpty()) IconButton({ update { it.copy(query = "") } }) { Icon(Icons.Outlined.Close, "Clear") } },
                placeholder = { Text("Search by name or package") },
            )
        }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { FilterChip(f.showSystem, { update { it.copy(showSystem = !it.showSystem) } }, label = { Text("System apps") }) }
                item { FilterChip(f.splitsOnly, { update { it.copy(splitsOnly = !it.splitsOnly) } }, label = { Text("Split APKs only") }) }
                items(AppSort.entries) { s -> FilterChip(f.sort == s, { update { it.copy(sort = s) } }, label = { Text(s.label) }) }
            }
        }
        err?.let { e -> item { SectionCard("Error") { Text(e, color = Palette.Bad) } } }
        val list = apps
        if (list == null) {
            item { Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        } else {
            item { Text("${list.size} apps", style = MaterialTheme.typography.labelSmall, color = Palette.Muted) }
            if (list.isEmpty()) item { Text("No apps match the current filters.", color = Palette.Muted, modifier = Modifier.padding(16.dp)) }
            items(list, key = { it.packageName }) { app ->
                Box(Modifier.animateItem()) { AppRow(app) { onOpen(app.packageName) } }
            }
        }
    }
}

@Composable
private fun AppRow(app: InstalledApp, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Palette.Surface),
        border = BorderStroke(1.dp, Palette.Stroke),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            AppIcon(app.packageName, 46.dp)
            Column(Modifier.weight(1f)) {
                Text(app.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(app.packageName, style = MaterialTheme.typography.bodySmall, color = Palette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("v${app.versionName ?: app.versionCode}", Palette.Blue)
                    Pill(formatBytes(app.totalSize), Palette.Muted)
                    if (app.splitCount > 0) Pill("${app.splitCount} splits", Palette.Accent)
                    if (app.isSystem) Pill("system", Palette.Warn)
                }
            }
        }
    }
}


package dev.apkcontainer.app.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.apkcontainer.app.data.ActivityLog
import dev.apkcontainer.app.graph
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LogsScreen(contentPadding: PaddingValues) {
    val ctx = LocalContext.current
    val log = ctx.graph.log
    val entries by log.entries.collectAsStateWithLifecycle()
    val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp, contentPadding.calculateTopPadding() + 8.dp, 16.dp, contentPadding.calculateBottomPadding() + 16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        reverseLayout = false,
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({
                    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", log.file)
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share log"))
                }, Modifier.weight(1f)) { Text("Share log file") }
                OutlinedButton({ log.clear() }, Modifier.weight(1f)) { Text("Clear") }
            }
        }
        if (entries.isEmpty()) item { Text("No activity in this session yet. The full history is kept in the log file.", color = Palette.Muted) }
        items(entries.asReversed()) { e ->
            val c = when (e.level) { ActivityLog.Level.OK -> Palette.Ok; ActivityLog.Level.WARN -> Palette.Warn; ActivityLog.Level.ERROR -> Palette.Bad; else -> Palette.Blue }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.Surface).padding(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(e.level.name, c)
                    Text("${fmt.format(Date(e.time))} · ${e.tag}", style = MaterialTheme.typography.labelSmall, color = Palette.Muted, modifier = Modifier.padding(top = 3.dp))
                }
                Text(e.message, style = Mono, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}

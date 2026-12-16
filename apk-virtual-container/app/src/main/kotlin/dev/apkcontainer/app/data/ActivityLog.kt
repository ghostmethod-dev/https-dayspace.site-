package dev.apkcontainer.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Transparent, persistent log of everything the app does (shown on the Logs screen). */
class ActivityLog(context: Context) {
    enum class Level { INFO, OK, WARN, ERROR }
    data class Entry(val time: Long, val level: Level, val tag: String, val message: String)

    val file: File = File(context.filesDir, "logs/activity.log").apply { parentFile?.mkdirs() }
    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries.asStateFlow()
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    fun add(level: Level, tag: String, message: String) {
        val e = Entry(System.currentTimeMillis(), level, tag, message)
        _entries.update { (it + e).takeLast(2000) }
        synchronized(this) {
            runCatching {
                if (file.length() > 2_000_000) file.writeText("")
                file.appendText("${fmt.format(Date(e.time))} ${level.name.padEnd(5)} [$tag] $message\n")
            }
        }
    }

    fun info(tag: String, m: String) = add(Level.INFO, tag, m)
    fun ok(tag: String, m: String) = add(Level.OK, tag, m)
    fun warn(tag: String, m: String) = add(Level.WARN, tag, m)
    fun error(tag: String, m: String) = add(Level.ERROR, tag, m)

    fun clear() { _entries.value = emptyList(); synchronized(this) { file.writeText("") } }
}

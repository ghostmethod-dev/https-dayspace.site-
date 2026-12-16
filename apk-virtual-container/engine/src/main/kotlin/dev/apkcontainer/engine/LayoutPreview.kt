package dev.apkcontainer.engine

import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import android.content.res.Resources
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup

/**
 * A Context that resolves resources, theme and classes from the embedded APK while delegating
 * system services to the host. Used to inflate the embedded app's own layouts — which executes
 * the app's real View code — inside the host's window.
 */
class EmbeddedContext(
    base: Context,
    private val res: Resources,
    private val loader: ClassLoader,
    themeResId: Int,
) : ContextWrapper(base) {
    private val theme: Resources.Theme = res.newTheme().apply {
        applyStyle(if (themeResId != 0) themeResId else android.R.style.Theme_DeviceDefault, true)
    }
    private var inflater: LayoutInflater? = null

    override fun getResources(): Resources = res
    override fun getAssets(): AssetManager = res.assets
    override fun getTheme(): Resources.Theme = theme
    override fun getClassLoader(): ClassLoader = loader
    override fun getApplicationContext(): Context = this

    override fun getSystemService(name: String): Any? {
        if (LAYOUT_INFLATER_SERVICE == name) {
            return inflater ?: LayoutInflater.from(baseContext).cloneInContext(this).also { inflater = it }
        }
        return super.getSystemService(name)
    }
}

/** Enumerates the embedded app's resources through the public Resources name lookup API. */
object ResourceIndex {
    data class Entry(val id: Int, val type: String, val name: String)

    fun enumerate(res: Resources, packageId: Int = 0x7f, wantedTypes: Set<String>? = null, limit: Int = 20_000): List<Entry> {
        val out = mutableListOf<Entry>()
        var emptyTypes = 0
        for (type in 1..0xFF) {
            var found = 0
            var misses = 0
            var entry = 0
            var typeName: String? = null
            while (misses < 256 && entry <= 0xFFFF && out.size < limit) {
                val id = (packageId shl 24) or (type shl 16) or entry
                try {
                    val t = typeName ?: res.getResourceTypeName(id).also { typeName = it }
                    if (wantedTypes == null || t in wantedTypes) out += Entry(id, t, res.getResourceEntryName(id))
                    found++; misses = 0
                } catch (_: Resources.NotFoundException) {
                    misses++
                }
                entry++
                if (typeName != null && wantedTypes != null && typeName !in wantedTypes) break
            }
            if (found == 0 && typeName == null) { if (++emptyTypes >= 3) break } else emptyTypes = 0
        }
        return out
    }
}

object LayoutRenderer {
    sealed interface Result {
        data class Ok(val view: View, val millis: Long) : Result
        data class Failed(val error: Throwable) : Result
    }

    fun inflate(ctx: EmbeddedContext, layoutId: Int, parent: ViewGroup): Result {
        val t0 = System.nanoTime()
        return try {
            val v = LayoutInflater.from(ctx).inflate(layoutId, parent, false)
            Result.Ok(v, (System.nanoTime() - t0) / 1_000_000)
        } catch (t: Throwable) {
            Result.Failed(t)
        }
    }
}

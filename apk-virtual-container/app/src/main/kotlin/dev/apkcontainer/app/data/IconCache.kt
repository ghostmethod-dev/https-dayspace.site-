package dev.apkcontainer.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class IconCache(private val context: Context) {
    private val cache = LruCache<String, ImageBitmap>(300)

    fun peek(packageName: String): ImageBitmap? = cache.get(packageName)

    suspend fun load(packageName: String, sizePx: Int = 144): ImageBitmap? {
        cache.get(packageName)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching { drawable(packageName)?.toBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)?.asImageBitmap() }
                .getOrNull()?.also { cache.put(packageName, it) }
        }
    }

    fun drawable(packageName: String): Drawable? = runCatching { context.packageManager.getApplicationIcon(packageName) }.getOrNull()
}

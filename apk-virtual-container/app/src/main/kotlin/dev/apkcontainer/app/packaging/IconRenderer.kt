package dev.apkcontainer.app.packaging

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.net.Uri
import androidx.core.graphics.drawable.toBitmap
import dev.apkcontainer.packager.HostApkAssembler
import java.io.ByteArrayOutputStream

enum class IconMode(val label: String) {
    ORIGINAL_BADGED("App icon + badge"),
    ORIGINAL("App icon"),
    CUSTOM("Custom image"),
    DEFAULT("Container icon"),
}

/** Renders the host's adaptive-icon foreground (432×432, content inside the 66/108 safe zone). */
object IconRenderer {
    private const val S = HostApkAssembler.ICON_SIZE_PX

    fun render(context: Context, mode: IconMode, appIcon: Drawable?, customUri: Uri?): Bitmap? {
        val src: Bitmap = when (mode) {
            IconMode.DEFAULT -> return null
            IconMode.CUSTOM -> customUri?.let { u -> context.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it) } }
                ?: throw IllegalArgumentException("Pick an image for the custom icon")
            else -> appIcon?.toBitmap(256, 256, Bitmap.Config.ARGB_8888) ?: throw IllegalStateException("App icon unavailable")
        }
        val out = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val content = S * 0.56f
        val o = (S - content) / 2f
        c.drawBitmap(src, null, RectF(o, o, o + content, o + content), p)
        if (mode == IconMode.ORIGINAL_BADGED) {
            val r = S * 0.085f
            val cx = o + content - r * 0.6f
            val cy = o + content - r * 0.6f
            p.color = 0xFF0D1015.toInt(); c.drawCircle(cx, cy, r * 1.25f, p)
            p.color = 0xFF7EE7D6.toInt(); c.drawCircle(cx, cy, r, p)
            p.color = 0xFF0D1015.toInt()
            val b = r * 0.45f
            c.drawRoundRect(RectF(cx - b, cy - b, cx + b, cy + b), b * 0.3f, b * 0.3f, p)
        }
        return out
    }

    fun png(b: Bitmap): ByteArray = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}

package dev.apkcontainer.runtime

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.TextView

/** Tiny programmatic view toolkit for the runtime stub (kept free of AndroidX on purpose). */
object Ui {
    const val BG = 0xFF0D1015.toInt()
    const val CARD = 0xFF161B23.toInt()
    const val STROKE = 0xFF232B36.toInt()
    const val TEXT = 0xFFE8EDF4.toInt()
    const val MUTED = 0xFF8D99A8.toInt()
    const val ACCENT = 0xFF7EE7D6.toInt()
    const val OK = 0xFF5BD68A.toInt()
    const val WARN = 0xFFF2C14E.toInt()
    const val BAD = 0xFFFF6B6B.toInt()
    const val INFO = 0xFF6FA8FF.toInt()

    fun Context.dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    fun Context.column(padding: Int = 0) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(padding), dp(padding), dp(padding), dp(padding))
    }

    fun Context.row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

    fun Context.text(s: CharSequence, size: Float = 14f, color: Int = TEXT, bold: Boolean = false, mono: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
        typeface = when { mono -> Typeface.MONOSPACE; bold -> Typeface.create("sans-serif-medium", Typeface.NORMAL); else -> Typeface.DEFAULT }
        setLineSpacing(0f, 1.15f)
    }

    fun Context.card(title: String? = null): LinearLayout = column(16).apply {
        background = GradientDrawable().apply { cornerRadius = dp(20).toFloat(); setColor(CARD); setStroke(dp(1), STROKE) }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
        title?.let { addView(text(it.uppercase(), 12f, MUTED, bold = true).apply { letterSpacing = 0.08f; setPadding(0, 0, 0, dp(8)) }) }
    }

    fun Context.pill(label: String, color: Int) = text(label, 11f, color, bold = true).apply {
        setPadding(dp(10), dp(4), dp(10), dp(4))
        background = GradientDrawable().apply { cornerRadius = dp(50).toFloat(); setColor(Color.argb(38, Color.red(color), Color.green(color), Color.blue(color))) }
    }

    fun Context.button(label: String, primary: Boolean = true, onClick: () -> Unit) = text(label, 15f, if (primary) BG else TEXT, bold = true).apply {
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            if (primary) setColor(ACCENT) else { setColor(CARD); setStroke(dp(1), STROKE) }
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
        isClickable = true; isFocusable = true
        setOnClickListener { onClick() }
    }

    /** Applies system-bar insets as padding (target SDK 35 is edge-to-edge). */
    fun View.padForSystemBars() {
        val base = intArrayOf(paddingLeft, paddingTop, paddingRight, paddingBottom)
        @Suppress("DEPRECATION")
        setOnApplyWindowInsetsListener { v, insets ->
            val (l, t, r, b) = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.systemBars()).let { listOf(it.left, it.top, it.right, it.bottom) }
            else listOf(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            v.setPadding(base[0] + l, base[1] + t, base[2] + r, base[3] + b)
            insets
        }
    }

    fun View.fadeIn(delay: Long = 0) {
        alpha = 0f; translationY = 24f
        animate().alpha(1f).translationY(0f).setStartDelay(delay).setDuration(280).start()
    }
}

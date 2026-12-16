package dev.apkcontainer.runtime

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.apkcontainer.engine.EmbeddedContext
import dev.apkcontainer.engine.LayoutRenderer
import dev.apkcontainer.engine.ResourceIndex
import dev.apkcontainer.runtime.Ui.card
import dev.apkcontainer.runtime.Ui.column
import dev.apkcontainer.runtime.Ui.dp
import dev.apkcontainer.runtime.Ui.padForSystemBars
import dev.apkcontainer.runtime.Ui.text
import java.util.concurrent.Executors

/**
 * Inflates the embedded app's own layout resources inside this host using the app's Resources,
 * theme and class loader. This really executes the embedded app's View code; layouts that need
 * an Activity of their own (fragments, AppCompat delegates) fail and the error is shown as is.
 */
class LayoutPreviewActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var status: TextView
    private lateinit var stage: FrameLayout
    private lateinit var list: LinearLayout
    private var layouts: List<ResourceIndex.Entry> = emptyList()
    private var ctx: EmbeddedContext? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = column(20)
        root.addView(text("Layout preview", 22f, bold = true))
        status = text("Preparing runtime…", 12f, Ui.MUTED)
        root.addView(status)
        stage = FrameLayout(this).apply {
            background = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(0xFFFFFFFF.toInt()); setStroke(dp(2), Ui.STROKE) }
            clipToOutline = true
        }
        root.addView(stage, LinearLayout.LayoutParams(-1, (resources.displayMetrics.heightPixels * 0.5).toInt()).apply { topMargin = dp(12) })
        val filter = EditText(this).apply { hint = "Filter layouts"; setTextColor(Ui.TEXT); setHintTextColor(Ui.MUTED) }
        root.addView(filter)
        list = column()
        root.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
        root.padForSystemBars()
        setContentView(root)

        filter.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = showList(s?.toString().orEmpty())
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })

        executor.execute {
            try {
                val session = ContainerRuntime.current ?: ContainerRuntime(applicationContext).run { _, _ -> }
                val loader = session.loaded?.classLoader ?: error("Embedded code is not loaded: ${session.loadError}")
                val i = session.inspection
                val launcher = i.activities.firstOrNull { it.name == i.facts.launcherActivity }
                val theme = launcher?.themeResource?.takeIf { it != 0 } ?: i.applicationInfo.theme
                val c = EmbeddedContext(this, i.resources, loader, theme)
                val found = ResourceIndex.enumerate(i.resources, wantedTypes = setOf("layout"))
                runOnUiThread {
                    ctx = c; layouts = found.sortedBy { it.name }
                    status.text = "${layouts.size} layouts from ${i.packageName}. Tap one to inflate it with the app's own classes."
                    showList("")
                }
            } catch (t: Throwable) {
                runOnUiThread { status.text = "Unavailable: $t"; status.setTextColor(Ui.BAD) }
            }
        }
    }

    override fun onDestroy() { executor.shutdownNow(); super.onDestroy() }

    private fun showList(q: String) {
        list.removeAllViews()
        layouts.filter { q.isBlank() || it.name.contains(q, ignoreCase = true) }.take(400).forEach { e ->
            list.addView(text(e.name, 14f).apply {
                setPadding(dp(4), dp(12), dp(4), dp(12))
                setOnClickListener { render(e) }
            })
        }
    }

    private fun render(e: ResourceIndex.Entry) {
        val c = ctx ?: return
        stage.removeAllViews()
        when (val r = LayoutRenderer.inflate(c, e.id, stage)) {
            is LayoutRenderer.Result.Ok -> {
                val lp = r.view.layoutParams ?: ViewGroup.LayoutParams(-1, -1)
                stage.addView(r.view, FrameLayout.LayoutParams(lp.width, lp.height))
                status.setTextColor(Ui.OK)
                status.text = "Inflated ${e.name} (0x${Integer.toHexString(e.id)}) in ${r.millis} ms — ${countViews(r.view)} views"
            }
            is LayoutRenderer.Result.Failed -> {
                status.setTextColor(Ui.BAD)
                val root = generateSequence(r.error) { it.cause }.last()
                status.text = "Could not inflate ${e.name}: ${root.javaClass.simpleName}: ${root.message}"
                stage.addView(card().apply { addView(text(r.error.stackTraceToString().lines().take(14).joinToString("\n"), 10f, Ui.MUTED, mono = true)) })
            }
        }
    }

    private fun countViews(v: View): Int = if (v is ViewGroup) 1 + (0 until v.childCount).sumOf { countViews(v.getChildAt(it)) } else 1
}

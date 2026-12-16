package dev.apkcontainer.runtime

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import dev.apkcontainer.engine.CompatibilityAnalyzer.Severity
import dev.apkcontainer.runtime.Ui.button
import dev.apkcontainer.runtime.Ui.card
import dev.apkcontainer.runtime.Ui.column
import dev.apkcontainer.runtime.Ui.dp
import dev.apkcontainer.runtime.Ui.fadeIn
import dev.apkcontainer.runtime.Ui.padForSystemBars
import dev.apkcontainer.runtime.Ui.pill
import dev.apkcontainer.runtime.Ui.row
import dev.apkcontainer.runtime.Ui.text
import java.util.concurrent.Executors

/** Entry point of every generated host APK. */
class RuntimeActivity : Activity() {

    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var content: LinearLayout
    private lateinit var logBox: LinearLayout
    private lateinit var progress: ProgressBar
    private lateinit var headerIcon: ImageView
    private val report = StringBuilder()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        content = column(20)
        val scroll = ScrollView(this).apply { addView(content); padForSystemBars(); isFillViewport = true }
        setContentView(scroll)

        headerIcon = ImageView(this).apply { setImageDrawable(applicationInfo.loadIcon(packageManager)) }
        val header = row().apply {
            addView(headerIcon, LinearLayout.LayoutParams(dp(56), dp(56)))
            addView(column().apply {
                setPadding(dp(14), 0, 0, 0)
                addView(text(applicationInfo.loadLabel(packageManager), 22f, bold = true))
                addView(text("APK Virtual Container · $packageName", 12f, Ui.MUTED))
            })
        }
        content.addView(header)

        val pipeline = card("Runtime pipeline")
        progress = ProgressBar(this).apply { isIndeterminate = true }
        logBox = column()
        pipeline.addView(progress, LinearLayout.LayoutParams(dp(28), dp(28)).apply { gravity = Gravity.START })
        pipeline.addView(logBox)
        content.addView(pipeline)

        executor.execute {
            try {
                val session = ContainerRuntime(applicationContext).run { stage, line -> runOnUiThread { log(stage, line) } }
                runOnUiThread { showSession(session) }
            } catch (t: Throwable) {
                runOnUiThread { showFatal(t) }
            }
        }
    }

    override fun onDestroy() { executor.shutdownNow(); super.onDestroy() }

    private fun log(stage: ContainerRuntime.Stage, line: String) {
        report.appendLine("[$stage] $line")
        logBox.addView(row().apply {
            setPadding(0, dp(4), 0, dp(4))
            addView(pill(stage.name, Ui.ACCENT))
            addView(text(line, 13f).apply { setPadding(dp(10), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
        }.also { it.fadeIn() })
    }

    private fun showFatal(t: Throwable) {
        progress.visibility = View.GONE
        report.appendLine("FAILED: $t")
        content.addView(card("Runtime stopped").apply {
            addView(text("The container could not be prepared. Nothing was executed.", 15f, Ui.BAD, bold = true))
            addView(text(t.stackTraceToString().lines().take(12).joinToString("\n"), 11f, Ui.MUTED, mono = true).apply { setPadding(0, dp(8), 0, 0) })
        }.also { it.fadeIn() })
        addCopyButton()
    }

    private fun showSession(s: ContainerRuntime.Session) {
        progress.visibility = View.GONE
        val i = s.inspection
        i.icon?.let { headerIcon.setImageDrawable(it.constantState?.newDrawable(resources)?.mutate() ?: it) }

        var delay = 0L
        fun add(v: View) { content.addView(v); v.fadeIn(delay); delay += 70 }

        add(card("Embedded application").apply {
            addView(text(i.label, 18f, bold = true))
            addView(text("${i.packageName} · v${i.versionName ?: "?"} (${i.versionCode}) · min ${i.minSdk} / target ${i.targetSdk}", 12f, Ui.MUTED))
            s.manifest.apks.forEach { apk ->
                addView(column().apply {
                    setPadding(0, dp(10), 0, 0)
                    addView(text("${if (apk.splitName == null) "base" else apk.splitName} — ${apk.originalFileName} · ${Formatter.formatShortFileSize(context, apk.sizeBytes)}", 13f))
                    addView(text("sha256 ${apk.sha256}", 10f, Ui.OK, mono = true))
                })
            }
        })

        add(card("Virtual runtime").apply {
            fun item(ok: Boolean?, label: String, detail: String) = addView(row().apply {
                setPadding(0, dp(6), 0, dp(6))
                addView(pill(when (ok) { true -> "OK"; false -> "FAIL"; null -> "N/A" }, when (ok) { true -> Ui.OK; false -> Ui.BAD; null -> Ui.MUTED }))
                addView(column().apply {
                    setPadding(dp(10), 0, 0, 0)
                    addView(text(label, 14f, bold = true)); addView(text(detail, 12f, Ui.MUTED))
                }, LinearLayout.LayoutParams(0, -2, 1f))
            })
            item(true, "Integrity", "${s.manifest.apks.size} APK file(s) match the SHA-256 recorded at packaging time")
            item(true, "Resources", "Loaded via PackageManager.getResourcesForApplication (no installation)")
            val l = s.loaded
            item(if (!i.facts.hasCode) null else l != null, "Isolated class loader",
                l?.let { "DexClassLoader over ${s.apks.all.size} APK(s), parent = boot class loader" + (it.abi?.let { a -> ", native libs: $a" } ?: "") }
                    ?: s.loadError?.toString() ?: "No code in APK")
            s.probes.forEach { p ->
                item(p.loaded, "${p.role}: ${p.className.substringAfterLast('.')}",
                    if (p.loaded) "extends ${p.superclasses.take(3).joinToString(" → ")}" else p.error ?: "")
            }
        })

        add(card("Can it run fully inside this host?").apply {
            addView(text("No — not with public Android APIs.", 16f, Ui.WARN, bold = true))
            addView(text(
                "This host loaded and verified the app's code and resources, and can render its layouts with the app's own " +
                    "View classes. Starting the app's activities, services and providers requires the system to know them, which " +
                    "only happens for installed packages. Virtualization frameworks work around this with hidden-API hooks; this " +
                    "project deliberately does not bypass Android's protections. See the blockers below.", 13f, Ui.MUTED).apply { setPadding(0, dp(6), 0, 0) })
        })

        add(card("Compatibility findings").apply {
            s.report.findings.forEach { f ->
                val color = when (f.severity) { Severity.OK -> Ui.OK; Severity.INFO -> Ui.INFO; Severity.WARNING -> Ui.WARN; Severity.BLOCKER -> Ui.BAD }
                addView(column().apply {
                    setPadding(0, dp(8), 0, dp(8))
                    addView(row().apply {
                        addView(pill(f.severity.name, color))
                        addView(text(f.title, 14f, bold = true).apply { setPadding(dp(10), 0, 0, 0) })
                    })
                    addView(text(f.detail, 12f, Ui.MUTED).apply { setPadding(0, dp(4), 0, 0) })
                })
                report.appendLine("[${f.severity}] ${f.title}: ${f.detail}")
            }
        })

        if (s.loaded != null) {
            add(button("Preview app layouts in this host") { startActivity(Intent(this, LayoutPreviewActivity::class.java)) })
        }
        addCopyButton()
    }

    private fun addCopyButton() {
        content.addView(button("Copy runtime report", primary = false) {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Runtime report", report.toString()))
        })
    }
}

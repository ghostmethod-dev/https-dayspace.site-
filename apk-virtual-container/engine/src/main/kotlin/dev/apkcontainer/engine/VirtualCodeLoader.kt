package dev.apkcontainer.engine

import android.content.Context
import android.os.Build
import dalvik.system.DexClassLoader
import java.io.File
import java.util.zip.ZipFile

/**
 * Loads the embedded app's code into the host process with the public [DexClassLoader].
 *
 * The loader's parent is the boot class loader, so the embedded app resolves its own copies of
 * any libraries (AndroidX etc.) and never sees the host's classes. Classes are resolved with
 * `initialize = false`: their bytecode is verified and linked, but no static initializers run
 * until something actually uses them.
 */
class VirtualCodeLoader(private val context: Context) {

    data class Loaded(val classLoader: ClassLoader, val nativeLibDir: File?, val abi: String?, val nativeLibs: Int)

    data class ClassProbe(val className: String, val role: String, val loaded: Boolean, val superclasses: List<String>, val error: String?)

    fun load(apks: ApkSet, workDir: File): Loaded {
        apks.all.forEach { require(!it.canWrite()) { "${it.name} must be read-only before loading (Android 14+ requirement)" } }
        val (libDir, abi, count) = extractNativeLibs(apks, File(workDir, "lib"))
        val dexPath = apks.all.filter { hasDex(it) }.joinToString(File.pathSeparator) { it.absolutePath }
        require(dexPath.isNotEmpty()) { "No dex code in the embedded APKs" }
        val parent = Context::class.java.classLoader // BootClassLoader: framework classes only
        val loader = DexClassLoader(dexPath, null, libDir?.absolutePath, parent)
        return Loaded(loader, libDir, abi, count)
    }

    fun probe(loader: ClassLoader, targets: List<Pair<String, String>>): List<ClassProbe> = targets.map { (name, role) ->
        try {
            val c = Class.forName(name, false, loader)
            val chain = generateSequence<Class<*>>(c.superclass) { it.superclass }.map { it.name }.toList()
            ClassProbe(name, role, true, chain, null)
        } catch (t: Throwable) {
            ClassProbe(name, role, false, emptyList(), "${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun hasDex(f: File) = ZipFile(f).use { it.getEntry("classes.dex") != null }

    private fun extractNativeLibs(apks: ApkSet, dir: File): Triple<File?, String?, Int> {
        val present = mutableSetOf<String>()
        apks.all.forEach { f -> ZipFile(f).use { z -> z.entries().asSequence().filter { it.name.startsWith("lib/") && it.name.endsWith(".so") }.forEach { present += it.name.split('/')[1] } } }
        val abi = Build.SUPPORTED_ABIS.firstOrNull { it in present } ?: return Triple(null, null, 0)
        val out = File(dir, abi)
        out.deleteRecursively(); out.mkdirs()
        var n = 0
        apks.all.forEach { f ->
            ZipFile(f).use { z ->
                for (e in z.entries()) {
                    if (!e.name.startsWith("lib/$abi/") || !e.name.endsWith(".so")) continue
                    val name = e.name.substringAfterLast('/')
                    if (name.contains("..")) continue
                    File(out, name).outputStream().use { o -> z.getInputStream(e).use { it.copyTo(o) } }
                    File(out, name).setReadOnly()
                    n++
                }
            }
        }
        return Triple(out, abi, n)
    }
}

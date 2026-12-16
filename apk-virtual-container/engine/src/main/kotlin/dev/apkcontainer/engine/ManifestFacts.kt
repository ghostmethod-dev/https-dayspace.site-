package dev.apkcontainer.engine

import dev.apkcontainer.format.BinaryXml
import java.io.File
import java.util.zip.ZipFile

/**
 * Facts read directly from an APK's compiled AndroidManifest.xml that PackageManager's public
 * archive parser does not expose (intent filters, uses-library, application class, ...).
 */
data class ManifestFacts(
    val packageName: String,
    val applicationClass: String?,
    val appComponentFactory: String?,
    val launcherActivity: String?,
    val sharedUserId: String?,
    val hasCode: Boolean,
    val usesLibraries: List<String>,
    val usesNativeLibraries: List<String>,
    val usesFeatures: List<String>,
    val processNames: Set<String>,
    val metaDataNames: List<String>,
    val isolatedSplits: Boolean,
    val requiredSplitTypes: String?,
) {
    companion object {
        private const val ATTR_HAS_CODE = 0x0101000c
        private const val ATTR_PROCESS = 0x01010011
        private const val ATTR_SHARED_USER_ID = 0x0101000b
        private const val ATTR_ISOLATED_SPLITS = 0x0101054b
        private const val ATTR_APP_COMPONENT_FACTORY = 0x0101057a

        /** Degraded facts from PackageManager only (no intent filters: launcher = first activity). */
        fun fromPackageInfo(pi: android.content.pm.PackageInfo): ManifestFacts {
            val ai = pi.applicationInfo
            return ManifestFacts(
                packageName = pi.packageName, applicationClass = ai?.className,
                appComponentFactory = if (android.os.Build.VERSION.SDK_INT >= 28) ai?.appComponentFactory else null,
                launcherActivity = pi.activities?.firstOrNull()?.name, sharedUserId = pi.sharedUserId,
                hasCode = ai?.let { it.flags and android.content.pm.ApplicationInfo.FLAG_HAS_CODE != 0 } ?: true,
                usesLibraries = ai?.sharedLibraryFiles?.toList().orEmpty(), usesNativeLibraries = emptyList(), usesFeatures = emptyList(),
                processNames = emptySet(), metaDataNames = ai?.metaData?.keySet()?.toList().orEmpty(),
                isolatedSplits = false, requiredSplitTypes = null,
            )
        }

        fun read(apk: File): ManifestFacts = ZipFile(apk).use { zip ->
            val entry = zip.getEntry("AndroidManifest.xml") ?: error("${apk.name} has no AndroidManifest.xml")
            parse(BinaryXml.parse(zip.getInputStream(entry).readBytes()))
        }

        fun parse(xml: BinaryXml): ManifestFacts {
            val els = xml.elements
            val root = els.first { it.name == "manifest" }
            val pkg = root.attributes.first { it.name == "package" }.stringValue!!
            fun qualify(n: String?) = when {
                n == null -> null
                n.startsWith(".") -> pkg + n
                !n.contains('.') -> "$pkg.$n"
                else -> n
            }
            fun BinaryXml.Element.attr(id: Int) = attributes.firstOrNull { it.resourceId == id }
            fun BinaryXml.Element.str(id: Int) = attr(id)?.stringValue

            val app = els.firstOrNull { it.name == "application" }
            var launcher: String? = null
            var currentComponent: String? = null
            var componentDepth = -1
            var inFilter = false
            var hasMain = false
            var hasLauncher = false
            val processes = mutableSetOf<String>()
            val metaData = mutableListOf<String>()
            for (el in els) {
                if (inFilter && el.depth <= componentDepth + 1) inFilter = false
                if (componentDepth >= 0 && el.depth <= componentDepth) { currentComponent = null; componentDepth = -1; inFilter = false }
                when (el.name) {
                    "activity", "activity-alias" -> {
                        currentComponent = qualify(el.str(BinaryXml.ATTR_NAME)); componentDepth = el.depth
                        el.str(ATTR_PROCESS)?.let { processes += it }
                    }
                    "service", "receiver", "provider" -> el.str(ATTR_PROCESS)?.let { processes += it }
                    "intent-filter" -> if (currentComponent != null) { inFilter = true; hasMain = false; hasLauncher = false }
                    "action" -> if (inFilter && el.str(BinaryXml.ATTR_NAME) == "android.intent.action.MAIN") hasMain = true
                    "category" -> if (inFilter && el.str(BinaryXml.ATTR_NAME) == "android.intent.category.LAUNCHER") hasLauncher = true
                    "meta-data" -> el.str(BinaryXml.ATTR_NAME)?.let { metaData += it }
                }
                if (inFilter && hasMain && hasLauncher && launcher == null) launcher = currentComponent
            }
            return ManifestFacts(
                packageName = pkg,
                applicationClass = qualify(app?.str(BinaryXml.ATTR_NAME)),
                appComponentFactory = qualify(app?.str(ATTR_APP_COMPONENT_FACTORY)),
                launcherActivity = launcher,
                sharedUserId = root.str(ATTR_SHARED_USER_ID),
                hasCode = app?.attr(ATTR_HAS_CODE)?.let { it.data != 0 } ?: true,
                usesLibraries = els.filter { it.name == "uses-library" }.mapNotNull { it.str(BinaryXml.ATTR_NAME) },
                usesNativeLibraries = els.filter { it.name == "uses-native-library" }.mapNotNull { it.str(BinaryXml.ATTR_NAME) },
                usesFeatures = els.filter { it.name == "uses-feature" }.mapNotNull { it.str(BinaryXml.ATTR_NAME) },
                processNames = processes,
                metaDataNames = metaData,
                isolatedSplits = root.attr(ATTR_ISOLATED_SPLITS)?.let { it.data != 0 } ?: false,
                requiredSplitTypes = root.attributes.firstOrNull { it.name == "requiredSplitTypes" }?.stringValue,
            )
        }
    }
}

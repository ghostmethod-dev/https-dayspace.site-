package dev.apkcontainer.packager

import dev.apkcontainer.format.BinaryXml

/**
 * Applies the host identity (package name + label) to the runtime stub's compiled manifest.
 *
 * Component class names are left untouched (they are fully-qualified after manifest merging and
 * must keep matching the classes in the stub's dex). Only values that are scoped to the package
 * name are renamed: the `package` attribute, provider authorities and permission names.
 */
object ManifestRewriter {
    data class Result(val bytes: ByteArray, val oldPackage: String, val renamedValues: List<String>)

    fun rewrite(manifest: ByteArray, newPackage: String, newLabel: String): Result {
        PackageNames.requireValid(newPackage)
        require(newLabel.isNotBlank()) { "Label must not be blank" }
        val xml = BinaryXml.parse(manifest)
        val root = requireNotNull(xml.element("manifest")) { "No <manifest> element" }
        val pkgAttr = requireNotNull(root.attributes.firstOrNull { it.name == "package" && it.namespace == null }) {
            "<manifest> has no package attribute"
        }
        val oldPackage = requireNotNull(pkgAttr.stringValue)
        val log = mutableListOf<String>()
        pkgAttr.setString(newPackage)
        log += "package: $oldPackage -> $newPackage"

        fun renamePrefixed(value: String?): String? =
            when {
                value == null -> null
                value == oldPackage -> newPackage
                value.startsWith("$oldPackage.") -> newPackage + value.removePrefix(oldPackage)
                else -> null
            }

        var labelled = false
        for (el in xml.elements) {
            for (a in el.attributes) {
                when {
                    el.name == "application" && a.resourceId == BinaryXml.ATTR_LABEL -> {
                        a.setString(newLabel); labelled = true; log += "application label -> \"$newLabel\""
                    }
                    (el.name == "activity" || el.name == "activity-alias") && a.resourceId == BinaryXml.ATTR_LABEL -> {
                        a.setString(newLabel); log += "${el.name} label -> \"$newLabel\""
                    }
                    a.resourceId == BinaryXml.ATTR_AUTHORITIES && el.name == "provider" -> {
                        val v = a.stringValue
                        val renamed = v?.split(';')?.joinToString(";") { renamePrefixed(it) ?: it }
                        if (renamed != null && renamed != v) { a.setString(renamed); log += "authorities $v -> $renamed" }
                    }
                    a.resourceId == BinaryXml.ATTR_NAME && el.name in PERMISSION_ELEMENTS -> {
                        val v = a.stringValue
                        renamePrefixed(v)?.let { a.setString(it); log += "${el.name} $v -> $it" }
                    }
                }
            }
        }
        require(labelled) { "<application> in the runtime stub has no android:label" }
        return Result(xml.toByteArray(), oldPackage, log)
    }

    private val PERMISSION_ELEMENTS = setOf("permission", "uses-permission", "permission-tree", "permission-group")
}

object PackageNames {
    private val SEGMENT = Regex("[A-Za-z][A-Za-z0-9_]*")

    fun isValid(name: String): Boolean {
        if (name.length > 255) return false
        val parts = name.split('.')
        return parts.size >= 2 && parts.all { SEGMENT.matches(it) }
    }

    fun requireValid(name: String) = require(isValid(name)) {
        "\"$name\" is not a valid Android package name (needs ≥2 segments, each starting with a letter)"
    }

    /** Suggests a host package name derived from (but never equal to) the source package. */
    fun suggestHostPackage(sourcePackage: String): String {
        val tail = sourcePackage.split('.').joinToString("_") { it.replace(Regex("[^A-Za-z0-9_]"), "_") }
        return "dev.apkcontainer.host.$tail"
    }
}

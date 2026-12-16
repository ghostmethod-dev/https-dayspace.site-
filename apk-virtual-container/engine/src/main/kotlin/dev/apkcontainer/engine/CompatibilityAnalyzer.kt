package dev.apkcontainer.engine

import android.content.pm.PackageInfo
import android.os.Build

/**
 * Produces a factual compatibility report for running an APK inside a host application using
 * only public Android APIs. Every finding is derived from the APK itself and the current device;
 * nothing is assumed or hard-coded per app.
 */
object CompatibilityAnalyzer {

    enum class Severity { OK, INFO, WARNING, BLOCKER }

    data class Finding(val severity: Severity, val title: String, val detail: String)

    data class Report(val findings: List<Finding>) {
        val blockers get() = findings.filter { it.severity == Severity.BLOCKER }
        /** Whether the container's capabilities (code + resource loading, layout preview) apply. */
        val inspectionPossible get() = findings.none { it.severity == Severity.BLOCKER && it.title in HARD_INSPECTION_BLOCKERS }
        /** Full, unmodified execution of the app's components inside the host: never possible via public APIs. */
        val fullExecutionPossible = false
    }

    private val HARD_INSPECTION_BLOCKERS = setOf(TITLE_ABI, TITLE_MIN_SDK)
    private const val TITLE_ABI = "No native code for this device"
    private const val TITLE_MIN_SDK = "Requires a newer Android version"

    fun analyze(i: ArchiveInspection, hostPermissions: Set<String> = emptySet()): Report {
        val f = mutableListOf<Finding>()
        val sdk = Build.VERSION.SDK_INT

        f += Finding(Severity.OK, "Archive parsed",
            "PackageManager parsed ${i.apks.all.size} APK file(s): ${i.activities.size} activities, ${i.services.size} services, " +
                "${i.receivers.size} receivers, ${i.providers.size} providers, ${i.dexFiles} dex file(s).")

        if (i.minSdk > sdk) f += Finding(Severity.BLOCKER, TITLE_MIN_SDK, "minSdk ${i.minSdk} > device API $sdk.")

        if (i.nativeAbis.isNotEmpty()) {
            val supported = Build.SUPPORTED_ABIS.toList()
            val match = supported.firstOrNull { it in i.nativeAbis }
            f += if (match == null) Finding(Severity.BLOCKER, TITLE_ABI,
                "APK ships ${i.nativeAbis.keys.joinToString()} libraries; device supports ${supported.joinToString()}.")
            else Finding(Severity.INFO, "Native code", "${i.nativeAbis[match]} native librar(ies) for $match; they can be extracted for the class loader's library path.")
        }

        if (!i.facts.hasCode) f += Finding(Severity.INFO, "Resource-only APK", "android:hasCode=false — the APK contains no code to load.")

        // --- Fundamental platform restrictions (these are why full virtualization is impossible) ---
        if (i.activities.isNotEmpty()) f += Finding(Severity.BLOCKER, "Activities are not registered with the system",
            "Android's ActivityManager only starts activities declared in an installed package's manifest. The host's manifest " +
                "cannot declare ${i.activities.size} foreign activities, and redirecting launches to stub activities requires " +
                "hooking ActivityThread/Instrumentation through non-SDK (hidden) APIs, which Android restricts and this project refuses to bypass.")
        i.facts.applicationClass?.let {
            f += Finding(Severity.BLOCKER, "Custom Application class",
                "$it expects to be the process Application, attached by the framework (Application.attach is not public API).")
        }
        if (i.services.isNotEmpty()) f += Finding(Severity.BLOCKER, "Services cannot run",
            "${i.services.size} service(s) must be declared in the manifest of the running package to be started or bound.")
        if (i.providers.isNotEmpty()) f += Finding(Severity.BLOCKER, "Content providers cannot be published",
            "${i.providers.size} provider(s) (authorities: ${i.providers.joinToString { it.authority ?: "?" }}) can only be installed by the framework from a manifest.")
        if (i.receivers.isNotEmpty()) f += Finding(Severity.WARNING, "Manifest receivers",
            "${i.receivers.size} manifest receiver(s) would not receive broadcasts; only runtime-registered receivers are possible.")
        i.facts.sharedUserId?.let { f += Finding(Severity.BLOCKER, "sharedUserId", "Declares sharedUserId=$it, which requires installation with a matching signature.") }

        // --- Identity-bound behaviour ---
        f += Finding(Severity.WARNING, "Different package name and signature",
            "Code running in the host sees the host's package name and signing certificate. Apps that check their signature, use " +
                "Google Play Integrity/licensing, or rely on per-package server registration will refuse to work.")
        val gms = i.facts.metaDataNames.filter { it.startsWith("com.google.android.gms") || it.startsWith("com.google.firebase") }
        if (gms.isNotEmpty()) f += Finding(Severity.WARNING, "Google Play services / Firebase",
            "Uses ${gms.size} Play services/Firebase setting(s); API keys and push tokens are bound to the original package name and certificate.")

        val dangerous = dangerousPermissions(i.packageInfo).filter { it !in hostPermissions }
        if (dangerous.isNotEmpty()) f += Finding(Severity.WARNING, "Runtime permissions not available",
            "Requests ${dangerous.size} dangerous permission(s) the host does not declare: ${dangerous.joinToString { it.substringAfterLast('.') }}.")

        if (i.facts.processNames.isNotEmpty()) f += Finding(Severity.WARNING, "Multiple processes",
            "Components run in extra processes (${i.facts.processNames.joinToString()}), which only the framework can create for an installed package.")
        if (i.facts.usesLibraries.isNotEmpty()) f += Finding(Severity.INFO, "Shared libraries",
            "Uses ${i.facts.usesLibraries.joinToString()} — only available if the host also links them.")
        val featureSplits = i.apks.splits.filter { s -> s.name?.startsWith("config.") != true }
        if (featureSplits.isNotEmpty() || i.facts.isolatedSplits) f += Finding(Severity.INFO, "Feature splits",
            "${featureSplits.size} feature split(s)${if (i.facts.isolatedSplits) ", isolatedSplits=true" else ""}; all splits are added to one class loader.")
        if (i.apks.splits.isNotEmpty()) f += Finding(Severity.OK, "Split APKs embedded",
            "${i.apks.splits.size} split(s): ${i.apks.splits.joinToString { it.name ?: it.file.name }}.")
        if (i.facts.hasCode && i.dexFiles > 0) f += Finding(Severity.OK, "Code can be loaded",
            "${i.dexFiles} dex file(s) can be loaded with DexClassLoader from a read-only copy (public API).")
        f += Finding(Severity.OK, "Resources can be loaded",
            "PackageManager.getResourcesForApplication() opened the archive's resources (label \"${i.label}\").")

        return Report(f.sortedByDescending { it.severity.ordinal })
    }

    @Suppress("DEPRECATION")
    private fun dangerousPermissions(pi: PackageInfo): List<String> =
        pi.requestedPermissions.orEmpty().filter { it in KNOWN_DANGEROUS }

    // Platform "dangerous" protection-level permissions (from the framework manifest).
    private val KNOWN_DANGEROUS = setOf(
        "android.permission.READ_CALENDAR", "android.permission.WRITE_CALENDAR", "android.permission.CAMERA",
        "android.permission.READ_CONTACTS", "android.permission.WRITE_CONTACTS", "android.permission.GET_ACCOUNTS",
        "android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION", "android.permission.ACCESS_BACKGROUND_LOCATION",
        "android.permission.RECORD_AUDIO", "android.permission.READ_PHONE_STATE", "android.permission.READ_PHONE_NUMBERS",
        "android.permission.CALL_PHONE", "android.permission.ANSWER_PHONE_CALLS", "android.permission.READ_CALL_LOG",
        "android.permission.WRITE_CALL_LOG", "android.permission.ADD_VOICEMAIL", "android.permission.USE_SIP",
        "android.permission.BODY_SENSORS", "android.permission.SEND_SMS", "android.permission.RECEIVE_SMS",
        "android.permission.READ_SMS", "android.permission.RECEIVE_WAP_PUSH", "android.permission.RECEIVE_MMS",
        "android.permission.READ_EXTERNAL_STORAGE", "android.permission.WRITE_EXTERNAL_STORAGE",
        "android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO", "android.permission.READ_MEDIA_AUDIO",
        "android.permission.POST_NOTIFICATIONS", "android.permission.NEARBY_WIFI_DEVICES", "android.permission.BLUETOOTH_CONNECT",
        "android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_ADVERTISE", "android.permission.ACTIVITY_RECOGNITION",
        "android.permission.UWB_RANGING", "android.permission.ACCESS_MEDIA_LOCATION",
    )

}

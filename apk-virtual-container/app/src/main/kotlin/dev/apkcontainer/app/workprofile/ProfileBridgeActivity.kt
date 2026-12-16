package dev.apkcontainer.app.workprofile

import android.app.Activity
import android.app.AlertDialog
import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import dev.apkcontainer.packager.PackageNames

/**
 * Runs in the work profile (it is disabled in the personal profile). The personal copy of this
 * app sends it requests through Android's cross-profile intent forwarder. Actions that add or
 * remove an app always ask the user first, so no other app can use the bridge silently.
 */
class ProfileBridgeActivity : Activity() {
    private val dpm by lazy { getSystemService(DevicePolicyManager::class.java) }
    private val admin by lazy { WorkProfileAdminReceiver.component(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!dpm.isProfileOwnerApp(packageName)) return done(false, "Not running in this app's work profile")
        val pkg = intent.getStringExtra(ProfileContract.EXTRA_PACKAGE)
        val needsPkg = intent.action != ProfileContract.ACTION_PING && intent.action != ProfileContract.ACTION_LIST
        if (needsPkg && (pkg == null || !PackageNames.isValid(pkg) || pkg == packageName)) return done(false, "Invalid package")
        try {
            when (intent.action) {
                ProfileContract.ACTION_PING -> done(true, "Work profile ready")
                ProfileContract.ACTION_LIST -> list()
                ProfileContract.ACTION_CLONE -> confirm("Add an isolated copy of ${label(pkg!!)} to the work profile?", "Add") { clone(pkg) }
                ProfileContract.ACTION_LAUNCH -> launch(pkg!!)
                ProfileContract.ACTION_FREEZE -> { dpm.setApplicationHidden(admin, pkg, true); done(true, "Frozen $pkg") }
                ProfileContract.ACTION_UNFREEZE -> { dpm.setApplicationHidden(admin, pkg, false); done(true, "Unfrozen $pkg") }
                ProfileContract.ACTION_REMOVE -> {
                    dpm.setApplicationHidden(admin, pkg, false)
                    startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")))
                    done(true, "Uninstall requested for the work-profile copy of $pkg")
                }
                else -> done(false, "Unknown action ${intent.action}")
            }
        } catch (t: Throwable) {
            done(false, "${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun clone(pkg: String) {
        if (Build.VERSION.SDK_INT < 28) return done(false, "Cloning needs Android 9 or newer")
        if (isInstalledHere(pkg)) { dpm.setApplicationHidden(admin, pkg, false); return done(true, "$pkg is already in the work profile") }
        val ok = dpm.installExistingPackage(admin, pkg)
        done(ok, if (ok) "Added ${label(pkg)} to the work profile" else "Android refused to add $pkg (is it installed in the personal profile?)")
    }

    private fun launch(pkg: String) {
        if (dpm.isApplicationHidden(admin, pkg)) dpm.setApplicationHidden(admin, pkg, false)
        val i = packageManager.getLaunchIntentForPackage(pkg) ?: return done(false, "$pkg has no launcher activity in the work profile")
        startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        done(true, "Started ${label(pkg)} in the work profile")
    }

    @Suppress("DEPRECATION")
    private fun list() {
        val apps = packageManager.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)
            .filter { it.packageName != packageName && it.flags and ApplicationInfo.FLAG_SYSTEM == 0 && it.flags and ApplicationInfo.FLAG_INSTALLED != 0 }
            .map { it.packageName }
        val frozen = apps.filter { dpm.isApplicationHidden(admin, it) }
        setResult(RESULT_OK, Intent().putExtra(ProfileContract.EXTRA_OK, true)
            .putStringArrayListExtra(ProfileContract.EXTRA_PACKAGES, ArrayList(apps))
            .putStringArrayListExtra(ProfileContract.EXTRA_FROZEN, ArrayList(frozen)))
        finish()
    }

    @Suppress("DEPRECATION")
    private fun isInstalledHere(pkg: String) = runCatching {
        packageManager.getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES).flags and ApplicationInfo.FLAG_INSTALLED != 0
    }.getOrDefault(false)

    private fun label(pkg: String) = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)

    private fun confirm(message: String, positive: String, action: () -> Unit) {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("APK Virtual Container")
            .setMessage(message)
            .setPositiveButton(positive) { _, _ -> runCatching(action).onFailure { done(false, it.message ?: it.toString()) } }
            .setNegativeButton("Cancel") { _, _ -> done(false, "Cancelled") }
            .setOnCancelListener { done(false, "Cancelled") }
            .show()
    }

    private fun done(ok: Boolean, message: String) {
        setResult(RESULT_OK, Intent().putExtra(ProfileContract.EXTRA_OK, ok).putExtra(ProfileContract.EXTRA_MESSAGE, message))
        finish()
    }
}

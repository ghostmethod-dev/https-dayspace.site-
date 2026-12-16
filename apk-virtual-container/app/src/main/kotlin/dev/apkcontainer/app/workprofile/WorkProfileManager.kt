package dev.apkcontainer.app.workprofile

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.UserManager

/** Personal-profile side of the work-profile feature. */
class WorkProfileManager(private val context: Context) {
    private val dpm get() = context.getSystemService(DevicePolicyManager::class.java)

    enum class State { UNSUPPORTED, NOT_ALLOWED, NOT_SET_UP, READY, PAUSED, INSIDE_PROFILE }

    fun state(): State {
        if (dpm.isProfileOwnerApp(context.packageName)) return State.INSIDE_PROFILE
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_MANAGED_USERS)) return State.UNSUPPORTED
        if (bridgeIntent(ProfileContract.ACTION_PING) != null) {
            return if (isProfilePaused()) State.PAUSED else State.READY
        }
        return if (dpm.isProvisioningAllowed(DevicePolicyManager.ACTION_PROVISION_MANAGED_PROFILE)) State.NOT_SET_UP else State.NOT_ALLOWED
    }

    /** True when the user has turned work apps off (quiet mode). */
    private fun isProfilePaused(): Boolean {
        val um = context.getSystemService(UserManager::class.java)
        return um.userProfiles.any { it != android.os.Process.myUserHandle() && um.isQuietModeEnabled(it) }
    }

    fun provisioningIntent(): Intent = Intent(DevicePolicyManager.ACTION_PROVISION_MANAGED_PROFILE)
        .putExtra(DevicePolicyManager.EXTRA_PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME, WorkProfileAdminReceiver.component(context))
        .apply { if (Build.VERSION.SDK_INT < 33) @Suppress("DEPRECATION") putExtra(DevicePolicyManager.EXTRA_PROVISIONING_SKIP_ENCRYPTION, true) }

    /**
     * Builds an intent that Android forwards to the bridge in the work profile. The target is
     * pinned to the system's cross-profile forwarder, so it can never resolve to another app.
     */
    fun bridgeIntent(action: String, pkg: String? = null): Intent? {
        val i = Intent(action).addCategory(Intent.CATEGORY_DEFAULT)
        pkg?.let { i.putExtra(ProfileContract.EXTRA_PACKAGE, it) }
        @Suppress("DEPRECATION")
        val target = context.packageManager.queryIntentActivities(i, PackageManager.MATCH_DEFAULT_ONLY)
            .firstOrNull { it.activityInfo.packageName == "android" } ?: return null
        return i.setComponent(ComponentName(target.activityInfo.packageName, target.activityInfo.name))
    }
}

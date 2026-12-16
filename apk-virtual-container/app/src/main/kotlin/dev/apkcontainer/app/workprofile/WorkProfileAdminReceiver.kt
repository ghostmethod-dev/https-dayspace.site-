package dev.apkcontainer.app.workprofile

import android.app.Activity
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Bundle

class WorkProfileAdminReceiver : DeviceAdminReceiver() {
    override fun onProfileProvisioningComplete(context: Context, intent: Intent) {
        ProfileSetup.finish(context)
    }

    companion object {
        fun component(context: Context) = ComponentName(context, WorkProfileAdminReceiver::class.java)
    }
}

/** Runs inside the new work profile once Android has created it. Idempotent. */
object ProfileSetup {
    fun finish(context: Context) {
        val dpm = context.getSystemService(DevicePolicyManager::class.java)
        if (!dpm.isProfileOwnerApp(context.packageName)) return
        val admin = WorkProfileAdminReceiver.component(context)
        dpm.setProfileName(admin, "APK Container profile")
        // Let the personal copy of this app reach the bridge (and only the bridge) in this profile.
        dpm.clearCrossProfileIntentFilters(admin)
        val filter = IntentFilter().apply { ProfileContract.ALL.forEach(::addAction); addCategory(Intent.CATEGORY_DEFAULT) }
        dpm.addCrossProfileIntentFilter(admin, filter, DevicePolicyManager.FLAG_PARENT_CAN_ACCESS_MANAGED)
        context.packageManager.setComponentEnabledSetting(
            ComponentName(context, ProfileBridgeActivity::class.java),
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP,
        )
        dpm.setProfileEnabled(admin)
    }
}

/** Android 10+ asks the admin app which provisioning mode it wants; we only support a work profile. */
class GetProvisioningModeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_OK, Intent().putExtra(DevicePolicyManager.EXTRA_PROVISIONING_MODE, DevicePolicyManager.PROVISIONING_MODE_MANAGED_PROFILE))
        finish()
    }
}

/** Launched by Android inside the new profile at the end of provisioning (ADMIN_POLICY_COMPLIANCE / PROVISIONING_SUCCESSFUL). */
class PolicyComplianceActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ProfileSetup.finish(this)
        setResult(RESULT_OK)
        finish()
    }
}

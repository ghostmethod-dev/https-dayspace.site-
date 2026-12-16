package dev.apkcontainer.app.workprofile

/** Actions understood by [ProfileBridgeActivity], the work-profile copy of this app. */
object ProfileContract {
    const val ACTION_PING = "dev.apkcontainer.profile.PING"
    const val ACTION_LIST = "dev.apkcontainer.profile.LIST"
    const val ACTION_CLONE = "dev.apkcontainer.profile.CLONE"
    const val ACTION_LAUNCH = "dev.apkcontainer.profile.LAUNCH"
    const val ACTION_FREEZE = "dev.apkcontainer.profile.FREEZE"
    const val ACTION_UNFREEZE = "dev.apkcontainer.profile.UNFREEZE"
    const val ACTION_REMOVE = "dev.apkcontainer.profile.REMOVE"

    val ALL = listOf(ACTION_PING, ACTION_LIST, ACTION_CLONE, ACTION_LAUNCH, ACTION_FREEZE, ACTION_UNFREEZE, ACTION_REMOVE)

    const val EXTRA_PACKAGE = "package"
    const val EXTRA_OK = "ok"
    const val EXTRA_MESSAGE = "message"
    const val EXTRA_PACKAGES = "packages"
    const val EXTRA_FROZEN = "frozen"
}

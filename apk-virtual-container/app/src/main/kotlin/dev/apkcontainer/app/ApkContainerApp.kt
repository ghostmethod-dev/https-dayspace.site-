package dev.apkcontainer.app

import android.app.Application
import android.content.Context
import dev.apkcontainer.app.data.ActivityLog
import dev.apkcontainer.app.data.ApkExtractor
import dev.apkcontainer.app.data.BuildRepository
import dev.apkcontainer.app.data.IconCache
import dev.apkcontainer.app.data.InstalledAppsRepository
import dev.apkcontainer.app.data.SigningKeyStore
import dev.apkcontainer.app.packaging.PackagingPipeline

/** Manual dependency graph (small app, no DI framework needed). */
class AppGraph(context: Context) {
    val log = ActivityLog(context)
    val apps = InstalledAppsRepository(context)
    val icons = IconCache(context)
    val extractor = ApkExtractor(context)
    val signing = SigningKeyStore(context)
    val builds = BuildRepository(context)
    val pipeline = PackagingPipeline(context, extractor, signing, builds, log)
}

class ApkContainerApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
    }
}

val Context.graph: AppGraph get() = (applicationContext as ApkContainerApp).graph

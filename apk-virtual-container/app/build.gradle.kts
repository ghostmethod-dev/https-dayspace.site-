import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

/** Copies the runtime stub APK built by :runtime into this app's generated assets. */
abstract class CopyRuntimeStubTask : DefaultTask() {
    @get:InputFile abstract val stubApk: RegularFileProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val dir = outputDir.get().asFile
        dir.deleteRecursively(); dir.mkdirs()
        stubApk.get().asFile.copyTo(File(dir, "runtime-stub.apk"), overwrite = true)
    }
}

val copyRuntimeStub = tasks.register<CopyRuntimeStubTask>("copyRuntimeStub") {
    dependsOn(":runtime:assembleRelease")
    stubApk.set(project(":runtime").layout.buildDirectory.file("outputs/apk/release/runtime-release-unsigned.apk"))
}

android {
    namespace = "dev.apkcontainer.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "dev.apkcontainer.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }
    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    androidResources {
        // The runtime stub is embedded verbatim; never let aapt touch it.
        noCompress += "apk"
    }
    packaging {
        resources.excludes += setOf(
            "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
            "META-INF/BCKEY.DSA", "META-INF/BCKEY.SF",
            "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*",
        )
    }
    lint { checkReleaseBuilds = false }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(copyRuntimeStub, CopyRuntimeStubTask::outputDir)
    }
}

dependencies {
    implementation(project(":packager"))
    implementation(project(":engine"))
    implementation(libs.core.ktx)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.navigation.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.compose.animation)
    implementation(libs.kotlinx.coroutines.android)
    debugImplementation(libs.compose.ui.tooling)
    testImplementation(libs.junit)
}

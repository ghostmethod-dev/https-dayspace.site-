plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "dev.apkcontainer.engine"
    compileSdk = 36
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    // Deliberately no AndroidX here: the engine is linked into the runtime stub, whose manifest
    // must stay free of library-contributed components/permissions.
    api(project(":container-format"))
}

dependencies { testImplementation(libs.junit) }

tasks.withType<Test>().configureEach {
    dependsOn(":runtime:assembleRelease", ":app:assembleDebug")
    systemProperty("stubApk", rootProject.file("runtime/build/outputs/apk/release/runtime-release-unsigned.apk").absolutePath)
    systemProperty("realApk", rootProject.file("app/build/outputs/apk/debug/app-debug.apk").absolutePath)
}

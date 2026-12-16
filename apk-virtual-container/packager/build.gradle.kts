plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { jvmToolchain(21); compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    api(project(":container-format"))
    api(libs.apksig)
    implementation(libs.bcpkix)
    implementation(libs.bcprov)
    testImplementation(libs.junit)
}

// The end-to-end test assembles a host APK from the real runtime stub produced by :runtime.
val stubApk = project(":runtime").layout.buildDirectory.file("outputs/apk/release/runtime-release-unsigned.apk")
val realApk = project(":app").layout.buildDirectory.file("outputs/apk/debug/app-debug.apk")
tasks.test {
    dependsOn(":runtime:assembleRelease", ":app:assembleDebug")
    systemProperty("realApk", realApk.get().asFile.absolutePath)
    systemProperty("stubApk", stubApk.get().asFile.absolutePath)
    systemProperty("testOutDir", layout.buildDirectory.dir("test-apks").get().asFile.absolutePath)
    inputs.file(stubApk)
}

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "ApkVirtualContainer"

include(":container-format") // pure Kotlin: container manifest format + hashing
include(":packager")         // pure Kotlin: binary manifest editor, APK assembler, signer
include(":engine")           // Android library: staging, analysis, code/resource loading
include(":runtime")          // Android app: the host "runtime stub" embedded in every generated APK
include(":app")              // Android app: the packager UI

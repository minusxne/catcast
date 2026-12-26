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
        // NewPipeExtractor is published on JitPack
        maven("https://jitpack.io") {
            content { includeGroupByRegex("com\\.github\\..*") }
        }
    }
}
rootProject.name = "catcast"
include(":core", ":source-newpipe", ":source-stremio", ":desktop")

// The desktop app shouldn't need the Android SDK to build.
val localProperties = file("local.properties")
if (System.getenv("ANDROID_HOME") != null || localProperties.exists() && "sdk.dir" in localProperties.readText()) include(":android")

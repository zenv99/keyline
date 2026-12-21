pluginManagement {
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }

    plugins {
        kotlin("multiplatform").version(extra["kotlin.version"] as String)
        kotlin("android").version(extra["kotlin.version"] as String)
        kotlin("jvm").version(extra["kotlin.version"] as String)
        id("com.android.application").version(extra["gradle.plugin.version"] as String)
        id("com.android.library").version(extra["gradle.plugin.version"] as String)
        id("org.jetbrains.compose").version(extra["compose.version"] as String)
        id("org.jetbrains.kotlin.plugin.compose").version(extra["kotlin.version"] as String)
        id("org.jetbrains.kotlin.plugin.serialization").version(extra["kotlin.version"] as String)
    }
}

rootProject.name = "app"

include(":android", ":desktop", ":common", ":external:nanohttpd")

// Private Calling (M3): identity + UI module, kept in the private-calling repo.
include(":pc-android")
project(":pc-android").projectDir = file("../../../../pc-android")

// KeyLine Max Compatibility (2.2.26): pure-Kotlin bridge API module.
include(":pc-bridge-api")
project(":pc-bridge-api").projectDir = file("../../../../pc-bridge-api")

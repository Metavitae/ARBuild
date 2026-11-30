pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositories { google(); mavenCentral() }
}
rootProject.name = "ARBuild"
// engine: plain Kotlin rules + physics, tested on any computer without a phone
include(":engine")
// app: the Android game (needs the Android SDK; skipped where there is none)
if (System.getenv("ANDROID_HOME") != null || file("local.properties").exists()) include(":app")

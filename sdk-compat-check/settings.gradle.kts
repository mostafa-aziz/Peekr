pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositories { mavenLocal(); google(); mavenCentral() }
    // The main build's catalog: sdk-kotlin and sdk-compat-agp decide which Kotlin this app is on.
    versionCatalogs { create("libs") { from(files("../gradle/libs.versions.toml")) } }
}
rootProject.name = "sdk-compat-check"
include(":app")

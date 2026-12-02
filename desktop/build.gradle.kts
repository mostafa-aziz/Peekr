import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization) // bug report files
    // Packaging + auto-update for the released desktop app (see conveyor.conf in the repo root).
    alias(libs.plugins.conveyor)
}

val desktopJdk: Action<JavaToolchainSpec> = Action {
    languageVersion.set(JavaLanguageVersion.of(21))
    vendor.set(JvmVendorSpec.ADOPTIUM)
}

kotlin { jvmToolchain(desktopJdk) }

dependencies {
    implementation(project(":protocol"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.swing)
    // Reads copies of app databases in adb-only mode (desktop only; the Android SDK stays native-free).
    implementation(libs.sqlite.jdbc)
    // Conveyor's in-app update API, for the "Check for updates" button.
    implementation(libs.conveyor.control)

    testImplementation(kotlin("test"))

    // Per-platform Compose natives for Conveyor, which packages every OS from one machine.
    "linuxAmd64"(compose.desktop.linux_x64)
    "macAmd64"(compose.desktop.macos_x64)
    "macAarch64"(compose.desktop.macos_arm64)
    "windowsAmd64"(compose.desktop.windows_x64)
}

// Bakes the app version (from -Ppeekr.version / the release tag) into a resource the UI shows.
val generateVersionResource by tasks.registering {
    val version = project.version.toString()
    val outDir = layout.buildDirectory.dir("generated/version")
    inputs.property("version", version)
    outputs.dir(outDir)
    doLast { outDir.get().file("peekr-version.txt").asFile.apply { parentFile.mkdirs(); writeText(version) } }
}
sourceSets.main { resources.srcDir(generateVersionResource) }

// The generated Conveyor config points at the app jar and its runtime jars (e.g. :protocol's),
// so build them first: on a clean CI runner they don't exist yet.
tasks.named("writeConveyorConfig") {
    dependsOn(tasks.named("jar"), configurations.named("runtimeClasspath"))
}

tasks.test {
    // The end-to-end test needs a device running the sample app; opt in with PEEKR_E2E=1.
    environment("PEEKR_E2E", System.getenv("PEEKR_E2E") ?: "0")
    testLogging { events("passed", "skipped", "failed"); showStandardStreams = true }
}

compose.desktop {
    application {
        mainClass = "dev.peekr.desktop.MainKt"
        // Package with the toolchain JDK (it ships jpackage), whatever JAVA_HOME points to.
        javaHome = javaToolchains.launcherFor(desktopJdk).get().metadata.installationPath.asFile.absolutePath
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Dmg, TargetFormat.Deb)
            packageName = "Peekr"
            // Installers need a plain MAJOR.MINOR.PATCH; macOS also requires MAJOR > 0, so 0.x ships as 1.x there.
            val appVersion = project.version.toString().substringBefore('-')
            packageVersion = appVersion
            vendor = "Peekr"
            windows {
                // jpackage's MSI adds no shortcuts unless asked.
                menu = true
                menuGroup = "Peekr"
                shortcut = true
                // Must never change: it's how Windows knows a new MSI upgrades the installed one.
                // This is the code 0.1.0 shipped with, so 0.1.0 installs upgrade in place.
                upgradeUuid = "6EF5827B-1DB8-37EC-926E-71BF761C9FFD"
            }
            macOS {
                packageVersion = appVersion.split('.').let { parts ->
                    if (parts.firstOrNull() == "0") (listOf("1") + parts.drop(1)).joinToString(".") else appVersion
                }
            }
            description = "Desktop debugging companion for Android apps"
        }
    }
}

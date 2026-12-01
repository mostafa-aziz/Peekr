import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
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

    testImplementation(kotlin("test"))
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
            macOS {
                packageVersion = appVersion.split('.').let { parts ->
                    if (parts.firstOrNull() == "0") (listOf("1") + parts.drop(1)).joinToString(".") else appVersion
                }
            }
            description = "Desktop debugging companion for Android apps"
        }
    }
}

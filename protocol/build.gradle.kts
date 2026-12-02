import com.vanniktech.maven.publish.KotlinJvm
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.maven.publish)
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

// Readable by apps on Kotlin ${libs.versions.sdk.kotlin} or newer (see gradle/libs.versions.toml).
kotlin {
    coreLibrariesVersion = libs.versions.sdk.kotlin.get()
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
        languageVersion.set(KotlinVersion.fromVersion(libs.versions.sdk.kotlin.get().substringBeforeLast('.')))
        apiVersion.set(KotlinVersion.fromVersion(libs.versions.sdk.kotlin.get().substringBeforeLast('.')))
    }
}

dependencies {
    api(libs.kotlinx.serialization.json)
}

mavenPublishing {
    coordinates(artifactId = "peekr-protocol")
    configure(KotlinJvm())
    pom {
        name.set("Peekr protocol")
        description.set("Wire format shared by the Peekr Android SDK and desktop app")
    }
}

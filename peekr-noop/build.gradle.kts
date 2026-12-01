import com.vanniktech.maven.publish.AndroidSingleVariantLibrary

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.maven.publish)
}

android {
    namespace = "dev.peekr.noop"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

mavenPublishing {
    coordinates(artifactId = "peekr-noop")
    configure(AndroidSingleVariantLibrary(variant = "release"))
    pom {
        name.set("Peekr no-op")
        description.set("Release stand-in for the Peekr SDK: same API, does nothing")
    }
}

dependencies {
    compileOnly(libs.okhttp)
}

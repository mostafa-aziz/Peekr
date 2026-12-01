import com.vanniktech.maven.publish.AndroidSingleVariantLibrary

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.maven.publish)
}

android {
    namespace = "dev.peekr"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

mavenPublishing {
    coordinates(artifactId = "peekr")
    configure(AndroidSingleVariantLibrary(variant = "release"))
    pom {
        name.set("Peekr")
        description.set("Debug-only Android SDK for the Peekr desktop inspector")
    }
}

dependencies {
    implementation(project(":protocol"))
    implementation(libs.java.websocket)
    implementation(libs.androidx.startup)
    // The host app brings its own OkHttp; we only need it to compile the interceptor.
    compileOnly(libs.okhttp)
}

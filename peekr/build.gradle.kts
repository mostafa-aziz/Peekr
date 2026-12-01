plugins {
    alias(libs.plugins.android.library)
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

dependencies {
    implementation(project(":protocol"))
    implementation(libs.java.websocket)
    implementation(libs.androidx.startup)
    // The host app brings its own OkHttp; we only need it to compile the interceptor.
    compileOnly(libs.okhttp)
}

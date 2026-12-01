plugins {
    alias(libs.plugins.android.library)
    `maven-publish`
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

    publishing {
        singleVariant("release") { withSourcesJar() }
    }
}

publishing {
    publications {
        create<MavenPublication>("release") {
            artifactId = "peekr-noop"
            afterEvaluate { from(components["release"]) }
            pom { name.set("Peekr no-op"); description.set("Release stand-in for Peekr with the same API that does nothing") }
        }
    }
}

dependencies {
    compileOnly(libs.okhttp)
}

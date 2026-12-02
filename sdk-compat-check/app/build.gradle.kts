plugins { id("com.android.application") }
android {
    namespace = "test.consumer"
    compileSdk = 36
    defaultConfig { minSdk = 24; targetSdk = 36 }
}
dependencies {
    implementation("io.github.mostafa-aziz:peekr:" + providers.gradleProperty("peekrVersion").get())
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}

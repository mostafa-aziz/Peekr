// A minimal app on the oldest Kotlin the Peekr SDK supports (sdk-kotlin in gradle/libs.versions.toml),
// compiled against the SDK as just built. CI runs it, so an update that would break apps on older
// Kotlin fails the build instead of reaching users. Run it yourself with:
//   ./gradlew publishToMavenLocal -Ppeekr.version=0.0.0-compat
//   ./gradlew -p sdk-compat-check :app:assembleDebug -PpeekrVersion=0.0.0-compat
plugins {
    id("com.android.application") version libs.versions.sdk.compat.agp.get() apply false
    id("org.jetbrains.kotlin.jvm") version libs.versions.sdk.kotlin.get() apply false // pins the compiler
}

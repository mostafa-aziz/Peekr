plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.conveyor) apply false
}

// Published libraries: dev.peekr:peekr, dev.peekr:peekr-noop, dev.peekr:peekr-protocol.
// The version comes from gradle.properties, or -Ppeekr.version=x.y.z (the release workflow passes the tag).
val peekrVersion = providers.gradleProperty("peekr.version").get()

subprojects {
    group = "dev.peekr"
    version = peekrVersion

    plugins.withId("maven-publish") {
        extensions.configure<PublishingExtension> {
            repositories {
                maven {
                    name = "GitHubPackages"
                    url = uri("https://maven.pkg.github.com/mostafa-aziz/Peekr")
                    credentials {
                        // CI uses the workflow's GITHUB_TOKEN; locally use gpr.user / gpr.key in ~/.gradle/gradle.properties.
                        username = providers.gradleProperty("gpr.user").orElse(providers.environmentVariable("GITHUB_ACTOR")).orNull
                        password = providers.gradleProperty("gpr.key").orElse(providers.environmentVariable("GITHUB_TOKEN")).orNull
                    }
                }
            }
            publications.withType<MavenPublication>().configureEach {
                pom {
                    url.set("https://github.com/mostafa-aziz/Peekr")
                    licenses {
                        license {
                            name.set("Apache-2.0")
                            url.set("https://www.apache.org/licenses/LICENSE-2.0")
                        }
                    }
                    scm { url.set("https://github.com/mostafa-aziz/Peekr") }
                }
            }
        }
    }
}

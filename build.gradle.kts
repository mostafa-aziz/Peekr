import com.vanniktech.maven.publish.MavenPublishBaseExtension

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.conveyor) apply false
    alias(libs.plugins.maven.publish) apply false
}

// Published libraries: io.github.mostafa-aziz:peekr, peekr-noop and peekr-protocol.
// The version comes from gradle.properties, or -Ppeekr.version=x.y.z (the release workflow passes the tag).
val peekrVersion = providers.gradleProperty("peekr.version").get()

subprojects {
    group = "io.github.mostafa-aziz"
    version = peekrVersion

    plugins.withId("com.vanniktech.maven.publish") {
        extensions.configure<MavenPublishBaseExtension> {
            // Maven Central (Sonatype Central Portal). Credentials and the GPG key come from
            // mavenCentralUsername / mavenCentralPassword / signingInMemoryKey(Password) properties,
            // which CI sets from repo secrets. Releases publish automatically once validated.
            publishToMavenCentral(automaticRelease = true)
            // Only sign when a key is available, so publishToMavenLocal works without one.
            if (providers.gradleProperty("signingInMemoryKey").isPresent) signAllPublications()

            pom {
                url.set("https://github.com/mostafa-aziz/Peekr")
                inceptionYear.set("2026")
                licenses {
                    license {
                        name.set("The Apache License, Version 2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                        distribution.set("repo")
                    }
                }
                developers {
                    developer {
                        id.set("mostafa-aziz")
                        name.set("Mostafa Salah Aziz")
                        url.set("https://github.com/mostafa-aziz")
                    }
                }
                scm {
                    url.set("https://github.com/mostafa-aziz/Peekr")
                    connection.set("scm:git:https://github.com/mostafa-aziz/Peekr.git")
                    developerConnection.set("scm:git:ssh://git@github.com/mostafa-aziz/Peekr.git")
                }
            }
        }

        // Also publish to GitHub Packages as a fallback (needs a read:packages token to consume).
        extensions.configure<PublishingExtension> {
            repositories {
                maven {
                    name = "GitHubPackages"
                    url = uri("https://maven.pkg.github.com/mostafa-aziz/Peekr")
                    credentials {
                        username = providers.gradleProperty("gpr.user").orElse(providers.environmentVariable("GITHUB_ACTOR")).orNull
                        password = providers.gradleProperty("gpr.key").orElse(providers.environmentVariable("GITHUB_TOKEN")).orNull
                    }
                }
            }
        }
    }
}

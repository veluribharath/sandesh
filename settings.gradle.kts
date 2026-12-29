pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    plugins {
        id("com.android.application") version "8.10.1"
        id("org.jetbrains.kotlin.android") version "2.0.21"
        id("org.jetbrains.kotlin.jvm") version "2.0.21"
        id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
        id("io.github.takahirom.roborazzi") version "1.40.1"
        // Test coverage reports: ./gradlew :core:koverXmlReport :app:koverXmlReportIndiaDebug
        id("org.jetbrains.kotlinx.kover") version "0.9.1"
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "sandesh"
include(":core")
// `./gradlew -PcoreOnly :core:test` runs the logic tests on a machine without the Android SDK.
if (providers.gradleProperty("coreOnly").orNull == null) {
    include(":app")
}

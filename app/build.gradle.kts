import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("io.github.takahirom.roborazzi")
    id("org.jetbrains.kotlinx.kover")
}

// Release upload signing credentials are never committed to the repo.
// Provide them either via a gitignored root `keystore.properties` file
// (storeFile, storePassword, keyAlias, keyPassword) or via environment variables
// (SANDESH_KEYSTORE_PATH, SANDESH_KEYSTORE_PASSWORD, SANDESH_KEY_ALIAS, SANDESH_KEY_PASSWORD).
val releaseKeystoreProps = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.isFile) file.inputStream().use(::load)
}
fun releaseSigningProp(propName: String, envName: String): String? =
    releaseKeystoreProps.getProperty(propName)?.takeIf { it.isNotBlank() }
        ?: System.getenv(envName)?.takeIf { it.isNotBlank() }

val releaseStoreFile = releaseSigningProp("storeFile", "SANDESH_KEYSTORE_PATH")
val releaseStorePassword = releaseSigningProp("storePassword", "SANDESH_KEYSTORE_PASSWORD")
val releaseKeyAlias = releaseSigningProp("keyAlias", "SANDESH_KEY_ALIAS")
val releaseKeyPassword = releaseSigningProp("keyPassword", "SANDESH_KEY_PASSWORD")
val releaseSigningValues = listOf(releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
val hasReleaseSigning = releaseSigningValues.all { it != null }
// Half a configuration is a typo, not a choice: stop rather than quietly sign with the debug key.
if (!hasReleaseSigning && releaseSigningValues.any { it != null }) {
    throw GradleException(
        "Release signing is only partly configured. Set all four of storeFile, storePassword, keyAlias " +
            "and keyPassword in keystore.properties (or SANDESH_KEYSTORE_PATH, SANDESH_KEYSTORE_PASSWORD, " +
            "SANDESH_KEY_ALIAS and SANDESH_KEY_PASSWORD)."
    )
}

android {
    namespace = "app.sandesh"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.veluribharath.sandesh"
        minSdk = 26 // Android 8.0+
        targetSdk = 36
        versionCode = 24
        versionName = "0.12.4"
        // Sandesh's own screens are English; keep library text (fingerprint prompt, screen reader
        // labels) only in the languages this family's phones use, not the 80-odd others.
        resourceConfigurations += listOf("en", "hi", "te")
        // Ship native symbol tables in the AAB for any library that brings unstripped native code.
        // Today the only native library is androidx.graphics.path (pulled in by Compose), and Google
        // ships it already stripped, so there is nothing to extract and Play Console still shows its
        // "no debug symbols" warning. The warning is harmless; this line starts working on its own
        // if a future library ships symbols.
        ndk { debugSymbolLevel = "SYMBOL_TABLE" }
    }

    // Two editions of the app from the same code. India keeps the app id, version and rules it has
    // always had. The US edition is a separate app (its own Play listing, installable beside the
    // Indian one) with US sorting and spam rules, and no Finance.
    flavorDimensions += "region"
    productFlavors {
        create("india") {
            dimension = "region"
            isDefault = true
            buildConfigField("String", "REGION", "\"INDIA\"")
        }
        create("us") {
            dimension = "region"
            applicationIdSuffix = ".us"
            versionCode = 1
            versionName = "0.1.0"
            buildConfigField("String", "REGION", "\"US\"")
        }
    }

    // One fixed debug key for every build (local and CI), so a new APK installs as an
    // update over the old one. Debug-only and public on purpose; the release upload key
    // is stored outside git (password manager / CI secrets) and loaded above.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        // The build to install and share: R8 shrinks and optimises the code, unused resources go,
        // and the baseline profile (src/main/baseline-prof.txt) has Android compile the hot paths
        // ahead of time.
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Play builds (bundleIndiaRelease, bundleUsRelease) are signed with the upload key when it is configured.
            // Without it, the APK keeps the debug key, so test builds still install as an update.
            signingConfig = signingConfigs.getByName(if (hasReleaseSigning) "release" else "debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // Nothing reads these from the APK; leaving them out saves space.
    packaging {
        resources.excludes += listOf("META-INF/*.version", "META-INF/**/LICENSE*", "kotlin/**", "DebugProbesKt.bin", "META-INF/com.android.tools/**")
    }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    // Screenshot tests run on the JVM with Robolectric, so no phone or emulator is needed.
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperty("robolectric.graphicsMode", "NATIVE")
                // Robolectric downloads its Android jar on every CI run, outside Gradle's cache.
                // Maven Central sometimes refuses it (every Robolectric test then fails at
                // MavenArtifactFetcher); Google's mirror of Central serves the same files reliably.
                it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
            }
        }
    }
}

dependencies {
    implementation(project(":core"))

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.biometric:biometric:1.1.0") // fingerprint / PIN before showing balances
    // biometric 1.1.0 pulls in fragment 1.2.5, whose FragmentActivity rejects the request codes
    // that activity 1.9's result launchers use, so "Set as default" crashed. 1.3+ fixes that.
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("androidx.exifinterface:exifinterface:1.3.7") // photo rotation for MMS
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    // Installs the baseline profile on phones without Play Store-delivered profiles (sideloaded APKs).
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.40.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.40.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
}

// The tests in src/test are written against Indian messages and Finance. The US edition runs its
// own (src/testUs), which share the fake phone in src/test's testing package.
tasks.withType<Test>().matching { it.name.startsWith("testUs") }.configureEach {
    filter.includeTestsMatching("app.sandesh.us.*")
}

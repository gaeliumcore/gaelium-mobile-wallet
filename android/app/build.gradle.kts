import java.util.Properties
import java.io.FileInputStream

val keystorePropertiesFile = rootProject.file("app/keystore.properties")
val keystoreProperties = Properties()
if (keystorePropertiesFile.exists()) {
    keystoreProperties.load(FileInputStream(keystorePropertiesFile))
}

// A release is signed only with the real key described by
// app/keystore.properties. Without it the release build FAILS: there is no
// fallback to the Android debug key.
val releaseSigningKeys = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
val hasReleaseSigning: Boolean = keystorePropertiesFile.exists() &&
    releaseSigningKeys.all { !keystoreProperties.getProperty(it).isNullOrBlank() } &&
    file(keystoreProperties.getProperty("storeFile")).exists()

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "io.gaelium.wallet"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.gaelium.wallet"
        minSdk = 26
        targetSdk = 35
        versionCode = 5
        versionName = "1.1.0"
    }

    signingConfigs {
        create("release") {
            if (hasReleaseSigning) {
                storeFile = file(keystoreProperties["storeFile"] as String)
                storePassword = keystoreProperties["storePassword"] as String
                keyAlias = keystoreProperties["keyAlias"] as String
                keyPassword = keystoreProperties["keyPassword"] as String
            }
        }
    }

    buildTypes {
        debug {
            // Separate test app: installs next to the published wallet
            // (io.gaelium.wallet) without touching it. Same network path as
            // the release (pinned TLS to the three public servers).
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            // Real key only; see verifyReleaseSigning below.
            signingConfig = if (hasReleaseSigning) signingConfigs.getByName("release") else null
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    sourceSets {
        getByName("main") {
            java.srcDirs("src/main/kotlin")
        }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // bitcoinj - Bitcoin Java library, adapted for Gaelium via custom NetworkParameters
    implementation("org.bitcoinj:bitcoinj-core:0.16.3")
    // SLF4J backend requis par bitcoinj (sinon logs invisibles)
    implementation("org.slf4j:slf4j-simple:2.0.13")

    // Electrum client dependencies - pure Kotlin, no Android-specific API
    // Coroutines for async I/O
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    // JSON parsing for Electrum protocol responses
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    // Compose Navigation for screen transitions
    implementation("androidx.navigation:navigation-compose:2.8.4")

    // ZXing for QR code generation (Receive screen)
    implementation("com.google.zxing:core:3.5.3")

    // ZXing Android Embedded for QR code scanning (ScanQrScreen)
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")

    // ViewModel + collectAsStateWithLifecycle for Compose
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    // ProcessLifecycleOwner for app-level foreground/background detection (auto-lock)
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")

    // RootBeer for root detection warning
    implementation("com.scottyab:rootbeer-lib:0.1.1")

    // Splash Screen API (native boot splash with Gaelium icon)
    implementation("androidx.core:core-splashscreen:1.0.1")

    // Biometric unlock: latest STABLE androidx.biometric (Apache 2.0).
    // BiometricPrompt needs a FragmentActivity; fragment pinned so that the
    // old fragment 1.2.5 declared by biometric 1.1.0 is not the one used.
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.fragment:fragment:1.8.5")

    // Payment notifications: periodic check while the app is closed.
    // Latest STABLE WorkManager (Apache 2.0), version pinned.
    implementation("androidx.work:work-runtime-ktx:2.12.0")


    // Unit tests (JVM only, no Android instrumentation needed)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}

// Fail any release build early, with a clear message, when the real
// signing key is not configured.
val verifyReleaseSigning by tasks.registering {
    doLast {
        if (!hasReleaseSigning) {
            throw GradleException(
                "Release signing refused: app/keystore.properties is missing or incomplete " +
                    "(storeFile, storePassword, keyAlias, keyPassword), or its storeFile does not exist. " +
                    "A release is never signed with the Android debug key.",
            )
        }
    }
}
tasks.configureEach {
    if (name == "preReleaseBuild") dependsOn(verifyReleaseSigning)
}

// MergedManifestTest reads the merged debug manifest (the one packaged in
// the APK). It is declared as an input of the unit tests, so a manifest change
// always re-runs them instead of reusing an older result.
tasks.withType<Test>().configureEach {
    if (name == "testDebugUnitTest") {
        dependsOn("processDebugMainManifest")
        inputs.file(layout.buildDirectory.file("intermediates/merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml"))
            .withPropertyName("mergedDebugManifest")
            .withPathSensitivity(PathSensitivity.RELATIVE)
    }
}

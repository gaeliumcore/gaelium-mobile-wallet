import java.util.Properties
import java.io.FileInputStream

val keystorePropertiesFile = rootProject.file("app/keystore.properties")
val keystoreProperties = Properties()
if (keystorePropertiesFile.exists()) {
    keystoreProperties.load(FileInputStream(keystorePropertiesFile))
}

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "io.gaelium.wallet"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.gaelium.wallet"
        minSdk = 26
        targetSdk = 35
        versionCode = 4
        versionName = "1.0.0"
    }

    signingConfigs {
        create("release") {
            if (keystorePropertiesFile.exists()) {
                storeFile = file(keystoreProperties["storeFile"] as String)
                storePassword = keystoreProperties["storePassword"] as String
                keyAlias = keystoreProperties["keyAlias"] as String
                keyPassword = keystoreProperties["keyPassword"] as String
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "USE_INSECURE_DEV_CONNECTION", "true")
            buildConfigField("String", "DEV_HOST", "\"192.168.0.110\"")
            buildConfigField("int", "DEV_PORT", "50001")
        }
        release {
            buildConfigField("boolean", "USE_INSECURE_DEV_CONNECTION", "false")
            buildConfigField("String", "DEV_HOST", "\"\"")
            buildConfigField("int", "DEV_PORT", "0")
            signingConfig = if (keystorePropertiesFile.exists()) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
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

    // Room persistent database (transaction cache)
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // Unit tests (JVM only, no Android instrumentation needed)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}

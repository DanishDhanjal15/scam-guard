plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.scamguard.app"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "com.scamguard.app"
        minSdk = 28
        targetSdk = 36
        versionCode = 3
        versionName = "0.3.0"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            // Debug key: fine for installing on your own phones, NOT for publishing.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    flavorDimensions += "source"
    productFlavors {
        // Full reads notifications. Play Protect blocks such apps when installed from a browser or chat in India.
        create("full") { dimension = "source"; buildConfigField("boolean", "LITE", "false") }
        create("lite") { dimension = "source"; versionNameSuffix = "-lite"; buildConfigField("boolean", "LITE", "true") }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("com.google.zxing:core:3.5.3")
    // Bundled model: reads Hindi and English text from screenshots without internet.
    implementation("com.google.mlkit:text-recognition-devanagari:16.0.1")
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.aim.recorder.wear"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.aim.recorder.wear"
        minSdk = 30
        targetSdk = 36
        versionCode = 14
        versionName = "1.1.1"
    }

    // Reproducible F-Droid compliance: exclude Google Play encrypted dependency block.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    val requireReleaseSigning = System.getenv("AIM_REQUIRE_RELEASE_SIGNING") == "true"
    val releaseKeystorePath = System.getenv("AIM_KEYSTORE_PATH")
    if (!releaseKeystorePath.isNullOrBlank() && file(releaseKeystorePath).exists()) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseKeystorePath)
                storePassword = System.getenv("AIM_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("AIM_KEY_ALIAS")
                keyPassword = System.getenv("AIM_KEY_PASSWORD")
            }
        }
    } else if (requireReleaseSigning) {
        throw GradleException("AIM_REQUIRE_RELEASE_SIGNING=true, but AIM_KEYSTORE_PATH is missing or unreadable.")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        aidl = false
        buildConfig = false
        shaders = false
    }
}

kotlin {
    jvmToolchain(17)
}

base {
    archivesName.set("aim-recorder-wear-v${android.defaultConfig.versionName}")
}

dependencies {
    implementation(project(":wear-protocol"))

    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.concurrent.futures)

    // Compose for Wear OS (Pure OLED Black & Emerald Matrix) — zero Google Play Services
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.wear.compose.foundation)
    implementation(libs.androidx.wear.compose.material)

    // Native Wear OS Quick Tile (ProtoLayout)
    implementation(libs.androidx.wear.tiles)
    implementation(libs.androidx.wear.protolayout)
    implementation(libs.androidx.wear.protolayout.material)

    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
}

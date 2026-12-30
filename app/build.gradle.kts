plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.aim.recorder"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.aim.recorder"
        minSdk = 24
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

    buildFeatures {
        compose = true
        aidl = false
        buildConfig = false
        shaders = false
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/DEPENDENCIES"
            excludes += "META-INF/LICENSE"
            excludes += "META-INF/LICENSE.txt"
            excludes += "META-INF/license.txt"
            excludes += "META-INF/NOTICE"
            excludes += "META-INF/NOTICE.txt"
            excludes += "META-INF/notice.txt"
            excludes += "META-INF/ASL2.0"
        }
    }
}

kotlin {
    jvmToolchain(17)
}

base {
    archivesName.set("aim-recorder-v${android.defaultConfig.versionName}")
}

dependencies {
    implementation(project(":wear-protocol"))

    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    androidTestImplementation(composeBom)

    // Core Android dependencies (fragment-ktx pinned at 1.8.6 per field invariant)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)

    // Architecture Components
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)

    // Compose UI (Emerald Matrix V4 Design System)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    // Serialization (Sidecar Schema v2 JSON)
    implementation(libs.kotlinx.serialization.json)

    // Pure-JVM Unit Tests
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    // Instrumented Tests
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.espresso.core)
}

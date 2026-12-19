plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.opus.airvia"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.opus.airvia"
        minSdk = 29
        targetSdk = 34
        versionCode = 30
        versionName = "1.3.19"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Sideloaded APK, signed with the standard Android debug key
            // (same as the previous shell build). Set KEYSTORE-based signing
            // here if a real release key is ever introduced.
            signingConfig = signingConfigs.getByName("debug")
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
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.appcompat)
    implementation(libs.play.services.cast.framework)

    testImplementation(libs.junit)
}

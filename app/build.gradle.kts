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
        versionCode = 31
        versionName = "1.3.20"
    }

    // Release signing: the shipped APKs use one long-lived keystore (a different
    // cert would stop users updating in place), so it is never the machine debug
    // key. Supply it via Gradle properties (-P / ~/.gradle/gradle.properties) or
    // environment variables:
    //   AIRVIA_KEYSTORE            path to the keystore file
    //   AIRVIA_KEYSTORE_PASSWORD   store password
    //   AIRVIA_KEY_ALIAS           key alias
    //   AIRVIA_KEY_PASSWORD        key password (defaults to the store password)
    fun signingProp(name: String): String? =
        (project.findProperty(name) as String?) ?: System.getenv(name)

    val releaseKeystore = signingProp("AIRVIA_KEYSTORE")
    if (releaseKeystore != null) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = signingProp("AIRVIA_KEYSTORE_PASSWORD")
                keyAlias = signingProp("AIRVIA_KEY_ALIAS")
                keyPassword = signingProp("AIRVIA_KEY_PASSWORD") ?: signingProp("AIRVIA_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (releaseKeystore != null) {
                signingConfig = signingConfigs.getByName("release")
            } else {
                logger.warn("AIRVIA_KEYSTORE not set: release APK will be UNSIGNED (app-release-unsigned.apk)")
            }
        }
    }

    packaging {
        resources {
            // lifecycle-common and kotlinx-coroutines both ship commonMain/... entries
            excludes += "/commonMain/**"
            excludes += "/META-INF/versions/**/OSGI-INF/MANIFEST.MF"
        }
        // minSdk 29 defaults to stored (uncompressed) dex, which doubles the APK size
        dex { useLegacyPackaging = true }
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

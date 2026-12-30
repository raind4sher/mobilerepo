plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Optional Discord Social SDK (Rich Presence): android/app/libs/discord_partner_sdk.aar
val discordAar = file("libs/discord_partner_sdk.aar")
val hasDiscord = discordAar.exists()

android {
    namespace = "dev.mish.player"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.mish.player"
        minSdk = 26
        targetSdk = 35
        versionCode = 22
        versionName = "0.6.17-android"
    }

    sourceSets {
        getByName("main") {
            // Real Discord RPC transport when the AAR is there, no-op stub when it is missing.
            java.srcDir(if (hasDiscord) "src/discord/java" else "src/nodiscord/java")
        }
    }

    signingConfigs {
        create("release") {
            storeFile = file("../keystore/mish-release.jks")
            storePassword = System.getenv("MISH_STORE_PASSWORD") ?: "mishrelease"
            keyAlias = System.getenv("MISH_KEY_ALIAS") ?: "mish"
            keyPassword = System.getenv("MISH_KEY_PASSWORD") ?: "mishrelease"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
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

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.media3:media3-exoplayer:1.5.0")
    implementation("androidx.media3:media3-session:1.5.0")
    implementation("androidx.media3:media3-common:1.5.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // When the AAR is missing the build still works and Discord presence stays off.
    if (hasDiscord) {
        implementation(files(discordAar))
    }
}

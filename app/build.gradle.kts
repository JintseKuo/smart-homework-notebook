import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.jintse.smarthomework"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.smart.homeworknotebook"
        minSdk = 31
        targetSdk = 35
        // Same scheme as KidsApp-Android: internal releases get a
        // timestamp versionCode and a date-based versionName
        // (e.g. 2026.12.15.1) from the Internal Release workflow;
        // local builds use today's Taipei date with .1.
        val internalVersion = System.getenv("INTERNAL_VERSION_CODE")
        versionCode = internalVersion?.toInt() ?: 1
        val dateVersion = LocalDate.now(ZoneId.of("Asia/Taipei"))
            .format(DateTimeFormatter.ofPattern("yyyy.MM.dd"))
        versionName = System.getenv("INTERNAL_VERSION_NAME") ?: "$dateVersion.1"
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            isDebuggable = true
            isMinifyEnabled = false
        }
        create("internal") {
            isMinifyEnabled = true
            isDebuggable = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

androidComponents {
    beforeVariants(selector().withBuildType("release")) { variant ->
        variant.enable = false
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Document scanning (edge detection + perspective crop + multi-page)
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0-beta1")

    // Google Sign-In / OAuth for Google Drive sync
    implementation("com.google.android.gms:play-services-auth:21.3.0")

    // HTTP client for Google Drive REST API v3
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Image loading for textbook pages & covers
    implementation("io.coil-kt:coil-compose:2.7.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}


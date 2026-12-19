import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.jintse.smarthomework"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.jintse.smarthomework"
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

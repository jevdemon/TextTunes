plugins {
    id("com.android.application")
}

kotlin {
    jvmToolchain(21)
}

android {
    namespace = "org.evdemon.texttunes"

    compileSdk {
        version = release(36)
    }

    defaultConfig {
        applicationId = "org.evdemon.texttunes"
        // TCL Flip 2 runs Android 11 (API 30)
        minSdk {
            version = release(30)
        }
        targetSdk {
            version = release(30)
        }
        versionCode = 2
        versionName = "0.2"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        // Required by NewPipeExtractor when minSdk < 33
        isCoreLibraryDesugaringEnabled = true
        encoding = "utf-8"
    }

    lint {
        // Not distributed on Google Play, so Play's minimum target-SDK rule doesn't apply.
        // targetSdk stays 30 to match the TCL Flip 2 (Android 11).
        disable += "ExpiredTargetSdkVersion"
    }
    packaging {
        resources {
            excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*")
        }
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")

    // YouTube / YouTube Music text data and stream URLs (same version NewPipe ships)
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.1")

    // Audio playback. ExoPlayer 2.19.1 because NewPipe's YouTube data source is written for it.
    implementation("com.google.android.exoplayer:exoplayer-core:2.19.1")
    implementation("com.google.android.exoplayer:exoplayer-dash:2.19.1")

    implementation("androidx.annotation:annotation:1.9.1")
}

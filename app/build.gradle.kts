plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.launchbox.tv"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.launchbox.tv"
        minSdk = 24
        targetSdk = 34
        versionCode = 101
        versionName = "1.0.1"
    }

    buildTypes {
        debug {
            // debug is the only APK we build for now (assembleDebug)
        }
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.leanback:leanback:1.1.0-rc02")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.appcompat:appcompat:1.7.0")
}

plugins {
    id("com.android.application")
    kotlin("plugin.compose")
    kotlin("plugin.serialization")
}

android {
    namespace = "app.readyo"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "app.readyo"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }
    buildFeatures { compose = true }
    buildTypes {
        release {
            if (providers.gradleProperty("signReleaseWithDebugKey").orNull == "true") {
                signingConfig = signingConfigs.getByName("debug")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":shared"))
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("androidx.activity:activity-compose:1.12.2")
    implementation("androidx.activity:activity-ktx:1.12.2")
    implementation("androidx.media3:media3-exoplayer:1.9.5")
    implementation("androidx.media3:media3-exoplayer-hls:1.9.5")
    implementation("androidx.media3:media3-session:1.9.5")
    implementation("androidx.media3:media3-cast:1.9.5")
    implementation("androidx.mediarouter:mediarouter:1.8.1")
    implementation("com.google.android.gms:play-services-cast-framework:22.1.0")
    constraints {
        implementation("androidx.fragment:fragment:1.8.9") {
            because("Cast brings a version that predates Activity Result support")
        }
    }
    testImplementation(kotlin("test-junit"))
}

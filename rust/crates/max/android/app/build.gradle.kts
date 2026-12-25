plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

fun secret(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() }

android {
    namespace = "com.nuviomax.tv"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.nuviomax.tv"
        minSdk = 26
        targetSdk = 35
        versionCode = 10
        versionName = "0.9.0"
    }
    signingConfigs {
        secret("NUVIO_MAX_KEYSTORE")?.let { path ->
            create("release") {
                storeFile = file(path)
                storePassword = secret("NUVIO_MAX_KEYSTORE_PASSWORD")
                keyAlias = secret("NUVIO_MAX_KEY_ALIAS")
                keyPassword = secret("NUVIO_MAX_KEYSTORE_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Without the real key, a test key that only this machine has.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // The upscaling models, fonts and icons, shared with the desktop app.
    sourceSets["main"].assets.srcDirs("../../models", "../../ui/fonts", "../../ui/icons")
    packaging { jniLibs.useLegacyPackaging = false }
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }

dependencies {
    val media3 = "1.11.2"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-effect:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-exoplayer-dash:$media3")
    implementation("androidx.media3:media3-exoplayer-rtsp:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    // Reads the paths of icons.
    implementation("androidx.core:core:1.7.0")
}

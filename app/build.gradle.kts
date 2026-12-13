import java.util.Properties

plugins {
    id("com.android.application")
}

val signingPropsFile = rootProject.file("signing/keystore.properties")
val signingProps = Properties().apply {
    if (signingPropsFile.exists()) {
        signingPropsFile.inputStream().use { load(it) }
    }
}
val keystoreName = signingProps.getProperty("storeFile", "detikwar-signing.jks")
val consistentStoreFile = System.getenv("ANDROID_KEYSTORE_FILE")
    ?.takeIf { it.isNotBlank() }
    ?.let { rootProject.file(it) }
    ?: rootProject.file("signing/$keystoreName")
val consistentStorePassword = System.getenv("ANDROID_STORE_PASSWORD")
    ?.takeIf { it.isNotBlank() }
    ?: signingProps.getProperty("storePassword")
val consistentKeyAlias = System.getenv("ANDROID_KEY_ALIAS")
    ?.takeIf { it.isNotBlank() }
    ?: signingProps.getProperty("keyAlias")
val consistentKeyPassword = System.getenv("ANDROID_KEY_PASSWORD")
    ?.takeIf { it.isNotBlank() }
    ?: signingProps.getProperty("keyPassword")
val hasConsistentSigning = consistentStoreFile.exists() &&
    !consistentStorePassword.isNullOrBlank() &&
    !consistentKeyAlias.isNullOrBlank() &&
    !consistentKeyPassword.isNullOrBlank()

android {
    namespace = "com.detikwar.floatingclock"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.detikwar.floatingclock"
        minSdk = 26
        targetSdk = 36
        versionCode = 4
        versionName = "1.4.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasConsistentSigning) {
            create("consistent") {
                storeFile = consistentStoreFile
                storePassword = consistentStorePassword
                keyAlias = consistentKeyAlias
                keyPassword = consistentKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            // Keep debug and release signed with the same persistent keystore when available so updates never fail signature checks.
            if (hasConsistentSigning) {
                signingConfig = signingConfigs.getByName("consistent")
            }
        }
        release {
            if (hasConsistentSigning) {
                signingConfig = signingConfigs.getByName("consistent")
            }
            isMinifyEnabled = false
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
        viewBinding = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.10.1")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.10.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.6.4")
    implementation("com.google.code.gson:gson:2.11.0")
    testImplementation("junit:junit:4.13.2")
}

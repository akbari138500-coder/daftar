import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val keystoreProps = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
val storeFilePath = keystoreProps.getProperty("storeFile")?.takeIf { it.isNotBlank() }
    ?: System.getenv("DAFTAR_STORE_FILE")?.takeIf { it.isNotBlank() }
val storePwd = keystoreProps.getProperty("storePassword")?.takeIf { it.isNotBlank() }
    ?: System.getenv("DAFTAR_STORE_PASSWORD")?.takeIf { it.isNotBlank() }
val keyAliasProp = keystoreProps.getProperty("keyAlias")?.takeIf { it.isNotBlank() }
    ?: System.getenv("DAFTAR_KEY_ALIAS")?.takeIf { it.isNotBlank() }
    ?: "daftar"
val keyPwd = keystoreProps.getProperty("keyPassword")?.takeIf { it.isNotBlank() }
    ?: System.getenv("DAFTAR_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
    ?: storePwd
val hasReleaseSigning = storeFilePath != null && storePwd != null && keyPwd != null && file(storeFilePath).isFile

android {
    namespace = "app.mahdi.daftar"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.mahdi.daftar"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "1.0.2"
        ndk { abiFilters += "arm64-v8a" }
    }
    signingConfigs {
        create("release") {
            if (hasReleaseSigning) {
                storeFile = file(storeFilePath!!)
                storePassword = storePwd
                keyAlias = keyAliasProp
                keyPassword = keyPwd
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // CI passes DAFTAR_KEYSTORE_BASE64 / DAFTAR_STORE_PASSWORD (permanent key). Without it
            // debug signing is used for local builds; release tag builds in CI fail explicitly.
            signingConfig = signingConfigs.getByName(if (hasReleaseSigning) "release" else "debug")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    packaging {
        jniLibs { useLegacyPackaging = true }         // match upstream LO Viewer: compressed .so, extracted at install
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
    }
    // The core reads share/registry/*.xcd and program/*.rdb straight from the APK through AAssetManager;
    // stored entries can be mapped instead of inflated on every start. (assets/unpack/** is copied to
    // dataDir once by AssetUnpacker, so compressing those is fine.)
    androidResources { noCompress += listOf("rdb", "xcd", "rc") }
}

dependencies {
    implementation(project(":engine"))
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
}

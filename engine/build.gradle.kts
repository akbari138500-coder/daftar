plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.mahdi.daftar.engine"
    compileSdk = 35
    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
        ndk { abiFilters += "arm64-v8a" }
    }
    // Filled by scripts/build-engine.sh from the Collabora/LibreOffice core build:
    //   src/main/jniLibs/arm64-v8a/liblo-native-code.so (+ NSS, libc++_shared)
    //   src/main/assets/**  (program/, share/, unpack/ … exactly as core packages them)
    sourceSets["main"].jniLibs.srcDirs("src/main/jniLibs")
    sourceSets["main"].assets.srcDirs("src/main/assets")
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    // The core reads its rc/rdb/xcd files straight out of the APK: never compress them.
    androidResources { noCompress += listOf("rdb", "xcd", "rc", "res", "ttf", "otf", "dat", "bin", "xml") }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.annotation:annotation:1.9.1")
    testImplementation("junit:junit:4.13.2")
}

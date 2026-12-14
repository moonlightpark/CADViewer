plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val cmakeLists = file("src/main/cpp/CMakeLists.txt")

android {
    namespace = "dev.cadviewer.app"
    compileSdk = 36
    ndkVersion = "27.1.12297006"

    defaultConfig {
        applicationId = "dev.cadviewer.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        if (cmakeLists.exists()) {
            externalNativeBuild { cmake { arguments += "-DANDROID_STL=none" } }
        }
    }
    if (cmakeLists.exists()) {
        externalNativeBuild { cmake { path = cmakeLists; version = "3.22.1"; buildStagingDirectory = File(System.getProperty("user.home"), "Library/Caches/AndroidCADViewer-build/cxx") } }
    }
    buildTypes {
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.all { it.maxHeapSize = "2g"; it.systemProperties(System.getProperties().filter { (k, _) -> k.toString().startsWith("cad.") }.mapKeys { it.key.toString() }) } }
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    testImplementation("junit:junit:4.13.2")
}

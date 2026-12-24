import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    // The code comes from github.com/begati/yt-auto; its package name is kept so upstream fixes merge easily.
    namespace = "dev.begati.youtubeauto"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.husny.autodroid"
        minSdk = 29
        targetSdk = 35
        versionCode = 21
        versionName = "2.1.0"
    }

    // Release key (kept out of git). Same key every time, so updates install over the old version.
    val keystoreProps = Properties().apply {
        val f = rootProject.file("keystore.properties")
        if (f.exists()) f.inputStream().use { load(it) }
    }
    signingConfigs {
        create("release") {
            if (keystoreProps.isNotEmpty()) {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release { signingConfig = signingConfigs.getByName("release") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // NewPipeExtractor uses java.nio and java.time APIs that only exist from API 33/26 (minSdk is 29).
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions { jvmTarget = "17" }
    androidResources { generateLocaleConfig = true }
}

dependencies {
    implementation("androidx.car.app:app:1.4.0")
    // Document-start script (ad data stripped before the page reads it).
    implementation("androidx.webkit:webkit:1.12.1")
    // Finds the video and audio links of a download (GPL-3.0, so the app is GPL-3.0 too).
    implementation("com.github.teamnewpipe:NewPipeExtractor:v0.26.5")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    // Runs the car screen without a car (src/debug LabActivity).
    debugImplementation("androidx.car.app:app-testing:1.4.0")
    testImplementation("junit:junit:4.13.2")
    // android.jar's org.json is a throwing stub on the JVM; the real one runs the feed parser in tests.
    testImplementation("org.json:json:20240303")
}

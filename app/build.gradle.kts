import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Signing data stays outside git. One key for ever: Android only updates an app signed by the key it was installed with.
val signing = Properties()
rootProject.file("keystore.properties").takeIf { it.isFile }?.reader()?.use(signing::load)

android {
    namespace = "com.husny.autodroid"
    compileSdk = 35
    defaultConfig {
        applicationId = namespace
        minSdk = 29
        targetSdk = 35
        versionCode = 30
        versionName = "3.1.1"
    }

    if (signing.isNotEmpty()) signingConfigs.create("own") {
        storeFile = rootProject.file(signing.getProperty("storeFile"))
        storePassword = signing.getProperty("storePassword")
        keyAlias = signing.getProperty("keyAlias")
        keyPassword = signing.getProperty("keyPassword")
    }
    buildTypes.named("release") {
        signingConfig = signingConfigs.findByName("own")
        // Drops the code and pictures nothing uses: most of the download library, which knows many more sites.
        isMinifyEnabled = true
        isShrinkResources = true
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "shrink.pro")
    }

    // The download library calls Java APIs that Android 10 doesn't have: desugaring brings them along.
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility(17)
        targetCompatibility(17)
    }
    kotlinOptions.jvmTarget = "17"
    buildFeatures.buildConfig = true
    androidResources.generateLocaleConfig = true
    packaging {
        resources.excludes += setOf("**/*.proto", "**/*.kotlin_builtins", "**/*.kotlin_module", "META-INF/*.version", "META-INF/com/android/**", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/maven/**", "META-INF/androidx/**", "DebugProbesKt.bin", "kotlin-tooling-metadata.json")
        // Compressed in the APK: a smaller download, and Android unpacks it once on install.
        dex.useLegacyPackaging = true
    }
}

dependencies {
    implementation("androidx.car.app:app:1.4.0") // the car's screens
    implementation("androidx.webkit:webkit:1.12.1") // scripts that run before a page's own
    implementation("com.github.teamnewpipe:NewPipeExtractor:v0.26.5") // links and search for downloads; GPL-3.0
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    debugImplementation("androidx.car.app:app-testing:1.4.0") // the fake car of LabActivity
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // android.jar only has stubs of it
}

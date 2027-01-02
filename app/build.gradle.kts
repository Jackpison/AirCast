plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// One processor type builds faster while developing: -Pabis=armeabi-v7a for a Fire TV Stick, x86 for an emulator.
val onlyAbis = providers.gradleProperty("abis").orNull?.split(",")

android {
    namespace = "com.aircast.app"
    compileSdk = 35
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "io.github.jackpison.aircast" // registered with Google under this name, so it must stay; also in WebPages.kt
        minSdk = 25 // Fire OS 6
        targetSdk = 34
        versionName = "0.4.2"
        // 0.1.0 becomes 100 and 1.2.3 becomes 10203, so only the name needs changing for a release.
        versionCode = versionName!!.split('.').map(String::toInt).let { (major, minor, patch) -> major * 10_000 + minor * 100 + patch }
        // "What's new" in Settings, also without internet: the part of the changelog about this version.
        val changes = rootProject.file("CHANGELOG.md").readText().substringAfter("## [$versionName]", "").substringAfter("\n").substringBefore("\n## [").trim()
        buildConfigField("String", "CHANGES", "\"" + changes.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"")
        if (onlyAbis != null) ndk { abiFilters += onlyAbis }
        externalNativeBuild { cmake { arguments += listOf("-DANDROID_STL=c++_static") } }
    }

    // The phone app leaves out what only a TV needs, permissions above all: see src/tv/AndroidManifest.xml.
    flavorDimensions += "device"
    productFlavors {
        create("tv") { dimension = "device"; isDefault = true }
        create("phone") { dimension = "device" }
    }

    // An APK for each processor type, and one that runs on all of them.
    splits.abi {
        isEnable = onlyAbis == null
        reset()
        include("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
        isUniversalApk = true
    }

    externalNativeBuild {
        cmake {
            path = file("../native/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    signingConfigs {
        // Set these in ~/.gradle/gradle.properties to sign with your own key. Without them the debug
        // key is used, which is fine for sideloading but differs from computer to computer.
        val keystore = providers.gradleProperty("AIRCAST_KEYSTORE").orNull
        if (keystore != null) create("release") {
            storeFile = file(keystore)
            storePassword = providers.gradleProperty("AIRCAST_KEYSTORE_PASSWORD").get()
            keyAlias = providers.gradleProperty("AIRCAST_KEY_ALIAS").get()
            keyPassword = providers.gradleProperty("AIRCAST_KEYSTORE_PASSWORD").get()
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { buildConfig = true }
    packaging { resources.excludes += setOf("META-INF/*.version", "kotlin/**", "DebugProbesKt.bin") }
    dependenciesInfo { includeInApk = false }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // -Pscreenshots=folder saves pictures of every screen.
            it.systemProperty("screenshots", providers.gradleProperty("screenshots").getOrElse(""))
            providers.gradleProperty("mavenMirror").orNull?.let { url -> it.systemProperty("robolectric.dependency.repo.url", url) }
        }
    }
    lint {
        // Sideloaded personal app: these are Play Store concerns.
        disable += setOf("OldTargetApi", "ExpiredTargetSdkVersion", "SetTextI18n", "GradleDependency", "AndroidGradlePluginVersion")
    }
}

dependencies {
    implementation(project(":core"))
    val media3 = "1.5.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}

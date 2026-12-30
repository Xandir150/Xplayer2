// Kotlin support is AGP 9's built-in one (no org.jetbrains.kotlin.android plugin here); the KGP
// version is pinned by the `apply false` declaration in the root build.gradle.kts.
plugins {
    alias(libs.plugins.android.application)
}

// Firebase: which glasses people use, and the problems they have, see util/Diagnostics.kt. Its
// config is not in the public repository (CI writes it from a secret); without it the app is built
// without Firebase, and Diagnostics does nothing.
if (file("google-services.json").exists()) {
    apply(plugin = libs.plugins.google.services.get().pluginId)
    apply(plugin = libs.plugins.firebase.crashlytics.get().pluginId)
}

android {
    namespace = "com.teleteh.xplayer2"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.teleteh.xplayer2"
        // Firebase sends only from release builds (see AndroidManifest). `-PdiagnosticsInDebug=true`
        // turns it on in a debug build, to try it out.
        // YouTube is invisible (no UI button, no youtube.com manifest filter): it only does anything when
        // the user pastes or shares a YouTube link, and the Play listing does not advertise it. This flag
        // is a kill-switch to flip to false if Google ever objects.
        buildConfigField("boolean", "YOUTUBE_ENABLED_DEFAULT", "true")
        // A GPU ban lifts when this changes (data/depth/GpuGuard).
        buildConfigField("String", "TFLITE_VERSION", "\"${libs.versions.tflite.get()} ${libs.versions.tfliteGpu.get()}\"")
        manifestPlaceholders["diagnostics"] =
            (providers.gradleProperty("diagnosticsInDebug").orNull == "true").toString()
        minSdk = 29
        targetSdk = 36
        versionCode = 43
        versionName = "1.1.5"

        ndk {
            // ARM-only by policy: every real target (phones, XReal/RayNeo glasses, the XREAL Beam
            // box) is ARM, so we don't ship x86/x86_64 at all — no x86 prebuilts in the tree, and
            // x86 is emulator-only anyway (TFLite's x86_64 .so isn't even 16 KB-aligned). Run the app
            // on an ARM emulator image. Smaller APK, fully 16 KB-compliant.
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            val ksPath = System.getenv("ANDROID_KEYSTORE_PATH") ?: "${rootDir}/keystore.jks"
            storeFile = file(ksPath)
            storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                ?: (project.findProperty("RELEASE_STORE_PASSWORD") as String?)
            keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                ?: (project.findProperty("RELEASE_KEY_ALIAS") as String?)
            keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
                ?: (project.findProperty("RELEASE_KEY_PASSWORD") as String?)
        }
    }
    buildTypes {
        // Local device validation without Android's debug-only compatibility dialogs.
        // Keep the debug certificate so installation preserves existing tester data.
        create("preview") {
            initWith(getByName("debug"))
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
            manifestPlaceholders["diagnostics"] = "true"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    androidResources {
        localeFilters += listOf("en", "ru", "es", "zh", "tr", "ja")
    }
    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
    packaging {
        jniLibs {
            // Extracted on install, so System.loadLibrary finds the libraries on older boxes too
            // (e.g. Amlogic S905Y4 / v7a).
            useLegacyPackaging = true
            // libffmpegJNI.so ships prebuilt in src/main/jniLibs (audio: AC-3/E-AC-3/DTS/…; see
            // BUILDING.md). If a local rebuild also produces one (via the optional jni/ffmpeg
            // symlink), pickFirst keeps the duplicate from failing packaging.
            pickFirsts += "**/libffmpegJNI.so"
        }
    }
}

// PortraitOnlyTest reads the manifest the app is built with, libraries included.
androidComponents {
    onVariants { variant ->
        val manifest = variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
        val testTask = "test${variant.name.replaceFirstChar { it.uppercase() }}UnitTest"
        tasks.withType<Test>().matching { it.name == testTask }.configureEach {
            inputs.file(manifest).withPathSensitivity(PathSensitivity.NONE)
            jvmArgumentProviders.add(CommandLineArgumentProvider {
                listOf("-Dxplayer2.mergedManifest=${manifest.get().asFile.absolutePath}")
            })
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11
    }
}

dependencies {

    implementation(libs.androidx.core.ktx)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.analytics)
    implementation(libs.firebase.crashlytics)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.dynamicanimation)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.viewpager2)
    implementation(libs.androidx.coordinatorlayout)
    implementation(libs.org.jetbrains.kotlinx.coroutines.core)
    implementation(libs.org.jetbrains.kotlinx.coroutines.android)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation("androidx.window:window:1.4.0")
    // Media3: published binaries from Google Maven (see settings.gradle.kts for why we no longer
    // build the external/media3 checkout inside this project).
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.exoplayer.dash)
    implementation(libs.androidx.media3.ui)
    // MediaSession for foreground playback service
    implementation(libs.androidx.media3.session)
    // Image loading for device icons and thumbnails (Coil 3: network loading is a separate artifact)
    implementation(libs.coil)
    // SMB client for network shares (browsing + playback). Pure Java; jcifs-ng speaks SMB1-3.
    implementation("eu.agno3.jcifs:jcifs-ng:2.1.10")
    implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")
    implementation("org.slf4j:slf4j-nop:1.7.36")
    // FTP servers, see data/network/FtpClient.
    implementation("commons-net:commons-net:3.13.0")
    implementation(libs.coil.network.okhttp)
    // Media3 FFmpeg audio decoder: Google never publishes this module, so it's an AAR built once
    // from the external/media3 checkout at the SAME media3 version (BUILDING.md). It's pure
    // Java glue — the native libffmpegJNI.so ships separately in src/main/jniLibs. A file
    // dependency carries no POM, hence media3-decoder (its api dependency) declared explicitly.
    implementation(files("../external/prebuilt/media3-decoder-ffmpeg-${libs.versions.media3.get()}.aar"))
    implementation(libs.androidx.media3.decoder)
    // TensorFlow Lite for the Lazy-3D depth estimator (Depth-Anything-V2-Small).
    // The GPU delegate is split out of the core runtime.
    implementation(libs.tensorflow.lite)
    implementation(libs.tensorflow.lite.gpu)
    implementation(libs.tensorflow.lite.gpu.api)
    testImplementation(libs.junit)
    // Real org.json implementation for JVM unit tests: the android.jar used by local unit tests
    // stubs org.json (like the rest of the framework) to throw "not mocked" at runtime, so tests
    // exercising JSON parsing (e.g. PcLinkDiscoveryTest) need the actual reference implementation
    // on the test classpath.
    testImplementation("org.json:json:20260814")
    // Dispatchers.setMain() for the coroutine-facing unit tests (PcLinkDiscovery reports its
    // results on Dispatchers.Main, which has no Looper in a local unit test).
    testImplementation(libs.org.jetbrains.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation("androidx.window:window-testing:1.4.0")
}

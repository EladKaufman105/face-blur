import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

// The Google Play bundle (-Pplay=true, .github/workflows/play.yml, docs/google-play.md). Without
// it nothing here changes what is built.
val play = (findProperty("play") as String?) == "true"
// The app's id on Google Play, permanent from the first upload (ci/check-aab.sh holds it to this
// value). Its own app beside the GitHub one (com.elad.faceblur). Nothing may depend on the literal
// id: the manifest and the code take it from the build (${applicationId}, context.packageName).
val playApplicationId = "com.eladkaufman.onit"

// vivo X300 Pro (Dimensity 9500) is arm64 only: keep just that ABI to slim the APK.
// CI's emulator test overrides this with -PabiFilters=x86_64.
// A test build (-Ptrial=true): "ONIT ניסיון", its own app beside ONIT and ONIT Beta, for trying a change on a phone before it
// goes anywhere (.github/workflows/trial-apk.yml). Without it nothing here changes what is built.
val trial = (findProperty("trial") as String?) == "true"

val abiList = ((project.findProperty("abiFilters") as String?) ?: "arm64-v8a").split(",")
// OpenCV with only the modules the app uses, when ci/fetch-opencv.sh put it in jniLibs.
val minimalOpenCv = abiList.all { file("src/main/jniLibs/$it/libopencv_java_min.so").exists() }

android {
    namespace = "com.elad.faceblur"
    compileSdk = 36
    // The NDK, pinned so a beta and the release built from it compile with the same one: the
    // default NDK of GitHub's ubuntu-24.04 runner image (ANDROID_NDK_HOME there, preinstalled).
    // Change it on purpose, when the image drops it. -PndkVersion=... overrides it locally.
    ndkVersion = (findProperty("ndkVersion") as String?) ?: "27.3.13750724"

    // The beta build (from develop, -Plabs=true): "ONIT Beta", its own app beside the real one,
    // with a BETA mark on its icon.
    val labs = (findProperty("labs") as String?) == "true"
    defaultConfig {
        check(!(trial && (labs || play))) { "-Ptrial=true can't be combined with -Plabs or -Pplay." }
        applicationId = if (trial) "com.elad.faceblur.trial" else if (labs) "com.elad.faceblur.labs" else "com.elad.faceblur"
        manifestPlaceholders["appLabel"] = if (trial) "ONIT ניסיון" else if (labs) "ONIT Beta" else "@string/app_name"
        manifestPlaceholders["appIcon"] = if (labs || trial) "@mipmap/ic_launcher_beta" else "@mipmap/ic_launcher"
        minSdk = 29
        targetSdk = 36
        versionCode = buildNumber
        // CI passes the version from the git tags (ci/version.sh); local builds are 0.0.0-dev.
        versionName = (findProperty("versionName") as String?) ?: "0.0.0-dev"
        ndk { abiFilters += abiList }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The app speaks Hebrew and English: other languages' library strings are left out.
        resourceConfigurations += listOf("en", "iw", "he")
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_static")
                // CI compiles the native code through ccache when the job set it up (ci/ccache.sh
                // sets CCACHE_DIR); other builds don't use it.
                if (System.getenv("CCACHE_DIR") != null) {
                    arguments += listOf("-DCMAKE_C_COMPILER_LAUNCHER=ccache", "-DCMAKE_CXX_COMPILER_LAUNCHER=ccache")
                }
            }
        }
    }

    // Whisper (speech to text) for subtitles; sources fetched by ci/fetch-whisper.sh.
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    signingConfigs {
        create("release") {
            storeFile = file("faceblur.jks")
            storePassword = "faceblur"
            keyAlias = "faceblur"
            keyPassword = "faceblur"
        }
    }

    // The Play build. The key above is public (it is in this repository), so nothing for Play may
    // be signed with it: it is replaced by the upload key from the environment, in every build type,
    // and a missing one stops the build.
    if (play) {
        check(!labs) { "-Pplay=true can't be combined with -Plabs=true: the beta isn't published on Play." }
        val code = (findProperty("versionCode") as String?)?.toIntOrNull()
        check(code != null && code in 1..2100000000) { "-Pplay=true needs -PversionCode=<number> (1 to 2100000000)." }
        check(findProperty("versionName") != null) { "-Pplay=true needs -PversionName=<X.Y.Z>." }
        fun env(name: String): String = System.getenv(name)?.takeIf { it.isNotEmpty() }
            ?: throw GradleException("-Pplay=true: the upload key is missing, set the environment variable $name. The Play build is never signed with the key in the repository.")
        val keystore = file(env("PLAY_UPLOAD_KEYSTORE"))
        check(keystore.isFile) { "-Pplay=true: PLAY_UPLOAD_KEYSTORE names no file." }
        val password = env("PLAY_UPLOAD_KEYSTORE_PASSWORD")
        signingConfigs.getByName("release") {
            storeFile = keystore
            storePassword = password
            keyAlias = "upload"
            keyPassword = password
        }
        defaultConfig {
            applicationId = playApplicationId
            versionCode = code
        }
        // Every language in every install: the app switches Hebrew / English by itself, and Play
        // would otherwise deliver only the phone's languages.
        bundle { language { enableSplit = false } }
    }

    buildTypes {
        release {
            // R8 drops unused library code (most of the APK's Java code); names are kept.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }

    // The licence texts the web app also serves (shared/assets/licences): one copy, packaged here
    // as assets/licences/*.txt, so the licence screens work offline.
    sourceSets {
        getByName("main") { assets.srcDir("../shared/assets") }
    }

    testOptions {
        unitTests {
            // The tool sheet demo's screenshots (src/test .../EditorSheetShotsTest.kt): Robolectric draws the composables on the JVM, Roborazzi saves the
            // PNGs to app/build/sheet-shots (CI uploads them). Nothing here changes the app.
            isIncludeAndroidResources = true
            all {
                it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
                it.systemProperty("roborazzi.test.record", "true")
            }
        }
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    packaging {
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
        jniLibs {
            // Compressed in the APK (about 43 -> 18 MB to download; the installer extracts them,
            // ~18 MB more on the device). The models aren't in the APK at all: see models/.
            useLegacyPackaging = true
            // The minimal OpenCV replaces the package's full library and the shared C++ runtime
            // only that one needed (the minimal one has it built in).
            if (minimalOpenCv) excludes += listOf("**/libopencv_java4.so", "**/libc++_shared.so")
            // ggml builds more CPU libraries than the app uses (app/src/main/cpp/CMakeLists.txt): none for SME (no kernel uses it without
            // KleidiAI), none for dot product without fp16 arithmetic (no phone has that: the baseline below it is the fallback).
            excludes += listOf("**/libggml-cpu-android_armv9.2_*.so", "**/libggml-cpu-android_armv8.2_1.so", "**/libparakeet.so")
        }
        // The dex compressed too (about 7 -> 3 MB).
        dex { useLegacyPackaging = true }
    }

    androidResources {
        // Read straight from the APK (sounds by MediaExtractor).
        noCompress += listOf("ogg")
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    val media3 = "1.6.1"
    implementation("androidx.media3:media3-transformer:$media3")
    implementation("androidx.media3:media3-effect:$media3")
    implementation("androidx.media3:media3-common:$media3")
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-ui:$media3")

    // Face detection (YuNet via OpenCV DNN) + optical-flow tracking, fully on-device.
    implementation("org.opencv:opencv:4.10.0")
    // The small Hebrew speech model (sherpa-onnx with ONNX Runtime inside), fetched by ci/fetch-sherpa-onnx.sh.
    implementation(files("libs/sherpa-onnx.aar"))
    // Face detection on the GPU (LiteRT, formerly TensorFlow Lite, with its GPU delegate).
    implementation("com.google.ai.edge.litert:litert:1.4.0")
    implementation("com.google.ai.edge.litert:litert-gpu:1.4.0")
    implementation("com.google.ai.edge.litert:litert-gpu-api:1.4.0")

    // Subtitle translation Hebrew <-> English, on the device.
    implementation("com.google.mlkit:translate:17.0.3")

    implementation(platform("androidx.compose:compose-bom:2025.05.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // Unit tests (JVM): the real org.json, since the Android stubs return nothing.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    // Screenshots on the JVM (the tool sheet demo): Robolectric + Roborazzi + Compose's test rule.
    testImplementation(platform("androidx.compose:compose-bom:2025.05.00"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.43.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.43.0")

    androidTestImplementation(platform("androidx.compose:compose-bom:2025.05.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("junit:junit:4.13.2")
}

// The fuzz of the subtitle masking runs longer in the weekly and manual full builds (ALIGN_FUZZ_RUNS): a cached result of a short run must not stand in for it.
tasks.withType<Test>().configureEach {
    inputs.property("alignFuzzRuns", providers.environmentVariable("ALIGN_FUZZ_RUNS").orElse(""))
}

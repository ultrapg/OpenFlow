/*
 * Copyright 2026 OpenFlow Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.voicebubble.openflow"
    compileSdk = 35

    androidResources {
        noCompress += listOf("tflite", "f16", "f32", "litertlm")
    }

    defaultConfig {
        applicationId = "com.voicebubble.openflow"
        minSdk = 26
        targetSdk = 35
        versionCode = 78
        versionName = "2.36.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }

        ndk {
            val includeX86 = project.findProperty("includeX86")?.toString()?.toBoolean() == true
            if (includeX86) {
                abiFilters += listOf("arm64-v8a", "x86_64")
            } else {
                abiFilters += listOf("arm64-v8a")
            }
        }
    }

    sourceSets {
        getByName("main") {
            val bundledCacheDir = file("/home/marvin/.cache/openflow-bundled-assets")
            val bundleOffline = project.findProperty("bundleOfflineModels")?.toString()?.toBoolean() == true
            if (bundleOffline && bundledCacheDir.exists()) {
                assets.srcDirs("src/main/assets", bundledCacheDir.absolutePath)
            }
            assets.srcDir(layout.buildDirectory.dir("generated/qnnlibs_litert_assets"))
        }
    }

    signingConfigs {
        create("release") {
            val candidateKeystores = listOfNotNull(
                System.getenv("RELEASE_KEYSTORE")?.let { file(it) },
                file("/home/coder/release.jks"),
                file("/home/coder/.android/release.jks"),
                file("../../release.jks"),
                file("../release.jks"),
                file("${System.getProperty("user.home")}/release.jks"),
                file("${System.getProperty("user.home")}/.android/release.jks")
            )
            val resolvedKeystore = candidateKeystores.firstOrNull { it.exists() }
            if (resolvedKeystore != null) {
                storeFile = resolvedKeystore
                storePassword = System.getenv("RELEASE_STORE_PASSWORD") ?: "password"
                keyAlias = System.getenv("RELEASE_KEY_ALIAS") ?: "key0"
                keyPassword = System.getenv("RELEASE_KEY_PASSWORD") ?: "password"
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            val releaseSigning = signingConfigs.getByName("release")
            if (releaseSigning.storeFile?.exists() == true) {
                signingConfig = releaseSigning
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf("-Xskip-metadata-version-check")
    }
    buildFeatures {
        compose = true
    }
    lint {
        disable += "NullSafeMutableLiveData"
        checkReleaseBuilds = false
    }
    packaging {
        jniLibs {
            useLegacyPackaging = true
            pickFirsts += listOf(
                "**/liblitertlm_jni.so",
                "**/libLiteRt.so",
                "**/libLiteRtClGlAccelerator.so",
                "**/libc++_shared.so"
            )
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // Accompanist for permissions
    implementation("com.google.accompanist:accompanist-permissions:0.36.0")

    // Navigation Compose
    implementation("androidx.navigation:navigation-compose:2.8.5")

    // Room
    val roomVersion = "2.7.2"
    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")

    // DataStore
    implementation("androidx.datastore:datastore-preferences:1.1.2")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Lifecycle service
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")

    // Unified LiteRT 2.3.2 Core & GPU OpenCL/GL Accelerator (declared before ai.desertant:* so pickFirsts
    // packages LiteRT 2.3.2's libLiteRt.so & libLiteRtClGlAccelerator.so required by LFM3 1.7B GPU int4/kv_cache_c,
    // while preserving 100% C-API symbol compatibility with Voz & Ear)
    implementation("com.google.ai.edge.litert:litert:2.3.2")
    implementation("com.google.ai.edge.litert:litert-gpu:2.3.2")

    // Desert Ant Labs Audio AI Ecosystem
    implementation("ai.desertant:voz:4.0.0")
    implementation("ai.desertant:ear:4.0.0")

    // ONNX Runtime Android with NNAPI / QNN NPU & XNNPACK Execution Providers for Punctuation & Casing Restoration
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")

    // Google AI Edge LiteRT-LM 0.19.0 & NPU Compiler/Dispatch Runtimes (S1-mini & Gemma 4 E2B)
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.19.0")
    implementation("com.google.ai.edge.litert:litert-npu-runtime-qualcomm:2.3.2")
    implementation("com.google.ai.edge.litert:litert-npu-runtime-mediatek:2.3.2")
    implementation("com.google.ai.edge.litert:litert-npu-runtime-google-tensor:2.3.2")

    // Lightweight prebuilt llama.cpp Android runtime (arm64-v8a, 16KB aligned, Qwen3 GGUF) for Spokenly Cleanup 1
    implementation("dev.ffmpegkit-maintained:llama-android:0.1.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

// QAIRT 2.50.0 runtime for LiteRT Qualcomm Hexagon NPU dispatch, kept in compressed APK assets
// (`assets/qnnlibs_litert/`) rather than `jniLibs` to avoid 16 KB ELF alignment issues and reduce APK bloat.
val litertQnnRuntime by configurations.creating {
    isTransitive = false
}

dependencies {
    add("litertQnnRuntime", "com.qualcomm.qti:qnn-runtime:2.50.0@aar")
}

val extractLitertQnnLibs = tasks.register<Sync>("extractLitertQnnLibs") {
    from({ zipTree(litertQnnRuntime.singleFile) }) {
        include(
            "jni/arm64-v8a/libQnnSystem.so",
            "jni/arm64-v8a/libQnnHtp.so",
            "jni/arm64-v8a/libQnnHtpV69Skel.so",
            "jni/arm64-v8a/libQnnHtpV69Stub.so",
            "jni/arm64-v8a/libQnnHtpV73Skel.so",
            "jni/arm64-v8a/libQnnHtpV73Stub.so",
            "jni/arm64-v8a/libQnnHtpV75Skel.so",
            "jni/arm64-v8a/libQnnHtpV75Stub.so",
            "jni/arm64-v8a/libQnnHtpV79Skel.so",
            "jni/arm64-v8a/libQnnHtpV79Stub.so",
            "jni/arm64-v8a/libQnnHtpV81Skel.so",
            "jni/arm64-v8a/libQnnHtpV81Stub.so"
        )
        eachFile {
            path = name
        }
        includeEmptyDirs = false
    }
    into(layout.buildDirectory.dir("generated/qnnlibs_litert_assets/qnnlibs_litert"))
}

tasks.configureEach {
    if ((name.startsWith("merge") && name.contains("Assets")) ||
        (name.startsWith("generate") && name.contains("Assets")) ||
        name.contains("lint", ignoreCase = true)
    ) {
        dependsOn(extractLitertQnnLibs)
    }
}


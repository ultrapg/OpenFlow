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

import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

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
        versionCode = 95
        versionName = "2.53.0"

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

        externalNativeBuild {
            cmake {
                cppFlags("-std=c++17", "-O3")
                arguments(
                    "-DANDROID_STL=c++_static",
                    "-DOPENFLOW_LLAMA_GEN_DIR=${layout.buildDirectory.dir("generated/llama_hexagon").get().asFile.absolutePath}"
                )
            }
        }
    }

    ndkVersion = "28.0.12433566"

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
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
            assets.srcDir(layout.buildDirectory.dir("generated/qnnlibs_prepare_assets"))
            assets.srcDir(layout.buildDirectory.dir("generated/llama_hexagon/assets"))
            jniLibs.srcDir(layout.buildDirectory.dir("generated/qnnlibs_litert_jni"))
            jniLibs.srcDir(layout.buildDirectory.dir("generated/llama_hexagon/jniLibs"))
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

    // Unified LiteRT 2.4.2 Core & GPU OpenCL/GL Accelerator (declared before ai.desertant:* so pickFirsts
    // packages LiteRT 2.4.2's libLiteRt.so & libLiteRtClGlAccelerator.so aligned with LiteRT-LM 0.19.1
    // and the LiteRtDispatchQueryInterface ABI while preserving C-API compatibility with Voz & Ear).
    implementation("com.google.ai.edge.litert:litert:2.4.2")
    implementation("com.google.ai.edge.litert:litert-gpu:2.4.2")

    // Desert Ant Labs Audio AI Ecosystem
    implementation("ai.desertant:voz:4.0.0")
    implementation("ai.desertant:ear:4.0.0")

    // ONNX Runtime Android (1.27.0 adds 2-bit MatMulNBits for Parakeet Redux + NNAPI/XNNPACK EPs)
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.27.0")

    // Google AI Edge LiteRT-LM 0.19.1 & NPU Compiler/Dispatch Runtimes 2.4.2 (S1-mini, Gemma 4 E2B, Parakeet, Whisper)
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.19.1")
    implementation("com.google.ai.edge.litert:litert-npu-runtime-qualcomm:2.4.2")
    implementation("com.google.ai.edge.litert:litert-npu-runtime-mediatek:2.4.2")
    implementation("com.google.ai.edge.litert:litert-npu-runtime-google-tensor:2.4.2")

    // Note: llama.cpp v1.1.1 + Qualcomm Hexagon HTP NPU native runtime is staged by `prepareLlamaHexagonNative`

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

// QAIRT 2.52.0 runtime for LiteRT 2.4.2 Qualcomm Hexagon NPU dispatch:
// - ARM64 host libraries (`libQnnHtp.so`, `libQnnSystem.so`, `libQnnHtpV*Stub.so`) all have 16 KB
//   (`0x4000`) ELF LOAD alignment and are packaged in `jniLibs/arm64-v8a/` so Android 15 SELinux
//   allows `dlopen()` directly from `nativeLibraryDir` (symlinked into the per-vendor dispatch dir).
// - Hexagon DSP Skels (`ELF machine 164`) are streamed via FastRPC (`ADSP_LIBRARY_PATH`), so they
//   stay compressed in `assets/qnnlibs_litert/`.
// - `libQnnHtpPrepare.so` is staged separately in `assets/qnnlibs_prepare/` for on-demand AoT compilation.
val litertQnnRuntime by configurations.creating {
    isTransitive = false
}

dependencies {
    add("litertQnnRuntime", "com.qualcomm.qti:qnn-runtime:2.52.0@aar")
}

val extractLitertQnnArm64Libs = tasks.register<Sync>("extractLitertQnnArm64Libs") {
    from({ zipTree(litertQnnRuntime.singleFile) }) {
        include(
            "jni/arm64-v8a/libQnnSystem.so",
            "jni/arm64-v8a/libQnnHtp.so",
            "jni/arm64-v8a/libQnnHtpV69Stub.so",
            "jni/arm64-v8a/libQnnHtpV73Stub.so",
            "jni/arm64-v8a/libQnnHtpV75Stub.so",
            "jni/arm64-v8a/libQnnHtpV79Stub.so",
            "jni/arm64-v8a/libQnnHtpV81Stub.so",
            "jni/arm64-v8a/libQnnHtpV85Stub.so"
        )
        eachFile {
            path = name
        }
        includeEmptyDirs = false
    }
    into(layout.buildDirectory.dir("generated/qnnlibs_litert_jni/arm64-v8a"))
}

val extractLitertQnnLibs = tasks.register<Sync>("extractLitertQnnLibs") {
    from({ zipTree(litertQnnRuntime.singleFile) }) {
        include(
            "jni/arm64-v8a/libQnnHtpV69Skel.so",
            "jni/arm64-v8a/libQnnHtpV73Skel.so",
            "jni/arm64-v8a/libQnnHtpV75Skel.so",
            "jni/arm64-v8a/libQnnHtpV79Skel.so",
            "jni/arm64-v8a/libQnnHtpV81Skel.so",
            "jni/arm64-v8a/libQnnHtpV85Skel.so"
        )
        eachFile {
            path = name
        }
        includeEmptyDirs = false
    }
    into(layout.buildDirectory.dir("generated/qnnlibs_litert_assets/qnnlibs_litert"))
}

val extractLitertQnnPrepare = tasks.register<Sync>("extractLitertQnnPrepare") {
    from({ zipTree(litertQnnRuntime.singleFile) }) {
        include("jni/arm64-v8a/libQnnHtpPrepare.so")
        eachFile {
            path = name
        }
        includeEmptyDirs = false
    }
    into(layout.buildDirectory.dir("generated/qnnlibs_prepare_assets/qnnlibs_prepare"))
}

val prepareLlamaHexagonNative = tasks.register("prepareLlamaHexagonNative") {
    val genDir = layout.buildDirectory.dir("generated/llama_hexagon")
    val cacheDir = File(gradle.gradleUserHomeDir, "caches/openflow-llama-hexagon-v1.1.1-1")
    outputs.dir(genDir)

    doLast {
        data class TarSpec(val name: String, val sha256: String, val url: String)
        val specs = listOf(
            TarSpec(
                name = "llamadart-native-android-arm64-hexagon-v1.1.1-1.tar.gz",
                sha256 = "2fb875aac13b0eb953fa49d28c25436d040e71d2f1e51b09c06b503e3831cb21",
                url = "https://github.com/leehack/llamadart-native/releases/download/v1.1.1-1/llamadart-native-android-arm64-hexagon-v1.1.1-1.tar.gz"
            ),
            TarSpec(
                name = "llamadart-native-android-arm64-v1.1.1-1.tar.gz",
                sha256 = "07a2e4ca10168da5c3ddfce87e120618a2610f1610aa9433d993b322ecb6018f",
                url = "https://github.com/leehack/llamadart-native/releases/download/v1.1.1-1/llamadart-native-android-arm64-v1.1.1-1.tar.gz"
            ),
            TarSpec(
                name = "llamadart-native-headers-v1.1.1-1.tar.gz",
                sha256 = "7f8e3032d1eed97930b6371cefe3bb820733cc4de0d7622bd28845b63f615605",
                url = "https://github.com/leehack/llamadart-native/releases/download/v1.1.1-1/llamadart-native-headers-v1.1.1-1.tar.gz"
            )
        )

        fun sha256Hex(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { b -> "%02x".format(b) }
        }

        fun runTar(vararg args: String) {
            val proc = ProcessBuilder(listOf("tar") + args)
                .redirectErrorStream(true)
                .start()
            val out = proc.inputStream.bufferedReader().readText()
            val code = proc.waitFor()
            if (code != 0) {
                throw GradleException("tar ${args.joinToString(" ")} failed ($code): $out")
            }
        }

        val outRoot = genDir.get().asFile
        val stampFile = File(outRoot, ".v1.1.1-1.stamp")
        val incDir = File(outRoot, "include")
        val jniDir = File(outRoot, "jniLibs/arm64-v8a")
        val assetDir = File(outRoot, "assets/llama_hexagon")
        val expectedStamp = specs.joinToString("|") { it.sha256 }
        if (stampFile.isFile &&
            stampFile.readText() == expectedStamp &&
            File(jniDir, "libllama.so").isFile &&
            File(jniDir, "libggml-hexagon.so").isFile &&
            File(incDir, "llama_cpp/include/llama.h").isFile &&
            File(assetDir, "libggml-htp-v75.so").isFile
        ) {
            return@doLast
        }

        cacheDir.mkdirs()
        for (spec in specs) {
            val target = File(cacheDir, spec.name)
            if (target.isFile && sha256Hex(target) == spec.sha256) {
                continue
            }
            val tmp = File(cacheDir, "${spec.name}.tmp")
            logger.lifecycle("Downloading ${spec.name} for llama.cpp + Hexagon HTP...")
            val conn = URI(spec.url).toURL().openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = true
            conn.connectTimeout = 30_000
            conn.readTimeout = 120_000
            conn.inputStream.use { input ->
                tmp.outputStream().use { output -> input.copyTo(output, bufferSize = 64 * 1024) }
            }
            val actual = sha256Hex(tmp)
            if (actual != spec.sha256) {
                tmp.delete()
                throw GradleException("SHA-256 mismatch for ${spec.name}: expected ${spec.sha256}, got $actual")
            }
            Files.move(
                tmp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
        }

        outRoot.deleteRecursively()
        incDir.mkdirs()
        jniDir.mkdirs()
        assetDir.mkdirs()

        val hexTar = File(cacheDir, specs[0].name).absolutePath
        val coreTar = File(cacheDir, specs[1].name).absolutePath
        val hdrTar = File(cacheDir, specs[2].name).absolutePath

        runTar("-xzf", hdrTar, "-C", incDir.absolutePath, "llama_cpp/include", "llama_cpp/ggml/include")
        runTar(
            "-xzf", coreTar, "-C", jniDir.absolutePath,
            "./libllama.so",
            "./libggml.so",
            "./libggml-base.so",
            "./libggml-cpu-android_armv8.0_1.so",
            "./libggml-cpu-android_armv8.2_2.so",
            "./libggml-cpu-android_armv8.6_1.so"
        )
        runTar("-xzf", hexTar, "-C", jniDir.absolutePath, "libggml-hexagon.so")
        runTar(
            "-xzf", hexTar, "-C", assetDir.absolutePath, "--strip-components=2",
            "assets/hexagon/libggml-htp-v73.so",
            "assets/hexagon/libggml-htp-v75.so",
            "assets/hexagon/libggml-htp-v79.so",
            "assets/hexagon/libggml-htp-v81.so",
            "assets/hexagon/libggml-htp-v85.so"
        )
        stampFile.writeText(expectedStamp)
    }
}

tasks.configureEach {
    if ((name.startsWith("merge") && name.contains("Assets")) ||
        (name.startsWith("generate") && name.contains("Assets")) ||
        name.contains("lint", ignoreCase = true)
    ) {
        dependsOn(extractLitertQnnArm64Libs)
        dependsOn(extractLitertQnnLibs)
        dependsOn(extractLitertQnnPrepare)
        dependsOn(prepareLlamaHexagonNative)
    }
    if (name == "preBuild") {
        dependsOn(extractLitertQnnArm64Libs)
        dependsOn(extractLitertQnnLibs)
        dependsOn(extractLitertQnnPrepare)
        dependsOn(prepareLlamaHexagonNative)
    }
    if (name.startsWith("configureCMake") ||
        name.startsWith("buildCMake") ||
        (name.startsWith("merge") && name.contains("JniLib"))
    ) {
        dependsOn(extractLitertQnnArm64Libs)
        dependsOn(prepareLlamaHexagonNative)
    }
}


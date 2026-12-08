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

package com.voicebubble.openflow.core.speech

import org.json.JSONObject

data class OpenFlowLlamaModel(
    val handle: Long,
    val contextSize: Int,
    val threads: Int,
    val usingHexagon: Boolean,
    val backendLabel: String
) {
    val isLoaded: Boolean
        get() = handle != 0L
}

data class OpenFlowLlamaResult(
    val text: String,
    val tokensGenerated: Int,
    val tokensPerSecond: Float,
    val promptEvalTimeMs: Long,
    val generateTimeMs: Long
)

/**
 * Direct JNI bridge to our locally built `libopenflow_llama_jni.so` + prebuilt `llama.cpp`
 * with Qualcomm Hexagon HTP NPU (`libggml-hexagon.so`) and CPU backends.
 */
object OpenFlowLlamaJni {

    @Volatile
    private var librariesLoaded = false
    private val loadLock = Any()

    fun ensureLibrariesLoaded() {
        if (librariesLoaded) return
        synchronized(loadLock) {
            if (librariesLoaded) return
            // Preload shared dependencies in topological order before JNI glue so dlopen resolves cleanly.
            runCatching { System.loadLibrary("ggml-base") }
            runCatching { System.loadLibrary("ggml") }
            runCatching { System.loadLibrary("llama") }
            System.loadLibrary("openflow_llama_jni")
            librariesLoaded = true
        }
    }

    fun initBackends(
        nativeLibDir: String,
        adspLibraryPath: String,
        enableHexagon: Boolean,
        lowMemory: Boolean
    ): String {
        ensureLibrariesLoaded()
        return nativeInitBackends(nativeLibDir, adspLibraryPath, enableHexagon, lowMemory)
    }

    fun loadModel(
        modelPath: String,
        contextSize: Int,
        threads: Int,
        preferHexagon: Boolean
    ): OpenFlowLlamaModel {
        ensureLibrariesLoaded()
        val pair = nativeLoadModel(modelPath, contextSize, threads, preferHexagon)
        require(pair.size >= 2 && pair[0] != 0L) {
            "nativeLoadModel returned invalid handle for $modelPath"
        }
        val handle = pair[0]
        val usingHex = pair[1] != 0L
        val backendName = runCatching { nativeGetHandleBackend(handle) }.getOrDefault(
            if (usingHex) "HTP0" else "CPU"
        )
        return OpenFlowLlamaModel(
            handle = handle,
            contextSize = contextSize,
            threads = threads,
            usingHexagon = usingHex,
            backendLabel = backendName
        )
    }

    fun complete(
        model: OpenFlowLlamaModel,
        prompt: String,
        systemPrompt: String = "",
        maxTokens: Int = 512,
        temperature: Float = 0.0f,
        topP: Float = 1.0f,
        topK: Int = 1,
        seed: Int = 42
    ): OpenFlowLlamaResult {
        ensureLibrariesLoaded()
        val rawJson = nativeComplete(
            handle = model.handle,
            prompt = prompt,
            systemPrompt = systemPrompt,
            maxTokens = maxTokens,
            temperature = temperature,
            topP = topP,
            topK = topK,
            seed = seed
        )
        return parseResultJson(rawJson)
    }

    fun releaseModel(model: OpenFlowLlamaModel) {
        if (model.handle == 0L) return
        ensureLibrariesLoaded()
        nativeReleaseModel(model.handle)
    }

    fun getSystemInfo(): String {
        ensureLibrariesLoaded()
        return nativeGetSystemInfo()
    }

    internal fun parseResultJson(rawJson: String): OpenFlowLlamaResult {
        val obj = JSONObject(rawJson)
        return OpenFlowLlamaResult(
            text = obj.optString("text", ""),
            tokensGenerated = obj.optInt("tokensGenerated", 0),
            tokensPerSecond = obj.optDouble("tokensPerSecond", 0.0).toFloat(),
            promptEvalTimeMs = obj.optLong("promptEvalTimeMs", 0L),
            generateTimeMs = obj.optLong("generateTimeMs", 0L)
        )
    }

    external fun nativeInitBackends(
        nativeLibDir: String,
        adspLibraryPath: String,
        enableHexagon: Boolean,
        lowMemory: Boolean
    ): String

    external fun nativeLoadModel(
        modelPath: String,
        contextSize: Int,
        threads: Int,
        preferHexagon: Boolean
    ): LongArray

    external fun nativeComplete(
        handle: Long,
        prompt: String,
        systemPrompt: String,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        topK: Int,
        seed: Int
    ): String

    external fun nativeGetHandleBackend(handle: Long): String

    external fun nativeReleaseModel(handle: Long)

    external fun nativeGetSystemInfo(): String
}

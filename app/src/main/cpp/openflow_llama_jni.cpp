#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <chrono>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <sstream>
#include <string>
#include <sys/stat.h>
#include <vector>

#ifndef OPENFLOW_LLAMA_STUB_ONLY
#include "llama.h"
#include "ggml-backend.h"
#endif

#define LOG_TAG "OpenFlowLlamaJni"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

std::string jstringToStd(JNIEnv * env, jstring jstr) {
    if (jstr == nullptr) return "";
    const char * utf = env->GetStringUTFChars(jstr, nullptr);
    if (utf == nullptr) return "";
    std::string out(utf);
    env->ReleaseStringUTFChars(jstr, utf);
    return out;
}

void throwRuntimeException(JNIEnv * env, const std::string & message) {
    jclass exCls = env->FindClass("java/lang/RuntimeException");
    if (exCls != nullptr) {
        env->ThrowNew(exCls, message.c_str());
    }
}

std::string jsonEscape(const std::string & input) {
    std::string out;
    out.reserve(input.size() + 16);
    for (unsigned char c : input) {
        switch (c) {
            case '\"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\b': out += "\\b"; break;
            case '\f': out += "\\f"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (c < 0x20) {
                    char buf[8];
                    std::snprintf(buf, sizeof(buf), "\\u%04x", static_cast<unsigned int>(c));
                    out += buf;
                } else {
                    out += static_cast<char>(c);
                }
                break;
        }
    }
    return out;
}

#ifndef OPENFLOW_LLAMA_STUB_ONLY

bool fileExists(const std::string & path) {
    struct stat st {};
    return ::stat(path.c_str(), &st) == 0 && S_ISREG(st.st_mode);
}

struct OpenFlowLlamaHandle {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    int32_t n_ctx = 4096;
    int32_t n_ubatch = 256;
    int32_t threads = 4;
    bool using_hexagon = false;
    std::string backend_name;
    std::mutex inference_mutex;
};

std::mutex g_backend_mutex;
bool g_cpu_plugins_loaded = false;
bool g_hexagon_plugin_loaded = false;
bool g_llama_backend_initialized = false;

ggml_backend_dev_t findHexagonDevice() {
    size_t count = ggml_backend_dev_count();
    ggml_backend_dev_t firstHtp = nullptr;
    for (size_t i = 0; i < count; ++i) {
        ggml_backend_dev_t dev = ggml_backend_dev_get(i);
        if (dev == nullptr) continue;
        const char * name = ggml_backend_dev_name(dev);
        if (name == nullptr) continue;
        if (std::strcmp(name, "HTP0") == 0) {
            return dev;
        }
        if (firstHtp == nullptr && std::strncmp(name, "HTP", 3) == 0) {
            firstHtp = dev;
        }
    }
    return firstHtp;
}

ggml_backend_dev_t findCpuDevice() {
    ggml_backend_dev_t cpu = ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU);
    if (cpu != nullptr) return cpu;
    size_t count = ggml_backend_dev_count();
    for (size_t i = 0; i < count; ++i) {
        ggml_backend_dev_t dev = ggml_backend_dev_get(i);
        if (dev != nullptr && ggml_backend_dev_type(dev) == GGML_BACKEND_DEVICE_TYPE_CPU) {
            return dev;
        }
    }
    return nullptr;
}

std::string listRegisteredDevicesLocked() {
    std::ostringstream oss;
    size_t count = ggml_backend_dev_count();
    for (size_t i = 0; i < count; ++i) {
        ggml_backend_dev_t dev = ggml_backend_dev_get(i);
        if (dev == nullptr) continue;
        if (oss.tellp() > 0) oss << ",";
        const char * name = ggml_backend_dev_name(dev);
        oss << (name != nullptr ? name : "unknown");
    }
    return oss.str();
}

llama_context_params buildContextParams(int32_t contextSize, int32_t threads, bool hexagonOffload) {
    llama_context_params cparams = llama_context_default_params();
    int32_t safeCtx = std::max<int32_t>(512, contextSize);
    int32_t batchCap = std::min<int32_t>(safeCtx, 512);
    int32_t ubatchCap = std::min<int32_t>(batchCap, 256);
    cparams.n_ctx = static_cast<uint32_t>(safeCtx);
    cparams.n_batch = static_cast<uint32_t>(batchCap);
    cparams.n_ubatch = static_cast<uint32_t>(ubatchCap);
    cparams.n_threads = threads;
    cparams.n_threads_batch = threads;
    cparams.offload_kqv = hexagonOffload;
    cparams.op_offload = hexagonOffload;
    cparams.no_perf = true;
    return cparams;
}

std::string formatChatPrompt(
        llama_model * model,
        const std::string & systemPrompt,
        const std::string & userPrompt
) {
    if (systemPrompt.empty() && userPrompt.rfind("<|im_start|>", 0) == 0) {
        return userPrompt;
    }
    const char * tmpl = llama_model_chat_template(model, nullptr);
    if (tmpl == nullptr || tmpl[0] == '\0') {
        if (systemPrompt.empty()) return userPrompt;
        return systemPrompt + "\n\n" + userPrompt;
    }

    std::vector<llama_chat_message> msgs;
    if (!systemPrompt.empty()) {
        msgs.push_back(llama_chat_message{"system", systemPrompt.c_str()});
    }
    msgs.push_back(llama_chat_message{"user", userPrompt.c_str()});

    int32_t cap = static_cast<int32_t>((systemPrompt.size() + userPrompt.size()) * 2 + 256);
    std::vector<char> buf(static_cast<size_t>(cap));
    int32_t needed = llama_chat_apply_template(
            tmpl,
            msgs.data(),
            msgs.size(),
            true,
            buf.data(),
            static_cast<int32_t>(buf.size())
    );
    if (needed < 0) {
        LOGW("llama_chat_apply_template returned %d; falling back to Qwen3 ChatML format", needed);
        std::string fallback;
        if (!systemPrompt.empty()) {
            fallback += "<|im_start|>system\n" + systemPrompt + "<|im_end|>\n";
        }
        fallback += "<|im_start|>user\n" + userPrompt + "<|im_end|>\n<|im_start|>assistant\n";
        return fallback;
    }
    if (needed > static_cast<int32_t>(buf.size())) {
        buf.resize(static_cast<size_t>(needed) + 8);
        int32_t retry = llama_chat_apply_template(
                tmpl,
                msgs.data(),
                msgs.size(),
                true,
                buf.data(),
                static_cast<int32_t>(buf.size())
        );
        if (retry > 0) {
            return std::string(buf.data(), static_cast<size_t>(retry));
        }
    }
    return std::string(buf.data(), static_cast<size_t>(needed));
}

#endif // !OPENFLOW_LLAMA_STUB_ONLY

} // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_voicebubble_openflow_core_speech_OpenFlowLlamaJni_nativeInitBackends(
        JNIEnv * env,
        jobject /* thiz */,
        jstring jNativeLibDir,
        jstring jAdspLibraryPath,
        jboolean enableHexagon,
        jboolean lowMemory
) {
#ifdef OPENFLOW_LLAMA_STUB_ONLY
    (void) jNativeLibDir;
    (void) jAdspLibraryPath;
    (void) enableHexagon;
    (void) lowMemory;
    return env->NewStringUTF("stub");
#else
    std::lock_guard<std::mutex> lock(g_backend_mutex);
    std::string nativeLibDir = jstringToStd(env, jNativeLibDir);
    std::string adspLibraryPath = jstringToStd(env, jAdspLibraryPath);

    if (!g_cpu_plugins_loaded && !nativeLibDir.empty()) {
        const char * cpuPlugins[] = {
            "libggml-cpu-android_armv8.0_1.so",
            "libggml-cpu-android_armv8.2_2.so",
            "libggml-cpu-android_armv8.6_1.so"
        };
        for (const char * pluginName : cpuPlugins) {
            std::string fullPath = nativeLibDir + "/" + pluginName;
            if (fileExists(fullPath)) {
                ggml_backend_reg_t reg = ggml_backend_load(fullPath.c_str());
                LOGI("Loaded CPU plugin %s -> %p", pluginName, reinterpret_cast<void *>(reg));
            }
        }
        g_cpu_plugins_loaded = true;
    }

    if (enableHexagon && !g_hexagon_plugin_loaded && !nativeLibDir.empty()) {
        if (!adspLibraryPath.empty()) {
            ::setenv("ADSP_LIBRARY_PATH", adspLibraryPath.c_str(), 1);
            LOGI("Configured ADSP_LIBRARY_PATH=%s", adspLibraryPath.c_str());
        }
        ::setenv("GGML_HEXAGON_POWER_MODE", lowMemory ? "balanced" : "burst", 1);

        std::string hexPath = nativeLibDir + "/libggml-hexagon.so";
        if (fileExists(hexPath)) {
            ggml_backend_reg_t hexReg = ggml_backend_load(hexPath.c_str());
            if (hexReg != nullptr) {
                g_hexagon_plugin_loaded = true;
                LOGI("Loaded Hexagon backend plugin successfully from %s", hexPath.c_str());
            } else {
                LOGW("ggml_backend_load returned null for %s", hexPath.c_str());
            }
        } else {
            LOGW("Hexagon plugin missing at %s", hexPath.c_str());
        }
    }

    if (!g_llama_backend_initialized) {
        llama_backend_init();
        g_llama_backend_initialized = true;
    }

    std::string devs = listRegisteredDevicesLocked();
    LOGI("Registered GGML devices: %s", devs.c_str());
    return env->NewStringUTF(devs.c_str());
#endif
}

JNIEXPORT jlongArray JNICALL
Java_com_voicebubble_openflow_core_speech_OpenFlowLlamaJni_nativeLoadModel(
        JNIEnv * env,
        jobject /* thiz */,
        jstring jModelPath,
        jint contextSize,
        jint threads,
        jboolean preferHexagon
) {
#ifdef OPENFLOW_LLAMA_STUB_ONLY
    (void) jModelPath;
    (void) contextSize;
    (void) threads;
    (void) preferHexagon;
    throwRuntimeException(env, "Hexagon/llama.cpp native runtime unavailable on stub ABI");
    return nullptr;
#else
    std::string modelPath = jstringToStd(env, jModelPath);
    if (modelPath.empty()) {
        throwRuntimeException(env, "Empty GGUF model path");
        return nullptr;
    }

    ggml_backend_dev_t htpDev = preferHexagon ? findHexagonDevice() : nullptr;
    ggml_backend_dev_t cpuDev = findCpuDevice();
    int32_t safeThreads = std::max<int32_t>(1, threads);
    int32_t safeCtx = std::max<int32_t>(512, contextSize);

    llama_model * loadedModel = nullptr;
    llama_context * loadedCtx = nullptr;
    bool usingHexagon = false;
    std::string backendName = "CPU";

    if (preferHexagon && htpDev != nullptr) {
        ggml_backend_dev_t devs[3] = { htpDev, cpuDev, nullptr };
        if (cpuDev == nullptr) devs[1] = nullptr;

        llama_model_params mparams = llama_model_default_params();
        mparams.devices = devs;
        mparams.n_gpu_layers = -1;

        loadedModel = llama_model_load_from_file(modelPath.c_str(), mparams);
        if (loadedModel != nullptr) {
            llama_context_params cparams = buildContextParams(safeCtx, safeThreads, true);
            loadedCtx = llama_init_from_model(loadedModel, cparams);
            if (loadedCtx != nullptr) {
                usingHexagon = true;
                const char * htpName = ggml_backend_dev_name(htpDev);
                backendName = htpName != nullptr ? std::string(htpName) : "HTP0";
                LOGI("Loaded GGUF model on Qualcomm Hexagon NPU (%s)", backendName.c_str());
            } else {
                LOGW("llama_init_from_model failed on Hexagon HTP; falling back to CPU");
                llama_model_free(loadedModel);
                loadedModel = nullptr;
            }
        } else {
            LOGW("llama_model_load_from_file failed on Hexagon HTP; falling back to CPU");
        }
    }

    if (loadedModel == nullptr) {
        ggml_backend_dev_t cpuDevs[2] = { cpuDev, nullptr };
        llama_model_params mparams = llama_model_default_params();
        if (cpuDev != nullptr) {
            mparams.devices = cpuDevs;
        }
        mparams.n_gpu_layers = 0;

        loadedModel = llama_model_load_from_file(modelPath.c_str(), mparams);
        if (loadedModel == nullptr) {
            throwRuntimeException(env, "Failed to load GGUF model at " + modelPath);
            return nullptr;
        }
        llama_context_params cparams = buildContextParams(safeCtx, safeThreads, false);
        loadedCtx = llama_init_from_model(loadedModel, cparams);
        if (loadedCtx == nullptr) {
            llama_model_free(loadedModel);
            throwRuntimeException(env, "Failed to create llama_context for GGUF model");
            return nullptr;
        }
        usingHexagon = false;
        backendName = "CPU";
        LOGI("Loaded GGUF model on CPU (%d threads)", safeThreads);
    }

    auto * handle = new OpenFlowLlamaHandle();
    handle->model = loadedModel;
    handle->ctx = loadedCtx;
    handle->n_ctx = static_cast<int32_t>(llama_n_ctx(loadedCtx));
    handle->n_ubatch = static_cast<int32_t>(llama_n_ubatch(loadedCtx));
    if (handle->n_ubatch <= 0) handle->n_ubatch = 256;
    handle->threads = safeThreads;
    handle->using_hexagon = usingHexagon;
    handle->backend_name = backendName;

    jlong outVals[2] = {
        reinterpret_cast<jlong>(handle),
        usingHexagon ? 1L : 0L
    };
    jlongArray arr = env->NewLongArray(2);
    env->SetLongArrayRegion(arr, 0, 2, outVals);
    return arr;
#endif
}

JNIEXPORT jstring JNICALL
Java_com_voicebubble_openflow_core_speech_OpenFlowLlamaJni_nativeComplete(
        JNIEnv * env,
        jobject /* thiz */,
        jlong jHandle,
        jstring jPrompt,
        jstring jSystemPrompt,
        jint maxTokens,
        jfloat temperature,
        jfloat topP,
        jint topK,
        jint seed
) {
#ifdef OPENFLOW_LLAMA_STUB_ONLY
    (void) jHandle; (void) jPrompt; (void) jSystemPrompt;
    (void) maxTokens; (void) temperature; (void) topP; (void) topK; (void) seed;
    throwRuntimeException(env, "Stub ABI");
    return nullptr;
#else
    auto * handle = reinterpret_cast<OpenFlowLlamaHandle *>(jHandle);
    if (handle == nullptr || handle->model == nullptr || handle->ctx == nullptr) {
        throwRuntimeException(env, "Invalid llama model handle");
        return nullptr;
    }

    std::lock_guard<std::mutex> lock(handle->inference_mutex);
    std::string prompt = jstringToStd(env, jPrompt);
    std::string systemPrompt = jstringToStd(env, jSystemPrompt);

    std::string formatted = formatChatPrompt(handle->model, systemPrompt, prompt);
    const llama_vocab * vocab = llama_model_get_vocab(handle->model);
    if (vocab == nullptr) {
        throwRuntimeException(env, "llama_model_get_vocab returned null");
        return nullptr;
    }

    int32_t estCap = static_cast<int32_t>(formatted.size()) + 16;
    std::vector<llama_token> promptTokens(static_cast<size_t>(estCap));
    int32_t nPromptTokens = llama_tokenize(
            vocab,
            formatted.data(),
            static_cast<int32_t>(formatted.size()),
            promptTokens.data(),
            static_cast<int32_t>(promptTokens.size()),
            true,
            true
    );
    if (nPromptTokens < 0) {
        promptTokens.resize(static_cast<size_t>(-nPromptTokens) + 8);
        nPromptTokens = llama_tokenize(
                vocab,
                formatted.data(),
                static_cast<int32_t>(formatted.size()),
                promptTokens.data(),
                static_cast<int32_t>(promptTokens.size()),
                true,
                true
        );
    }
    if (nPromptTokens <= 0) {
        throwRuntimeException(env, "Failed to tokenize prompt");
        return nullptr;
    }
    int32_t maxPromptTokens = std::max<int32_t>(1, handle->n_ctx - 16);
    if (nPromptTokens > maxPromptTokens) {
        nPromptTokens = maxPromptTokens;
    }
    promptTokens.resize(static_cast<size_t>(nPromptTokens));

    llama_memory_clear(llama_get_memory(handle->ctx), true);

    llama_batch_ext * batch = llama_batch_ext_init(handle->ctx);
    if (batch == nullptr) {
        throwRuntimeException(env, "llama_batch_ext_init failed");
        return nullptr;
    }

    llama_sampler * smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (smpl == nullptr) {
        llama_batch_ext_free(batch);
        throwRuntimeException(env, "llama_sampler_chain_init failed");
        return nullptr;
    }
    if (temperature <= 0.0f || topK <= 1) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(smpl, llama_sampler_init_top_k(topK));
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(topP, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(static_cast<uint32_t>(seed)));
    }

    auto prefillStart = std::chrono::steady_clock::now();
    int32_t ubatchSize = std::max<int32_t>(1, handle->n_ubatch);
    for (int32_t offset = 0; offset < nPromptTokens; offset += ubatchSize) {
        int32_t chunkEnd = std::min<int32_t>(nPromptTokens, offset + ubatchSize);
        llama_batch_ext_clear(batch);
        int32_t lastIdxInChunk = -1;
        for (int32_t p = offset; p < chunkEnd; ++p) {
            int32_t idx = llama_batch_ext_add_token(batch, 0, promptTokens[static_cast<size_t>(p)]);
            if (idx < 0) {
                llama_sampler_free(smpl);
                llama_batch_ext_free(batch);
                throwRuntimeException(env, "llama_batch_ext_add_token failed during prefill");
                return nullptr;
            }
            llama_pos posVal = static_cast<llama_pos>(p);
            llama_batch_ext_set_pos(batch, idx, &posVal);
            lastIdxInChunk = idx;
        }
        if (chunkEnd == nPromptTokens && lastIdxInChunk >= 0) {
            llama_batch_ext_set_output_logits(batch, lastIdxInChunk, true);
        }
        int32_t rc = llama_process(handle->ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
        if (rc != 0) {
            llama_sampler_free(smpl);
            llama_batch_ext_free(batch);
            throwRuntimeException(env, "llama_process prefill failed with code " + std::to_string(rc));
            return nullptr;
        }
    }
    auto prefillEnd = std::chrono::steady_clock::now();
    int64_t promptEvalMs = std::chrono::duration_cast<std::chrono::milliseconds>(prefillEnd - prefillStart).count();

    auto genStart = std::chrono::steady_clock::now();
    std::string generatedText;
    int32_t tokensGenerated = 0;
    int32_t nCur = nPromptTokens;
    int32_t safeMaxTokens = std::min<int32_t>(std::max<int32_t>(1, maxTokens), std::max<int32_t>(1, handle->n_ctx - nPromptTokens - 1));
    std::vector<char> pieceBuf(256);

    for (int32_t step = 0; step < safeMaxTokens && nCur < handle->n_ctx; ++step) {
        llama_token nextTok = llama_sampler_sample(smpl, handle->ctx, -1);
        if (llama_vocab_is_eog(vocab, nextTok)) {
            break;
        }

        int32_t pieceLen = llama_token_to_piece(
                vocab,
                nextTok,
                pieceBuf.data(),
                static_cast<int32_t>(pieceBuf.size()),
                0,
                false
        );
        if (pieceLen < 0) {
            pieceBuf.resize(static_cast<size_t>(-pieceLen) + 8);
            pieceLen = llama_token_to_piece(
                    vocab,
                    nextTok,
                    pieceBuf.data(),
                    static_cast<int32_t>(pieceBuf.size()),
                    0,
                    false
            );
        }
        if (pieceLen > 0) {
            generatedText.append(pieceBuf.data(), static_cast<size_t>(pieceLen));
        }
        tokensGenerated += 1;

        if (step + 1 >= safeMaxTokens || nCur + 1 >= handle->n_ctx) {
            break;
        }

        llama_batch_ext_clear(batch);
        int32_t idx = llama_batch_ext_add_token(batch, 0, nextTok);
        if (idx < 0) break;
        llama_pos posVal = static_cast<llama_pos>(nCur);
        llama_batch_ext_set_pos(batch, idx, &posVal);
        llama_batch_ext_set_output_logits(batch, idx, true);
        int32_t rc = llama_process(handle->ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
        if (rc != 0) {
            LOGW("llama_process decode returned %d at step %d", rc, step);
            break;
        }
        nCur += 1;
    }

    auto genEnd = std::chrono::steady_clock::now();
    int64_t generateMs = std::chrono::duration_cast<std::chrono::milliseconds>(genEnd - genStart).count();
    double tokPerSec = generateMs > 0
            ? (static_cast<double>(tokensGenerated) * 1000.0 / static_cast<double>(generateMs))
            : 0.0;

    llama_sampler_free(smpl);
    llama_batch_ext_free(batch);

    std::ostringstream json;
    json << "{\"text\":\"" << jsonEscape(generatedText) << "\""
         << ",\"tokensGenerated\":" << tokensGenerated
         << ",\"tokensPerSecond\":" << tokPerSec
         << ",\"promptEvalTimeMs\":" << promptEvalMs
         << ",\"generateTimeMs\":" << generateMs
         << "}";
    return env->NewStringUTF(json.str().c_str());
#endif
}

JNIEXPORT jstring JNICALL
Java_com_voicebubble_openflow_core_speech_OpenFlowLlamaJni_nativeGetHandleBackend(
        JNIEnv * env,
        jobject /* thiz */,
        jlong jHandle
) {
#ifdef OPENFLOW_LLAMA_STUB_ONLY
    (void) jHandle;
    return env->NewStringUTF("stub");
#else
    auto * handle = reinterpret_cast<OpenFlowLlamaHandle *>(jHandle);
    if (handle == nullptr) return env->NewStringUTF("unloaded");
    return env->NewStringUTF(handle->backend_name.c_str());
#endif
}

JNIEXPORT void JNICALL
Java_com_voicebubble_openflow_core_speech_OpenFlowLlamaJni_nativeReleaseModel(
        JNIEnv * /* env */,
        jobject /* thiz */,
        jlong jHandle
) {
#ifndef OPENFLOW_LLAMA_STUB_ONLY
    auto * handle = reinterpret_cast<OpenFlowLlamaHandle *>(jHandle);
    if (handle == nullptr) return;
    {
        std::lock_guard<std::mutex> lock(handle->inference_mutex);
        if (handle->ctx != nullptr) {
            llama_free(handle->ctx);
            handle->ctx = nullptr;
        }
        if (handle->model != nullptr) {
            llama_model_free(handle->model);
            handle->model = nullptr;
        }
    }
    delete handle;
#else
    (void) jHandle;
#endif
}

JNIEXPORT jstring JNICALL
Java_com_voicebubble_openflow_core_speech_OpenFlowLlamaJni_nativeGetSystemInfo(
        JNIEnv * env,
        jobject /* thiz */
) {
#ifdef OPENFLOW_LLAMA_STUB_ONLY
    return env->NewStringUTF("stub");
#else
    const char * info = llama_print_system_info();
    return env->NewStringUTF(info != nullptr ? info : "");
#endif
}

} // extern "C"

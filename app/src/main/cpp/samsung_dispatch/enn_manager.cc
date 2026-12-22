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

#include "enn_manager.h"

#include <android/log.h>
#include <dlfcn.h>

#include <cctype>
#include <cstdlib>
#include <cstring>

#if defined(__ANDROID__)
#include <sys/system_properties.h>
#endif

namespace openflow::samsung {

namespace {

constexpr const char* kLogTag = "LiteRtSamsungDispatch";

constexpr const char* kCandidateEnnPaths[] = {
    "libenn_public_api_cpp.so",
    "/vendor/lib64/libenn_public_api_cpp.so",
    "/odm/lib64/libenn_public_api_cpp.so",
    "/system/vendor/lib64/libenn_public_api_cpp.so",
    "/system/lib64/libenn_public_api_cpp.so",
    "libenn_public_api_ndk.so",
    "/vendor/lib64/libenn_public_api_ndk.so",
    "/odm/lib64/libenn_public_api_ndk.so",
    "/system/vendor/lib64/libenn_public_api_ndk.so",
    "/system/lib64/libenn_public_api_ndk.so",
};

template <typename FnPtr>
bool LoadRequired(void* lib, const char* sym, FnPtr* out) {
    void* addr = dlsym(lib, sym);
    if (addr == nullptr) {
        __android_log_print(ANDROID_LOG_WARN, kLogTag, "Missing required ENN symbol %s: %s",
                            sym, dlerror());
        return false;
    }
    *out = reinterpret_cast<FnPtr>(addr);
    return true;
}

template <typename FnPtr>
void LoadOptional(void* lib, const char* sym, FnPtr* out) {
    void* addr = dlsym(lib, sym);
    *out = reinterpret_cast<FnPtr>(addr);
}

bool ShouldApplyPerfConfig() {
#if defined(__ANDROID__)
    char hw[256] = {};
    char soc[256] = {};
    __system_property_get("ro.hardware", hw);
    __system_property_get("ro.soc.model", soc);
    return hw[0] != '\0' || soc[0] != '\0';
#else
    return false;
#endif
}

int ExtractTrailingSocDigits(const char* value) {
    if (value == nullptr || value[0] == '\0') return 0;
    size_t len = std::strlen(value);
    size_t end = len;
    while (end > 0 && !std::isdigit(static_cast<unsigned char>(value[end - 1]))) {
        --end;
    }
    if (end == 0) return 0;
    size_t start = end;
    while (start > 0 && std::isdigit(static_cast<unsigned char>(value[start - 1]))) {
        --start;
    }
    if (end - start < 4) return 0;
    return std::atoi(value + start);
}

int DetectSamsungSocNumber() {
#if defined(__ANDROID__)
    char hw[256] = {};
    char soc[256] = {};
    __system_property_get("ro.soc.model", soc);
    __system_property_get("ro.hardware", hw);
    int parsed = ExtractTrailingSocDigits(soc);
    if (parsed > 0) return parsed;
    return ExtractTrailingSocDigits(hw);
#else
    return 0;
#endif
}

}  // namespace

std::unique_ptr<EnnManager> EnnManager::Create() {
    auto mgr = std::unique_ptr<EnnManager>(new EnnManager());
    if (!mgr->Load()) {
        return nullptr;
    }
    return mgr;
}

EnnManager::~EnnManager() {
    if (!deinitialized && api_.EnnDeinitialize != nullptr) {
        deinitialized = true;
        api_.EnnDeinitialize();
    }
    if (handle_ != nullptr) {
        dlclose(handle_);
        handle_ = nullptr;
    }
}

bool EnnManager::Load() {
    for (const char* path : kCandidateEnnPaths) {
        void* candidate = dlopen(path, RTLD_NOW | RTLD_LOCAL);
        if (candidate == nullptr) {
            continue;
        }
        EnnPublicApi candidate_api{};
        if (!LoadRequired(candidate, "EnnInitialize", &candidate_api.EnnInitialize) ||
            !LoadRequired(candidate, "EnnCreateBufferFromFdWithOffset", &candidate_api.EnnCreateBufferFromFdWithOffset) ||
            !LoadRequired(candidate, "EnnCreateBufferCache", &candidate_api.EnnCreateBufferCache) ||
            !LoadRequired(candidate, "EnnBufferCommit", &candidate_api.EnnBufferCommit) ||
            !LoadRequired(candidate, "EnnGetBuffersInfo", &candidate_api.EnnGetBuffersInfo) ||
            !LoadRequired(candidate, "EnnSetBufferByIndex", &candidate_api.EnnSetBufferByIndex) ||
            !LoadRequired(candidate, "EnnReleaseBuffer", &candidate_api.EnnReleaseBuffer) ||
            !LoadRequired(candidate, "EnnExecuteModel", &candidate_api.EnnExecuteModel) ||
            !LoadRequired(candidate, "EnnBufferUncommit", &candidate_api.EnnBufferUncommit) ||
            !LoadRequired(candidate, "EnnUnsetBuffers", &candidate_api.EnnUnsetBuffers) ||
            !LoadRequired(candidate, "EnnCloseModel", &candidate_api.EnnCloseModel) ||
            !LoadRequired(candidate, "EnnDeinitialize", &candidate_api.EnnDeinitialize)) {
            __android_log_print(ANDROID_LOG_WARN, kLogTag,
                                "Skipping ENN candidate %s: missing required symbols", path);
            dlclose(candidate);
            continue;
        }

        LoadOptional(candidate, "EnnOpenModelFromMemory", &candidate_api.EnnOpenModelFromMemory);
        LoadOptional(candidate, "EnnOpenModelFromMemoryWithWeight", &candidate_api.EnnOpenModelFromMemoryWithWeight);
        LoadOptional(candidate, "EnnOpenModelFromFdWithWeight", &candidate_api.EnnOpenModelFromFdWithWeight);
        LoadOptional(candidate, "EnnOpenModelWithFileOpenFdWeight", &candidate_api.EnnOpenModelWithFileOpenFdWeight);
        LoadOptional(candidate, "EnnOpenModelWithFileOpenFd", &candidate_api.EnnOpenModelWithFileOpenFd);
        LoadOptional(candidate, "EnnAllocateAllBuffers", &candidate_api.EnnAllocateAllBuffers);
        LoadOptional(candidate, "EnnSetPreferencePerfMode", &candidate_api.EnnSetPreferencePerfMode);
        LoadOptional(candidate, "EnnSetPreferencePerfConfigId", &candidate_api.EnnSetPreferencePerfConfigId);

        if (candidate_api.EnnOpenModelFromMemory == nullptr &&
            candidate_api.EnnOpenModelWithFileOpenFd == nullptr) {
            __android_log_print(ANDROID_LOG_WARN, kLogTag,
                                "Skipping ENN candidate %s: no model loader symbol found", path);
            dlclose(candidate);
            continue;
        }

        if (candidate_api.EnnInitialize() != ENN_RET_SUCCESS) {
            __android_log_print(ANDROID_LOG_WARN, kLogTag,
                                "Skipping ENN candidate %s: EnnInitialize() failed", path);
            dlclose(candidate);
            continue;
        }

        handle_ = candidate;
        api_ = candidate_api;
        deinitialized = false;
        __android_log_print(ANDROID_LOG_INFO, kLogTag, "Loaded Samsung ENN runtime from %s", path);
        return true;
    }

    __android_log_print(ANDROID_LOG_WARN, kLogTag,
                        "Samsung ENN runtime (libenn_public_api_cpp.so / _ndk.so) unavailable: %s",
                        dlerror());
    return false;
}

void EnnManager::ConfigurePerformanceMode() {
    if (!ShouldApplyPerfConfig()) return;
    int soc_num = DetectSamsungSocNumber();
    if (soc_num > 0) {
        __android_log_print(ANDROID_LOG_INFO, kLogTag,
                            "Configuring ENN performance mode for Samsung SoC %d", soc_num);
    }
    if (api_.EnnSetPreferencePerfMode != nullptr) {
        api_.EnnSetPreferencePerfMode(static_cast<uint32_t>(ENN_PREF_MODE_PERFORMANCE));
    }
}

}  // namespace openflow::samsung

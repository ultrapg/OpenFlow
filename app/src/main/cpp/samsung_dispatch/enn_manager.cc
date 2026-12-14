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
        handle_ = dlopen(path, RTLD_NOW | RTLD_LOCAL);
        if (handle_ != nullptr) {
            __android_log_print(ANDROID_LOG_INFO, kLogTag, "Loaded Samsung ENN runtime from %s", path);
            break;
        }
    }
    if (handle_ == nullptr) {
        __android_log_print(ANDROID_LOG_WARN, kLogTag,
                            "Samsung ENN runtime (libenn_public_api_cpp.so) unavailable: %s",
                            dlerror());
        return false;
    }

    if (!LoadRequired(handle_, "EnnInitialize", &api_.EnnInitialize) ||
        !LoadRequired(handle_, "EnnCreateBufferFromFdWithOffset", &api_.EnnCreateBufferFromFdWithOffset) ||
        !LoadRequired(handle_, "EnnCreateBufferCache", &api_.EnnCreateBufferCache) ||
        !LoadRequired(handle_, "EnnBufferCommit", &api_.EnnBufferCommit) ||
        !LoadRequired(handle_, "EnnGetBuffersInfo", &api_.EnnGetBuffersInfo) ||
        !LoadRequired(handle_, "EnnSetBufferByIndex", &api_.EnnSetBufferByIndex) ||
        !LoadRequired(handle_, "EnnReleaseBuffer", &api_.EnnReleaseBuffer) ||
        !LoadRequired(handle_, "EnnExecuteModel", &api_.EnnExecuteModel) ||
        !LoadRequired(handle_, "EnnBufferUncommit", &api_.EnnBufferUncommit) ||
        !LoadRequired(handle_, "EnnUnsetBuffers", &api_.EnnUnsetBuffers) ||
        !LoadRequired(handle_, "EnnCloseModel", &api_.EnnCloseModel) ||
        !LoadRequired(handle_, "EnnDeinitialize", &api_.EnnDeinitialize)) {
        return false;
    }

    LoadOptional(handle_, "EnnOpenModelFromMemory", &api_.EnnOpenModelFromMemory);
    LoadOptional(handle_, "EnnOpenModelFromMemoryWithWeight", &api_.EnnOpenModelFromMemoryWithWeight);
    LoadOptional(handle_, "EnnOpenModelFromFdWithWeight", &api_.EnnOpenModelFromFdWithWeight);
    LoadOptional(handle_, "EnnOpenModelWithFileOpenFdWeight", &api_.EnnOpenModelWithFileOpenFdWeight);
    LoadOptional(handle_, "EnnOpenModelWithFileOpenFd", &api_.EnnOpenModelWithFileOpenFd);
    LoadOptional(handle_, "EnnAllocateAllBuffers", &api_.EnnAllocateAllBuffers);
    LoadOptional(handle_, "EnnSetPreferencePerfMode", &api_.EnnSetPreferencePerfMode);
    LoadOptional(handle_, "EnnSetPreferencePerfConfigId", &api_.EnnSetPreferencePerfConfigId);

    if (api_.EnnOpenModelFromMemory == nullptr && api_.EnnOpenModelWithFileOpenFd == nullptr) {
        __android_log_print(ANDROID_LOG_WARN, kLogTag, "No ENN model loader symbol found");
        return false;
    }

    if (api_.EnnInitialize() != ENN_RET_SUCCESS) {
        __android_log_print(ANDROID_LOG_WARN, kLogTag, "EnnInitialize() failed");
        return false;
    }
    deinitialized = false;
    return true;
}

void EnnManager::ConfigurePerformanceMode() {
    if (!ShouldApplyPerfConfig()) return;
    if (api_.EnnSetPreferencePerfMode != nullptr) {
        api_.EnnSetPreferencePerfMode(static_cast<uint32_t>(ENN_PREF_MODE_PERFORMANCE));
    }
}

}  // namespace openflow::samsung

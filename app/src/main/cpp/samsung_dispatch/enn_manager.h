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

#ifndef OPENFLOW_SAMSUNG_ENN_MANAGER_H_
#define OPENFLOW_SAMSUNG_ENN_MANAGER_H_

#include <cstdint>
#include <memory>

namespace openflow::samsung {

typedef uint64_t EnnModelId;

typedef enum EnnReturn {
    ENN_RET_SUCCESS = 0,
    ENN_RET_FAILED = 1,
    ENN_RET_NOT_SUPPORTED = 0xFF,
} EnnReturn;

typedef enum EnnBufDir {
    ENN_DIR_IN = 0,
    ENN_DIR_OUT = 1,
    ENN_DIR_EXT = 2,
    ENN_DIR_NONE = 3,
} EnnBufDir;

typedef struct EnnBuffer {
    void* va;
    uint32_t size;
    uint32_t offset;
} EnnBuffer;

typedef EnnBuffer* EnnBufferPtr;

typedef struct NumberOfBuffersInfo {
    uint32_t n_in_buf;
    uint32_t n_out_buf;
} NumberOfBuffersInfo;

typedef enum PerfModePreference {
    ENN_PREF_MODE_LOW_POWER = 0,
    ENN_PREF_MODE_BALANCED = 4,
    ENN_PREF_MODE_CUSTOM = 5,
    ENN_PREF_MODE_PERFORMANCE = 7,
} PerfModePreference;

struct EnnPublicApi {
    EnnReturn (*EnnInitialize)(void) = nullptr;
    EnnReturn (*EnnOpenModelFromMemory)(const char* va, uint32_t size, EnnModelId* model_id) = nullptr;
    EnnReturn (*EnnOpenModelFromMemoryWithWeight)(const char* va, uint32_t size, EnnBufferPtr* weights,
                                                  uint32_t n_weights, EnnModelId* model_id) = nullptr;
    EnnReturn (*EnnOpenModelFromFdWithWeight)(uint32_t fd, uint32_t size, uint32_t offset,
                                              EnnBufferPtr* weights, uint32_t n_weights,
                                              EnnModelId* model_id) = nullptr;
    EnnReturn (*EnnOpenModelWithFileOpenFdWeight)(int fd, uint32_t size, uint32_t offset,
                                                  EnnBufferPtr* weights, uint32_t n_weights,
                                                  EnnModelId* model_id) = nullptr;
    EnnReturn (*EnnOpenModelWithFileOpenFd)(int fd, uint32_t size, uint32_t offset,
                                            EnnModelId* model_id) = nullptr;
    EnnReturn (*EnnCreateBufferFromFdWithOffset)(uint32_t fd, uint32_t size, uint32_t offset,
                                                 EnnBufferPtr* out) = nullptr;
    EnnReturn (*EnnSetPreferencePerfMode)(uint32_t val) = nullptr;
    EnnReturn (*EnnSetPreferencePerfConfigId)(uint32_t val) = nullptr;
    EnnReturn (*EnnCreateBufferCache)(uint32_t req_size, EnnBufferPtr* out) = nullptr;
    EnnReturn (*EnnAllocateAllBuffers)(EnnModelId model_id, EnnBufferPtr** out_buffers,
                                       NumberOfBuffersInfo* out_buffers_info) = nullptr;
    EnnReturn (*EnnBufferCommit)(EnnModelId model_id) = nullptr;
    EnnReturn (*EnnGetBuffersInfo)(EnnModelId model_id, NumberOfBuffersInfo* buffers_info) = nullptr;
    EnnReturn (*EnnSetBufferByIndex)(EnnModelId model_id, EnnBufDir direction, uint32_t index,
                                     EnnBufferPtr buf) = nullptr;
    EnnReturn (*EnnReleaseBuffer)(EnnBufferPtr buffer) = nullptr;
    EnnReturn (*EnnExecuteModel)(EnnModelId model_id) = nullptr;
    EnnReturn (*EnnBufferUncommit)(EnnModelId model_id) = nullptr;
    EnnReturn (*EnnUnsetBuffers)(EnnModelId model_id) = nullptr;
    EnnReturn (*EnnCloseModel)(EnnModelId model_id) = nullptr;
    EnnReturn (*EnnDeinitialize)(void) = nullptr;
};

class EnnManager {
public:
    static std::unique_ptr<EnnManager> Create();

    ~EnnManager();

    EnnManager(const EnnManager&) = delete;
    EnnManager& operator=(const EnnManager&) = delete;

    const EnnPublicApi& Api() const { return api_; }
    void ConfigurePerformanceMode();

    bool deinitialized = false;

private:
    EnnManager() = default;
    bool Load();

    void* handle_ = nullptr;
    EnnPublicApi api_;
};

}  // namespace openflow::samsung

#endif  // OPENFLOW_SAMSUNG_ENN_MANAGER_H_

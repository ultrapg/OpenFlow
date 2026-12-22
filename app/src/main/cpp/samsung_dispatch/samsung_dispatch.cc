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

#include <android/log.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cstdio>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "enn_manager.h"
#include "litert_samsung_abi.h"
#include "samsung_header_parser.h"

namespace {

constexpr const char* kLogTag = "LiteRtSamsungDispatch";
std::unique_ptr<openflow::samsung::EnnManager> g_enn_manager;
std::mutex g_init_mutex;
char g_build_id[256] = "Samsung Exynos AI LiteCore ENN Dispatch 1.0 (LiteRT v2.4.2 ABI)";

class WeightBinaryManager {
public:
    static WeightBinaryManager& Get(openflow::samsung::EnnManager* mgr) {
        static WeightBinaryManager instance(mgr);
        return instance;
    }

    ~WeightBinaryManager() {
        ClearAll();
    }

    openflow::samsung::EnnBufferPtr AcquireFd(
        const std::string& signature, int fd, int64_t offset, size_t size) {
        std::lock_guard<std::mutex> lock(mutex_);
        for (auto& entry : entries_) {
            if (entry.signature == signature) {
                entry.ref_count++;
                return entry.buffer;
            }
        }
        openflow::samsung::EnnBufferPtr buffer = nullptr;
        if (enn_manager_->Api().EnnCreateBufferCache(static_cast<uint32_t>(size), &buffer) !=
                openflow::samsung::ENN_RET_SUCCESS ||
            buffer == nullptr) {
            return nullptr;
        }
        ssize_t n = pread(fd, buffer->va, size, static_cast<off_t>(offset));
        if (n != static_cast<ssize_t>(size)) {
            enn_manager_->Api().EnnReleaseBuffer(buffer);
            return nullptr;
        }
        entries_.push_back({signature, buffer, 1});
        return buffer;
    }

    openflow::samsung::EnnBufferPtr AcquireMemory(
        const std::string& signature, const void* addr, size_t size) {
        if (addr == nullptr) return nullptr;
        std::lock_guard<std::mutex> lock(mutex_);
        for (auto& entry : entries_) {
            if (entry.signature == signature) {
                entry.ref_count++;
                return entry.buffer;
            }
        }
        openflow::samsung::EnnBufferPtr buffer = nullptr;
        if (enn_manager_->Api().EnnCreateBufferCache(static_cast<uint32_t>(size), &buffer) !=
                openflow::samsung::ENN_RET_SUCCESS ||
            buffer == nullptr) {
            return nullptr;
        }
        std::memcpy(buffer->va, addr, size);
        entries_.push_back({signature, buffer, 1});
        return buffer;
    }

    void Release(const std::string& signature) {
        std::lock_guard<std::mutex> lock(mutex_);
        for (auto it = entries_.begin(); it != entries_.end(); ++it) {
            if (it->signature == signature) {
                it->ref_count--;
                if (it->ref_count <= 0) {
                    if (it->buffer != nullptr) {
                        enn_manager_->Api().EnnReleaseBuffer(it->buffer);
                    }
                    entries_.erase(it);
                }
                return;
            }
        }
    }

    void ClearAll() {
        std::lock_guard<std::mutex> lock(mutex_);
        if (enn_manager_ == nullptr) return;
        for (auto& entry : entries_) {
            if (entry.buffer != nullptr) {
                enn_manager_->Api().EnnReleaseBuffer(entry.buffer);
            }
        }
        entries_.clear();
    }

private:
    explicit WeightBinaryManager(openflow::samsung::EnnManager* mgr) : enn_manager_(mgr) {}

    struct Entry {
        std::string signature;
        openflow::samsung::EnnBufferPtr buffer;
        int ref_count;
    };

    openflow::samsung::EnnManager* enn_manager_;
    std::mutex mutex_;
    std::vector<Entry> entries_;
};

bool ComputeRankedTensorBytes(const LiteRtRankedTensorType& tensor_type, size_t* out_bytes) {
    if (tensor_type.layout.rank > OPENFLOW_LITERT_TENSOR_MAX_RANK) {
        return false;
    }
    size_t num_elements = 1;
    for (unsigned int i = 0; i < tensor_type.layout.rank; ++i) {
        int32_t dim = tensor_type.layout.dimensions[i];
        if (dim < 0) {
            return false;
        }
        num_elements *= static_cast<size_t>(dim);
    }

    switch (tensor_type.element_type) {
        case kLiteRtElementTypeInt2:
            *out_bytes = (num_elements + 3) / 4;
            return true;
        case kLiteRtElementTypeInt4:
        case kLiteRtElementTypeUInt4:
            *out_bytes = (num_elements + 1) / 2;
            return true;
        case kLiteRtElementTypeBool:
        case kLiteRtElementTypeInt8:
        case kLiteRtElementTypeUInt8:
        case kLiteRtElementTypeFloat8E4M3FN:
        case kLiteRtElementTypeFloat8E5M2:
            *out_bytes = num_elements;
            return true;
        case kLiteRtElementTypeInt16:
        case kLiteRtElementTypeUInt16:
        case kLiteRtElementTypeFloat16:
        case kLiteRtElementTypeBFloat16:
            *out_bytes = num_elements * 2;
            return true;
        case kLiteRtElementTypeInt32:
        case kLiteRtElementTypeUInt32:
        case kLiteRtElementTypeFloat32:
            *out_bytes = num_elements * 4;
            return true;
        case kLiteRtElementTypeInt64:
        case kLiteRtElementTypeUInt64:
        case kLiteRtElementTypeFloat64:
        case kLiteRtElementTypeComplex64:
            *out_bytes = num_elements * 8;
            return true;
        case kLiteRtElementTypeComplex128:
            *out_bytes = num_elements * 16;
            return true;
        default:
            return false;
    }
}

struct ModelLoadInfo {
    bool has_valid_header = false;
    bool use_external_weights = false;
    int fd = -1;
    uint64_t model_memory_offset = 0;
    uint64_t model_file_offset = 0;
    size_t model_size = 0;
    struct SepWeight {
        std::string signature;
        int64_t start_memory_offset = 0;
        int64_t end_memory_offset = 0;
        int64_t start_file_offset = 0;
        int64_t end_file_offset = 0;
    };
    std::vector<SepWeight> separated_weights;
    std::vector<std::string> signatures;
};

ModelLoadInfo AnalyzeLoadStrategy(const LiteRtMemBuffer* buf) {
    ModelLoadInfo info;
    if (buf == nullptr) {
        return info;
    }
    info.fd = buf->fd;
    if (buf->base_addr == nullptr || buf->size < 12) {
        info.has_valid_header = false;
        info.model_memory_offset = buf->offset;
        info.model_file_offset = buf->alloc_base_file_offset + buf->offset;
        info.model_size = buf->size;
        return info;
    }
    const void* ptr = static_cast<const uint8_t*>(buf->base_addr) + buf->offset;
    auto parsed = openflow::samsung::ParseLiteRtSamsungHeader(ptr, buf->size);
    if (!parsed.has_valid_header || !parsed.dispatch_binary_buf.present) {
        info.has_valid_header = false;
        info.model_memory_offset = buf->offset;
        info.model_file_offset = buf->alloc_base_file_offset + buf->offset;
        info.model_size = buf->size;
        return info;
    }

    info.has_valid_header = true;
    info.use_external_weights = parsed.use_external_weights;
    for (const auto& sw : parsed.separated_weights) {
        ModelLoadInfo::SepWeight item;
        item.signature = sw.signature;
        item.start_memory_offset = sw.buf.start_offset + static_cast<int64_t>(buf->offset);
        item.end_memory_offset = sw.buf.end_offset + static_cast<int64_t>(buf->offset);
        item.start_file_offset =
            sw.buf.start_offset + static_cast<int64_t>(buf->offset + buf->alloc_base_file_offset);
        item.end_file_offset =
            sw.buf.end_offset + static_cast<int64_t>(buf->offset + buf->alloc_base_file_offset);
        info.separated_weights.push_back(std::move(item));
    }

    info.model_memory_offset =
        static_cast<uint64_t>(parsed.dispatch_binary_buf.start_offset) + buf->offset;
    info.model_file_offset =
        static_cast<uint64_t>(parsed.dispatch_binary_buf.start_offset) +
        buf->offset + buf->alloc_base_file_offset;
    info.model_size = static_cast<size_t>(
        parsed.dispatch_binary_buf.end_offset - parsed.dispatch_binary_buf.start_offset);
    if (info.use_external_weights) {
        info.signatures = std::move(parsed.external_weights);
    }
    return info;
}

}  // namespace

struct LiteRtDispatchDeviceContextT {
    const LiteRtRuntimeContext* runtime_context;
    openflow::samsung::EnnManager* enn_manager;
    std::mutex mutex;
    std::vector<openflow::samsung::EnnBufferPtr> buffers;

    LiteRtDispatchDeviceContextT(const LiteRtRuntimeContext* rt,
                                 openflow::samsung::EnnManager* mgr)
        : runtime_context(rt), enn_manager(mgr) {}

    LiteRtStatus RegisterTensorBuffer(LiteRtTensorBuffer tensor_buffer,
                                      LiteRtTensorBufferHandle* out_handle) {
        LiteRtTensorBufferType buf_type = kLiteRtTensorBufferTypeUnknown;
        LiteRtStatus st = runtime_context->get_tensor_buffer_type(tensor_buffer, &buf_type);
        if (st != kLiteRtStatusOk) return st;
        if (buf_type != kLiteRtTensorBufferTypeDmaBuf) {
            return kLiteRtStatusErrorUnsupported;
        }

        size_t size = 0;
        st = runtime_context->get_tensor_buffer_size(tensor_buffer, &size);
        if (st != kLiteRtStatusOk) return st;

        size_t offset = 0;
        st = runtime_context->get_tensor_buffer_offset(tensor_buffer, &offset);
        if (st != kLiteRtStatusOk) return st;

        LiteRtRankedTensorType tensor_type{};
        st = runtime_context->get_tensor_buffer_tensor_type(tensor_buffer, &tensor_type);
        if (st != kLiteRtStatusOk) return st;
        if (tensor_type.layout.has_strides) {
            return kLiteRtStatusErrorRuntimeFailure;
        }

        void* dmabuf_addr = nullptr;
        int fd = -1;
        st = runtime_context->get_tensor_buffer_dma_buf_buffer(tensor_buffer, &dmabuf_addr, &fd);
        if (st != kLiteRtStatusOk || fd < 0) {
            return st != kLiteRtStatusOk ? st : kLiteRtStatusErrorRuntimeFailure;
        }

        openflow::samsung::EnnBufferPtr enn_buf = nullptr;
        if (enn_manager->Api().EnnCreateBufferFromFdWithOffset(
                static_cast<uint32_t>(fd), static_cast<uint32_t>(size),
                static_cast<uint32_t>(offset), &enn_buf) != openflow::samsung::ENN_RET_SUCCESS ||
            enn_buf == nullptr) {
            return kLiteRtStatusErrorRuntimeFailure;
        }

        std::lock_guard<std::mutex> lock(mutex);
        for (size_t i = 0; i < buffers.size(); ++i) {
            if (buffers[i] == nullptr) {
                buffers[i] = enn_buf;
                *out_handle = static_cast<LiteRtTensorBufferHandle>(i);
                return kLiteRtStatusOk;
            }
        }
        buffers.push_back(enn_buf);
        *out_handle = static_cast<LiteRtTensorBufferHandle>(buffers.size() - 1);
        return kLiteRtStatusOk;
    }

    LiteRtStatus UnregisterTensorBuffer(LiteRtTensorBufferHandle handle) {
        std::lock_guard<std::mutex> lock(mutex);
        if (handle >= buffers.size() || buffers[handle] == nullptr) {
            return kLiteRtStatusErrorInvalidArgument;
        }
        if (enn_manager->Api().EnnReleaseBuffer(buffers[handle]) !=
            openflow::samsung::ENN_RET_SUCCESS) {
            return kLiteRtStatusErrorRuntimeFailure;
        }
        buffers[handle] = nullptr;
        return kLiteRtStatusOk;
    }

    openflow::samsung::EnnBufferPtr Find(LiteRtTensorBufferHandle handle) {
        std::lock_guard<std::mutex> lock(mutex);
        if (handle >= buffers.size()) return nullptr;
        return buffers[handle];
    }
};

struct LiteRtDispatchInvocationContextT {
    openflow::samsung::EnnManager* enn_manager;
    LiteRtDispatchDeviceContextT* device_context;
    openflow::samsung::EnnModelId model_id;
    std::vector<openflow::samsung::EnnBufferPtr> inputs_buf;
    std::vector<openflow::samsung::EnnBufferPtr> outputs_buf;
    std::vector<std::string> weight_signatures;
    bool committed = false;
    std::atomic<int> attached_inputs{0};
    std::atomic<int> attached_outputs{0};

    LiteRtDispatchInvocationContextT(openflow::samsung::EnnManager* mgr,
                                     LiteRtDispatchDeviceContextT* dev,
                                     openflow::samsung::EnnModelId id,
                                     int n_in, int n_out)
        : enn_manager(mgr),
          device_context(dev),
          model_id(id),
          inputs_buf(static_cast<size_t>(n_in), nullptr),
          outputs_buf(static_cast<size_t>(n_out), nullptr) {}

    ~LiteRtDispatchInvocationContextT() {
        if (committed) {
            enn_manager->Api().EnnBufferUncommit(model_id);
            enn_manager->Api().EnnUnsetBuffers(model_id);
        }
        auto& weight_mgr = WeightBinaryManager::Get(enn_manager);
        for (const auto& sig : weight_signatures) {
            weight_mgr.Release(sig);
        }
        enn_manager->Api().EnnCloseModel(model_id);
    }

    bool AreAllBuffersAttached() const {
        return attached_inputs.load(std::memory_order_relaxed) ==
                   static_cast<int>(inputs_buf.size()) &&
               attached_outputs.load(std::memory_order_relaxed) ==
                   static_cast<int>(outputs_buf.size());
    }
};

namespace {

LiteRtStatus LiteRtSamsungInitialize(const LiteRtRuntimeContext* runtime_context,
                                     LiteRtEnvironment environment,
                                     LiteRtOptions options) {
    (void)runtime_context;
    (void)environment;
    (void)options;
    std::lock_guard<std::mutex> lock(g_init_mutex);
    if (g_enn_manager == nullptr) {
        g_enn_manager = openflow::samsung::EnnManager::Create();
        if (g_enn_manager == nullptr) {
            return kLiteRtStatusErrorDynamicLoading;
        }
        g_enn_manager->ConfigurePerformanceMode();
    }
    std::snprintf(g_build_id, sizeof(g_build_id),
                  "Samsung Exynos AI LiteCore Dispatch 1.0 (ENN)");
    return kLiteRtStatusOk;
}

LiteRtStatus LiteRtSamsungGetVendorId(const char** vendor_id) {
    if (vendor_id == nullptr) return kLiteRtStatusErrorInvalidArgument;
    *vendor_id = "Samsung";
    return kLiteRtStatusOk;
}

LiteRtStatus LiteRtSamsungGetBuildId(const char** build_id) {
    if (build_id == nullptr) return kLiteRtStatusErrorInvalidArgument;
    *build_id = g_build_id;
    return kLiteRtStatusOk;
}

LiteRtStatus LiteRtSamsungGetCapabilities(int* capabilities) {
    if (capabilities == nullptr) return kLiteRtStatusErrorInvalidArgument;
    *capabilities = kLiteRtDispatchCapabilitiesBasic;
    return kLiteRtStatusOk;
}

LiteRtStatus LiteRtSamsungDeviceContextCreate(
    const LiteRtRuntimeContext* runtime_context,
    LiteRtOptions options,
    LiteRtDispatchDeviceContext* device_context) {
    (void)options;
    if (runtime_context == nullptr || device_context == nullptr || g_enn_manager == nullptr) {
        return kLiteRtStatusErrorInvalidArgument;
    }
    *device_context = new LiteRtDispatchDeviceContextT(runtime_context, g_enn_manager.get());
    return kLiteRtStatusOk;
}

LiteRtStatus LiteRtSamsungDeviceContextDestroy(LiteRtDispatchDeviceContext device_context) {
    delete device_context;
    return kLiteRtStatusOk;
}

LiteRtStatus GetBufferRequirements(const LiteRtRuntimeContext* runtime_context,
                                   const LiteRtRankedTensorType& tensor_type,
                                   LiteRtTensorBufferRequirements* out_req) {
    if (runtime_context == nullptr || out_req == nullptr) {
        return kLiteRtStatusErrorInvalidArgument;
    }
    size_t buffer_size = 0;
    if (!ComputeRankedTensorBytes(tensor_type, &buffer_size)) {
        return kLiteRtStatusErrorInvalidArgument;
    }
    static constexpr LiteRtTensorBufferType kDmaBufType[1] = {kLiteRtTensorBufferTypeDmaBuf};
    return runtime_context->create_tensor_buffer_requirements(
        1, kDmaBufType, buffer_size, 0, nullptr, out_req);
}

LiteRtStatus LiteRtSamsungGetInputRequirements(
    LiteRtDispatchInvocationContext invocation_context,
    int input_index,
    const LiteRtRankedTensorType* tensor_type,
    LiteRtTensorBufferRequirements* tensor_buffer_requirements) {
    (void)input_index;
    if (invocation_context == nullptr || tensor_type == nullptr) {
        return kLiteRtStatusErrorInvalidArgument;
    }
    return GetBufferRequirements(invocation_context->device_context->runtime_context,
                                 *tensor_type, tensor_buffer_requirements);
}

LiteRtStatus LiteRtSamsungGetOutputRequirements(
    LiteRtDispatchInvocationContext invocation_context,
    int output_index,
    const LiteRtRankedTensorType* tensor_type,
    LiteRtTensorBufferRequirements* tensor_buffer_requirements) {
    (void)output_index;
    if (invocation_context == nullptr || tensor_type == nullptr) {
        return kLiteRtStatusErrorInvalidArgument;
    }
    return GetBufferRequirements(invocation_context->device_context->runtime_context,
                                 *tensor_type, tensor_buffer_requirements);
}

LiteRtStatus LiteRtSamsungRegisterTensorBuffer(
    LiteRtDispatchDeviceContext device_context,
    LiteRtTensorBuffer tensor_buffer,
    LiteRtTensorBufferHandle* tensor_buffer_handle) {
    if (device_context == nullptr || tensor_buffer == nullptr || tensor_buffer_handle == nullptr) {
        return kLiteRtStatusErrorInvalidArgument;
    }
    return device_context->RegisterTensorBuffer(tensor_buffer, tensor_buffer_handle);
}

LiteRtStatus LiteRtSamsungUnregisterTensorBuffer(
    LiteRtDispatchDeviceContext device_context,
    LiteRtTensorBufferHandle tensor_buffer_handle) {
    if (device_context == nullptr) return kLiteRtStatusErrorInvalidArgument;
    return device_context->UnregisterTensorBuffer(tensor_buffer_handle);
}

LiteRtStatus LiteRtSamsungInvocationContextCreate(
    const LiteRtRuntimeContext* runtime_context,
    LiteRtDispatchDeviceContext device_context,
    LiteRtDispatchExecutableType exec_type,
    const LiteRtMemBuffer* exec_bytecode_buffer,
    const char* function_name,
    int num_inputs,
    int num_outputs,
    LiteRtDispatchInvocationContext* invocation_context) {
    (void)runtime_context;
    (void)function_name;
    if (device_context == nullptr || exec_bytecode_buffer == nullptr ||
        invocation_context == nullptr || g_enn_manager == nullptr) {
        return kLiteRtStatusErrorInvalidArgument;
    }
    if (exec_type != kLiteRtDispatchExecutableTypeMlModel) {
        return kLiteRtStatusErrorUnsupported;
    }

    ModelLoadInfo load_info = AnalyzeLoadStrategy(exec_bytecode_buffer);
    openflow::samsung::EnnModelId model_id = 0;
    std::vector<std::string> signatures;

    if (load_info.has_valid_header && load_info.use_external_weights) {
        auto& weight_mgr = WeightBinaryManager::Get(g_enn_manager.get());
        std::vector<openflow::samsung::EnnBufferPtr> weight_buffers;
        weight_buffers.reserve(load_info.signatures.size());

        for (size_t i = 0; i < load_info.signatures.size(); ++i) {
            const auto& sig = load_info.signatures[i];
            int64_t offset = 0;
            size_t size = 0;
            if (i < load_info.separated_weights.size()) {
                if (load_info.fd >= 0) {
                    offset = load_info.separated_weights[i].start_file_offset;
                    size = static_cast<size_t>(
                        load_info.separated_weights[i].end_file_offset -
                        load_info.separated_weights[i].start_file_offset);
                } else {
                    offset = load_info.separated_weights[i].start_memory_offset;
                    size = static_cast<size_t>(
                        load_info.separated_weights[i].end_memory_offset -
                        load_info.separated_weights[i].start_memory_offset);
                }
            }
            openflow::samsung::EnnBufferPtr wb = nullptr;
            if (load_info.fd >= 0) {
                wb = weight_mgr.AcquireFd(sig, load_info.fd, offset, size);
            } else {
                const void* w_addr =
                    static_cast<const uint8_t*>(exec_bytecode_buffer->base_addr) + offset;
                wb = weight_mgr.AcquireMemory(sig, w_addr, size);
            }
            if (wb == nullptr) {
                for (const auto& s : signatures) weight_mgr.Release(s);
                return kLiteRtStatusErrorRuntimeFailure;
            }
            weight_buffers.push_back(wb);
            signatures.push_back(sig);
        }

        openflow::samsung::EnnReturn rc = openflow::samsung::ENN_RET_FAILED;
        if (load_info.fd >= 0 && g_enn_manager->Api().EnnOpenModelWithFileOpenFdWeight != nullptr) {
            rc = g_enn_manager->Api().EnnOpenModelWithFileOpenFdWeight(
                load_info.fd, static_cast<uint32_t>(load_info.model_size),
                static_cast<uint32_t>(load_info.model_file_offset),
                weight_buffers.data(), static_cast<uint32_t>(weight_buffers.size()), &model_id);
        }
        if (rc != openflow::samsung::ENN_RET_SUCCESS &&
            exec_bytecode_buffer->base_addr != nullptr &&
            g_enn_manager->Api().EnnOpenModelFromMemoryWithWeight != nullptr) {
            const void* m_addr = static_cast<const uint8_t*>(exec_bytecode_buffer->base_addr) +
                                 load_info.model_memory_offset;
            rc = g_enn_manager->Api().EnnOpenModelFromMemoryWithWeight(
                reinterpret_cast<const char*>(m_addr), static_cast<uint32_t>(load_info.model_size),
                weight_buffers.data(), static_cast<uint32_t>(weight_buffers.size()), &model_id);
        }
        if (rc != openflow::samsung::ENN_RET_SUCCESS) {
            for (const auto& s : signatures) weight_mgr.Release(s);
            return kLiteRtStatusErrorRuntimeFailure;
        }
    } else {
        openflow::samsung::EnnReturn rc = openflow::samsung::ENN_RET_FAILED;
        if (load_info.fd >= 0 && g_enn_manager->Api().EnnOpenModelWithFileOpenFd != nullptr) {
            rc = g_enn_manager->Api().EnnOpenModelWithFileOpenFd(
                load_info.fd, static_cast<uint32_t>(load_info.model_size),
                static_cast<uint32_t>(load_info.model_file_offset), &model_id);
        }
        if (rc != openflow::samsung::ENN_RET_SUCCESS &&
            exec_bytecode_buffer->base_addr != nullptr &&
            g_enn_manager->Api().EnnOpenModelFromMemory != nullptr) {
            const void* m_addr = static_cast<const uint8_t*>(exec_bytecode_buffer->base_addr) +
                                 load_info.model_memory_offset;
            rc = g_enn_manager->Api().EnnOpenModelFromMemory(
                reinterpret_cast<const char*>(m_addr), static_cast<uint32_t>(load_info.model_size),
                &model_id);
        }
        if (rc != openflow::samsung::ENN_RET_SUCCESS) {
            return kLiteRtStatusErrorRuntimeFailure;
        }
    }

    openflow::samsung::NumberOfBuffersInfo buf_info{};
    if (g_enn_manager->Api().EnnGetBuffersInfo(model_id, &buf_info) !=
            openflow::samsung::ENN_RET_SUCCESS ||
        static_cast<int>(buf_info.n_in_buf) != num_inputs ||
        static_cast<int>(buf_info.n_out_buf) != num_outputs) {
        __android_log_print(ANDROID_LOG_WARN, kLogTag,
                            "ENN buffer count mismatch: model=(%u,%u) expected=(%d,%d)",
                            buf_info.n_in_buf, buf_info.n_out_buf, num_inputs, num_outputs);
        auto& weight_mgr = WeightBinaryManager::Get(g_enn_manager.get());
        for (const auto& s : signatures) weight_mgr.Release(s);
        g_enn_manager->Api().EnnCloseModel(model_id);
        return kLiteRtStatusErrorRuntimeFailure;
    }

    auto* ctx = new LiteRtDispatchInvocationContextT(
        g_enn_manager.get(), device_context, model_id, num_inputs, num_outputs);
    ctx->weight_signatures = std::move(signatures);
    *invocation_context = ctx;
    return kLiteRtStatusOk;
}

LiteRtStatus LiteRtSamsungInvocationContextDestroy(
    LiteRtDispatchInvocationContext invocation_context) {
    delete invocation_context;
    return kLiteRtStatusOk;
}

LiteRtStatus LiteRtSamsungAttachInput(
    LiteRtDispatchInvocationContext invocation_context,
    int graph_input_index,
    LiteRtTensorBufferHandle tensor_buffer_handle) {
    if (invocation_context == nullptr || graph_input_index < 0 ||
        graph_input_index >= static_cast<int>(invocation_context->inputs_buf.size())) {
        return kLiteRtStatusErrorInvalidArgument;
    }
    if (invocation_context->inputs_buf[graph_input_index] != nullptr) {
        return kLiteRtStatusErrorInvalidArgument;
    }
    if (invocation_context->committed) {
        if (invocation_context->enn_manager->Api().EnnBufferUncommit(invocation_context->model_id) !=
            openflow::samsung::ENN_RET_SUCCESS) {
            return kLiteRtStatusErrorRuntimeFailure;
        }
        invocation_context->committed = false;
    }
    auto buf = invocation_context->device_context->Find(tensor_buffer_handle);
    if (buf == nullptr) return kLiteRtStatusErrorInvalidArgument;
    invocation_context->inputs_buf[graph_input_index] = buf;
    if (invocation_context->enn_manager->Api().EnnSetBufferByIndex(
            invocation_context->model_id, openflow::samsung::ENN_DIR_IN,
            static_cast<uint32_t>(graph_input_index), buf) != openflow::samsung::ENN_RET_SUCCESS) {
        return kLiteRtStatusErrorRuntimeFailure;
    }
    invocation_context->attached_inputs.fetch_add(1, std::memory_order_relaxed);
    if (invocation_context->AreAllBuffersAttached()) {
        if (invocation_context->enn_manager->Api().EnnBufferCommit(invocation_context->model_id) !=
            openflow::samsung::ENN_RET_SUCCESS) {
            return kLiteRtStatusErrorRuntimeFailure;
        }
        invocation_context->committed = true;
    }
    return kLiteRtStatusOk;
}

LiteRtStatus LiteRtSamsungAttachOutput(
    LiteRtDispatchInvocationContext invocation_context,
    int graph_output_index,
    LiteRtTensorBufferHandle tensor_buffer_handle) {
    if (invocation_context == nullptr || graph_output_index < 0 ||
        graph_output_index >= static_cast<int>(invocation_context->outputs_buf.size())) {
        return kLiteRtStatusErrorInvalidArgument;
    }
    if (invocation_context->outputs_buf[graph_output_index] != nullptr) {
        return kLiteRtStatusErrorInvalidArgument;
    }
    if (invocation_context->committed) {
        if (invocation_context->enn_manager->Api().EnnBufferUncommit(invocation_context->model_id) !=
            openflow::samsung::ENN_RET_SUCCESS) {
            return kLiteRtStatusErrorRuntimeFailure;
        }
        invocation_context->committed = false;
    }
    auto buf = invocation_context->device_context->Find(tensor_buffer_handle);
    if (buf == nullptr) return kLiteRtStatusErrorInvalidArgument;
    invocation_context->outputs_buf[graph_output_index] = buf;
    if (invocation_context->enn_manager->Api().EnnSetBufferByIndex(
            invocation_context->model_id, openflow::samsung::ENN_DIR_OUT,
            static_cast<uint32_t>(graph_output_index), buf) != openflow::samsung::ENN_RET_SUCCESS) {
        return kLiteRtStatusErrorRuntimeFailure;
    }
    invocation_context->attached_outputs.fetch_add(1, std::memory_order_relaxed);
    if (invocation_context->AreAllBuffersAttached()) {
        if (invocation_context->enn_manager->Api().EnnBufferCommit(invocation_context->model_id) !=
            openflow::samsung::ENN_RET_SUCCESS) {
            return kLiteRtStatusErrorRuntimeFailure;
        }
        invocation_context->committed = true;
    }
    return kLiteRtStatusOk;
}

LiteRtStatus LiteRtSamsungDetachInput(
    LiteRtDispatchInvocationContext invocation_context,
    int graph_input_index,
    LiteRtTensorBufferHandle tensor_buffer_handle) {
    (void)tensor_buffer_handle;
    if (invocation_context == nullptr || graph_input_index < 0 ||
        graph_input_index >= static_cast<int>(invocation_context->inputs_buf.size())) {
        return kLiteRtStatusErrorInvalidArgument;
    }
    if (invocation_context->committed) {
        if (invocation_context->enn_manager->Api().EnnBufferUncommit(invocation_context->model_id) !=
            openflow::samsung::ENN_RET_SUCCESS) {
            return kLiteRtStatusErrorRuntimeFailure;
        }
        invocation_context->committed = false;
    }
    invocation_context->inputs_buf[graph_input_index] = nullptr;
    invocation_context->attached_inputs.fetch_sub(1, std::memory_order_relaxed);
    return kLiteRtStatusOk;
}

LiteRtStatus LiteRtSamsungDetachOutput(
    LiteRtDispatchInvocationContext invocation_context,
    int graph_output_index,
    LiteRtTensorBufferHandle tensor_buffer_handle) {
    (void)tensor_buffer_handle;
    if (invocation_context == nullptr || graph_output_index < 0 ||
        graph_output_index >= static_cast<int>(invocation_context->outputs_buf.size())) {
        return kLiteRtStatusErrorInvalidArgument;
    }
    if (invocation_context->committed) {
        if (invocation_context->enn_manager->Api().EnnBufferUncommit(invocation_context->model_id) !=
            openflow::samsung::ENN_RET_SUCCESS) {
            return kLiteRtStatusErrorRuntimeFailure;
        }
        invocation_context->committed = false;
    }
    invocation_context->outputs_buf[graph_output_index] = nullptr;
    invocation_context->attached_outputs.fetch_sub(1, std::memory_order_relaxed);
    return kLiteRtStatusOk;
}

LiteRtStatus LiteRtSamsungInvoke(LiteRtDispatchInvocationContext invocation_context) {
    if (invocation_context == nullptr || !invocation_context->committed) {
        return kLiteRtStatusErrorRuntimeFailure;
    }
    if (invocation_context->enn_manager->Api().EnnExecuteModel(invocation_context->model_id) !=
        openflow::samsung::ENN_RET_SUCCESS) {
        return kLiteRtStatusErrorRuntimeFailure;
    }
    return kLiteRtStatusOk;
}

LiteRtStatus LiteRtSamsungCheckRuntimeCompatibility(
    LiteRtApiVersion api_version,
    LiteRtEnvironmentOptions env,
    LiteRtOptions options) {
    (void)api_version;
    (void)env;
    (void)options;
    return kLiteRtStatusOk;
}

const LiteRtDispatchInterface_V1 kSamsungDispatchInterface = {
    /*.abi_header=*/{
        .struct_size = sizeof(LiteRtDispatchInterface_V1),
        .major_version = 1,
        .minor_version = 0,
        .reserved = 0,
    },
    /*.initialize=*/LiteRtSamsungInitialize,
    /*.get_vendor_id=*/LiteRtSamsungGetVendorId,
    /*.get_build_id=*/LiteRtSamsungGetBuildId,
    /*.get_capabilities=*/LiteRtSamsungGetCapabilities,
    /*.device_context_create=*/LiteRtSamsungDeviceContextCreate,
    /*.device_context_destroy=*/LiteRtSamsungDeviceContextDestroy,
    /*.get_input_requirements=*/LiteRtSamsungGetInputRequirements,
    /*.get_output_requirements=*/LiteRtSamsungGetOutputRequirements,
    /*.register_tensor_buffer=*/LiteRtSamsungRegisterTensorBuffer,
    /*.unregister_tensor_buffer=*/LiteRtSamsungUnregisterTensorBuffer,
    /*.invocation_context_create=*/LiteRtSamsungInvocationContextCreate,
    /*.invocation_context_destroy=*/LiteRtSamsungInvocationContextDestroy,
    /*.invocation_context_set_scheduling_info=*/nullptr,
    /*.attach_input=*/LiteRtSamsungAttachInput,
    /*.attach_output=*/LiteRtSamsungAttachOutput,
    /*.detach_input=*/LiteRtSamsungDetachInput,
    /*.detach_output=*/LiteRtSamsungDetachOutput,
    /*.invoke=*/LiteRtSamsungInvoke,
    /*.start_metrics_collection=*/nullptr,
    /*.stop_metrics_collection=*/nullptr,
    /*.get_num_metrics=*/nullptr,
    /*.get_metric=*/nullptr,
    /*.destroy_metrics=*/nullptr,
    /*.check_runtime_compatibility=*/LiteRtSamsungCheckRuntimeCompatibility,
    /*.invocation_context_set_options=*/nullptr,
    /*.get_hooks=*/nullptr,
    /*.attach_edge_buffer=*/nullptr,
    /*.detach_edge_buffer=*/nullptr,
    /*.device_context_set_expected_functions=*/nullptr,
};

}  // namespace

extern "C" OPENFLOW_LITERT_CAPI_EXPORT LiteRtStatus LiteRtDispatchQueryInterface(
    LiteRtDispatchInterfaceId interface_id,
    LiteRtApiVersion litert_runtime_version,
    LiteRtInterface* out_interface) {
    if (out_interface == nullptr) {
        return kLiteRtStatusErrorInvalidArgument;
    }
    if (litert_runtime_version.major >= 1 && interface_id == kLiteRtInterfaceBasic) {
        *out_interface = &kSamsungDispatchInterface;
        return kLiteRtStatusOk;
    }
    return kLiteRtStatusErrorUnsupported;
}

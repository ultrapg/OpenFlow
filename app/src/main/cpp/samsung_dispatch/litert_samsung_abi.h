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

#ifndef OPENFLOW_LITERT_SAMSUNG_ABI_H_
#define OPENFLOW_LITERT_SAMSUNG_ABI_H_

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#if defined(__linux__) || defined(__ANDROID__)
#define OPENFLOW_LITERT_CAPI_EXPORT __attribute__((visibility("default")))
#else
#define OPENFLOW_LITERT_CAPI_EXPORT
#endif

#define OPENFLOW_LITERT_TENSOR_MAX_RANK 8

typedef const void* LiteRtInterface;
typedef struct LiteRtAcceleratorT* LiteRtAccelerator;
typedef struct LiteRtDelegateWrapperT* LiteRtDelegateWrapper;
typedef struct LiteRtCompiledModelT* LiteRtCompiledModel;
typedef struct LiteRtEnvironmentT* LiteRtEnvironment;
typedef struct LiteRtEnvironmentOptionsT* LiteRtEnvironmentOptions;
typedef struct LiteRtEventT* LiteRtEvent;
typedef struct LiteRtMetricsT* LiteRtMetrics;
typedef struct LiteRtOpaqueOptionsT* LiteRtOpaqueOptions;
typedef struct LiteRtOptionsT* LiteRtOptions;
typedef struct LiteRtTensorBufferT* LiteRtTensorBuffer;
typedef struct LiteRtTensorBufferRequirementsT* LiteRtTensorBufferRequirements;
typedef struct LiteRtExternalLiteRtBufferContextT* LiteRtExternalLiteRtBufferContext;

typedef struct TfLiteTensor TfLiteTensor;
typedef struct TfLiteOpaqueDelegate TfLiteOpaqueDelegate;
typedef struct AHardwareBuffer AHardwareBuffer;

typedef struct LiteRtDispatchDeviceContextT* LiteRtDispatchDeviceContext;
typedef struct LiteRtDispatchInvocationContextT* LiteRtDispatchInvocationContext;
typedef struct LiteRtDispatchMetricsT* LiteRtDispatchMetrics;
typedef struct LiteRtDispatchGraphT* LiteRtDispatchGraph;
typedef void* LiteRtDispatchExecutableHandle;
typedef void* LiteRtCustomEvent;
typedef void* HwMemoryHandle;
typedef uint32_t LiteRtGLenum;
typedef uint32_t LiteRtGLuint;
typedef void* LiteRtClMem;
typedef void* LiteRtClEvent;
typedef struct LiteRtSchedulingInfo LiteRtSchedulingInfo;
typedef uint64_t LiteRtTensorBufferHandle;
typedef uint32_t LiteRtDispatchEdgeId;
typedef uint32_t LiteRtHwAcceleratorSet;
typedef int LiteRtMetric;

typedef struct LiteRtAbiHeader {
    uint16_t struct_size;
    uint16_t major_version;
    uint16_t minor_version;
    uint16_t reserved;
} LiteRtAbiHeader;

static_assert(sizeof(LiteRtAbiHeader) == 8, "LiteRtAbiHeader size mismatch");

typedef struct LiteRtApiVersion {
    int major;
    int minor;
    int patch;
} LiteRtApiVersion;

typedef enum LiteRtStatus {
    kLiteRtStatusOk = 0,
    kLiteRtStatusErrorInvalidArgument = 1,
    kLiteRtStatusErrorMemoryAllocationFailure = 2,
    kLiteRtStatusErrorRuntimeFailure = 3,
    kLiteRtStatusErrorMissingInputTensor = 4,
    kLiteRtStatusErrorUnsupported = 5,
    kLiteRtStatusErrorNotFound = 6,
    kLiteRtStatusErrorTimeoutExpired = 7,
    kLiteRtStatusErrorWrongVersion = 8,
    kLiteRtStatusErrorUnknown = 9,
    kLiteRtStatusErrorAlreadyExists = 10,
    kLiteRtStatusErrorFailedPrecondition = 11,
    kLiteRtStatusCancelled = 100,
    kLiteRtStatusErrorFileIO = 500,
    kLiteRtStatusErrorInvalidFlatbuffer = 501,
    kLiteRtStatusErrorDynamicLoading = 502,
    kLiteRtStatusErrorSerialization = 503,
    kLiteRtStatusErrorCompilation = 504,
} LiteRtStatus;

typedef enum LiteRtAnyType {
    kLiteRtAnyTypeNone = 0,
    kLiteRtAnyTypeBool = 1,
    kLiteRtAnyTypeInt = 2,
    kLiteRtAnyTypeReal = 3,
    kLiteRtAnyTypeString = 8,
    kLiteRtAnyTypeVoidPtr = 9,
} LiteRtAnyType;

typedef struct LiteRtAny {
    LiteRtAnyType type;
    union {
        bool bool_value;
        int64_t int_value;
        double real_value;
        const char* str_value;
        const void* ptr_value;
    };
} LiteRtAny;

#if defined(__SIZEOF_POINTER__) && __SIZEOF_POINTER__ == 8
static_assert(sizeof(LiteRtAny) == 16, "LiteRtAny size mismatch");
#endif

typedef enum LiteRtEnvOptionTag {
    kLiteRtEnvOptionTagCompilerPluginLibraryDir = 0,
    kLiteRtEnvOptionTagDispatchLibraryDir = 1,
    kLiteRtEnvOptionTagCompilerCacheDir = 18,
    kLiteRtEnvOptionTagMinLoggerSeverity = 25,
    kLiteRtEnvOptionTagNull = 255,
} LiteRtEnvOptionTag;

typedef struct LiteRtEnvOption {
    LiteRtEnvOptionTag tag;
    LiteRtAny value;
} LiteRtEnvOption;

typedef enum LiteRtTensorBufferType {
    kLiteRtTensorBufferTypeUnknown = 0,
    kLiteRtTensorBufferTypeHostMemory = 1,
    kLiteRtTensorBufferTypeAhwb = 2,
    kLiteRtTensorBufferTypeIon = 3,
    kLiteRtTensorBufferTypeDmaBuf = 4,
    kLiteRtTensorBufferTypeFastRpc = 5,
    kLiteRtTensorBufferTypeGlBuffer = 6,
    kLiteRtTensorBufferTypeGlTexture = 7,
} LiteRtTensorBufferType;

typedef enum LiteRtTensorBufferLockMode {
    kLiteRtTensorBufferLockModeRead = 0,
    kLiteRtTensorBufferLockModeWrite = 1,
    kLiteRtTensorBufferLockModeReadWrite = 2,
} LiteRtTensorBufferLockMode;

typedef int LiteRtEventType;

typedef enum LiteRtElementType {
    kLiteRtElementTypeNone = 0,
    kLiteRtElementTypeBool = 6,
    kLiteRtElementTypeInt2 = 20,
    kLiteRtElementTypeInt4 = 18,
    kLiteRtElementTypeInt8 = 9,
    kLiteRtElementTypeInt16 = 7,
    kLiteRtElementTypeInt32 = 2,
    kLiteRtElementTypeInt64 = 4,
    kLiteRtElementTypeUInt4 = 21,
    kLiteRtElementTypeUInt8 = 3,
    kLiteRtElementTypeUInt16 = 17,
    kLiteRtElementTypeUInt32 = 16,
    kLiteRtElementTypeUInt64 = 13,
    kLiteRtElementTypeFloat8E4M3FN = 22,
    kLiteRtElementTypeFloat8E5M2 = 23,
    kLiteRtElementTypeFloat16 = 10,
    kLiteRtElementTypeBFloat16 = 19,
    kLiteRtElementTypeFloat32 = 1,
    kLiteRtElementTypeFloat64 = 11,
    kLiteRtElementTypeComplex64 = 8,
    kLiteRtElementTypeComplex128 = 12,
    kLiteRtElementTypeTfResource = 14,
    kLiteRtElementTypeTfString = 5,
    kLiteRtElementTypeTfVariant = 15,
} LiteRtElementType;

typedef struct LiteRtLayout {
    unsigned int rank : 7;
    unsigned int has_strides : 1;
    int32_t dimensions[OPENFLOW_LITERT_TENSOR_MAX_RANK];
    uint32_t strides[OPENFLOW_LITERT_TENSOR_MAX_RANK];
} LiteRtLayout;

#if defined(__SIZEOF_POINTER__) && __SIZEOF_POINTER__ == 8
static_assert(sizeof(LiteRtLayout) == 68, "LiteRtLayout size mismatch");
static_assert(offsetof(LiteRtLayout, dimensions) == 4, "LiteRtLayout dimensions offset mismatch");
static_assert(offsetof(LiteRtLayout, strides) == 36, "LiteRtLayout strides offset mismatch");
#endif

typedef struct LiteRtRankedTensorType {
    LiteRtElementType element_type;
    LiteRtLayout layout;
} LiteRtRankedTensorType;

#if defined(__SIZEOF_POINTER__) && __SIZEOF_POINTER__ == 8
static_assert(sizeof(LiteRtRankedTensorType) == 72, "LiteRtRankedTensorType size mismatch");
static_assert(offsetof(LiteRtRankedTensorType, layout) == 4, "LiteRtRankedTensorType layout offset mismatch");
#endif

typedef void (*LiteRtHostMemoryDeallocator)(void* addr);

typedef struct LiteRtMemBuffer {
    int fd;
    const void* base_addr;
    size_t offset;
    size_t size;
    size_t alloc_base_file_offset;
} LiteRtMemBuffer;

typedef enum LiteRtDispatchCapabilities {
    kLiteRtDispatchCapabilitiesNone = 0,
    kLiteRtDispatchCapabilitiesBasic = 1,
    kLiteRtDispatchCapabilitiesAsync = 2,
    kLiteRtDispatchCapabilitiesGraph = 4,
    kLiteRtDispatchCapabilitiesMultiInflightAsync = 32,
} LiteRtDispatchCapabilities;

typedef enum LiteRtDispatchExecutableType {
    kLiteRtDispatchExecutableTypeUnknown = 0,
    kLiteRtDispatchExecutableTypeDspLibrary = 1,
    kLiteRtDispatchExecutableTypeMlModel = 2,
    kLiteRtDispatchExecutableTypeJitHandle = 3,
    kLiteRtDispatchExecutableTypeTfliteModel = 4,
} LiteRtDispatchExecutableType;

typedef enum LiteRtDispatchInterfaceId {
    kLiteRtInterfaceBasic = 0,
    kLiteRtInterfaceAsync = 1,
    kLiteRtInterfaceGraph = 2,
    kLiteRtInterfaceCustomTensorBufferHandlers = 3,
} LiteRtDispatchInterfaceId;

typedef struct LiteRtRuntimeContext {
    LiteRtAbiHeader abi_header;

    LiteRtStatus (*create_tensor_buffer_requirements)(
        int num_supported_tensor_buffer_types,
        const LiteRtTensorBufferType* supported_tensor_buffer_types,
        size_t buffer_size, int num_strides, const uint32_t* strides,
        LiteRtTensorBufferRequirements* requirements);

    LiteRtStatus (*get_external_litert_buffer_context_tensor_buffer)(
        LiteRtExternalLiteRtBufferContext context, const TfLiteTensor* tensor,
        LiteRtTensorBuffer* tensor_buffer);
    LiteRtStatus (*external_litert_buffer_context_create_tensor_buffer)(
        LiteRtExternalLiteRtBufferContext context, const TfLiteTensor* tensor,
        LiteRtTensorBuffer* buffer);
    LiteRtStatus (*external_litert_buffer_context_register_tensor_buffer)(
        LiteRtExternalLiteRtBufferContext context, const TfLiteTensor* tensor,
        LiteRtTensorBuffer buffer);
    LiteRtStatus (*external_litert_buffer_context_unregister_tensor_buffer)(
        LiteRtExternalLiteRtBufferContext context, const TfLiteTensor* tensor);
    LiteRtStatus (*external_litert_buffer_context_register_buffer_requirements)(
        LiteRtExternalLiteRtBufferContext context, const TfLiteTensor* tensor,
        LiteRtTensorBufferRequirements buffer_requirements);
    LiteRtStatus (*external_litert_buffer_context_get_environment)(
        LiteRtExternalLiteRtBufferContext context, LiteRtEnvironment* env);
    LiteRtStatus (*external_litert_buffer_context_is_async_execution_mode)(
        LiteRtExternalLiteRtBufferContext context, bool* is_async_execution_mode);
    void (*external_litert_buffer_context_destroy)(
        LiteRtExternalLiteRtBufferContext context);

    LiteRtStatus (*get_opaque_options)(LiteRtOptions options,
                                       LiteRtOpaqueOptions* opaque_options);
    LiteRtStatus (*find_opaque_options_data)(LiteRtOpaqueOptions options,
                                             const char* payload_identifier,
                                             void** payload_data);
    void (*destroy_options)(LiteRtOptions options);
    LiteRtStatus (*get_environment_options)(LiteRtEnvironment env,
                                            LiteRtEnvironmentOptions* options);
    LiteRtStatus (*get_environment_options_value)(
        LiteRtEnvironmentOptions options, LiteRtEnvOptionTag tag,
        LiteRtAny* option_value);
    void (*environment_has_gpu_environment)(LiteRtEnvironment environment,
                                            bool* has_gpu_environment);
    LiteRtStatus (*add_environment_options)(LiteRtEnvironment environment,
                                            int num_options,
                                            const LiteRtEnvOption* options,
                                            bool overwrite);
    LiteRtStatus (*gpu_environment_create)(LiteRtEnvironment environment,
                                           int num_options,
                                           const LiteRtEnvOption* options);

    LiteRtStatus (*wrap_delegate)(TfLiteOpaqueDelegate* delegate,
                                  void (*deleter)(TfLiteOpaqueDelegate*),
                                  LiteRtDelegateWrapper* wrapper);
    LiteRtStatus (*unwrap_delegate)(LiteRtDelegateWrapper wrapper,
                                    TfLiteOpaqueDelegate** delegate);

    LiteRtStatus (*create_tensor_buffer_from_host_memory)(
        const LiteRtRankedTensorType* tensor_type, void* host_buffer_addr,
        size_t host_buffer_size, LiteRtHostMemoryDeallocator deallocator,
        LiteRtTensorBuffer* buffer);
    LiteRtStatus (*create_managed_tensor_buffer)(
        LiteRtEnvironment env, LiteRtTensorBufferType buffer_type,
        const LiteRtRankedTensorType* tensor_type, size_t buffer_size,
        LiteRtTensorBuffer* buffer);
    void (*destroy_tensor_buffer)(LiteRtTensorBuffer buffer);
    LiteRtStatus (*get_tensor_buffer_type)(LiteRtTensorBuffer tensor_buffer,
                                           LiteRtTensorBufferType* buffer_type);
    LiteRtStatus (*get_tensor_buffer_tensor_type)(
        LiteRtTensorBuffer tensor_buffer, LiteRtRankedTensorType* tensor_type);
    LiteRtStatus (*get_tensor_buffer_size)(LiteRtTensorBuffer tensor_buffer,
                                           size_t* buffer_size);
    LiteRtStatus (*get_tensor_buffer_packed_size)(
        LiteRtTensorBuffer tensor_buffer, size_t* size);
    LiteRtStatus (*get_tensor_buffer_offset)(LiteRtTensorBuffer tensor_buffer,
                                             size_t* offset);
    LiteRtStatus (*lock_tensor_buffer)(LiteRtTensorBuffer tensor_buffer,
                                       void** host_mem_addr,
                                       LiteRtTensorBufferLockMode mode);
    LiteRtStatus (*unlock_tensor_buffer)(LiteRtTensorBuffer tensor_buffer);
    LiteRtStatus (*get_tensor_buffer_host_memory)(
        LiteRtTensorBuffer tensor_buffer, void** host_memory_addr);
    LiteRtStatus (*get_tensor_buffer_opencl_memory)(
        LiteRtTensorBuffer tensor_buffer, LiteRtClMem* cl_mem_addr);
    LiteRtStatus (*get_tensor_buffer_gl_buffer)(LiteRtTensorBuffer tensor_buffer,
                                                LiteRtGLenum* target,
                                                LiteRtGLuint* id,
                                                size_t* size_bytes,
                                                size_t* offset);
    LiteRtStatus (*get_tensor_buffer_custom_tensor_buffer_handle)(
        LiteRtTensorBuffer tensor_buffer, HwMemoryHandle* hw_memory_handle);
    LiteRtStatus (*get_tensor_buffer_ahwb)(LiteRtTensorBuffer tensor_buffer,
                                           AHardwareBuffer** ahwb);
    LiteRtStatus (*get_tensor_buffer_dma_buf_buffer)(
        LiteRtTensorBuffer tensor_buffer, void** dmabuf_buffer_addr,
        int* dmabuf_buffer_fd);
    LiteRtStatus (*get_tensor_buffer_fast_rpc_buffer)(
        LiteRtTensorBuffer tensor_buffer, void** host_buffer_addr, int* fd);
    LiteRtStatus (*has_tensor_buffer_event)(LiteRtTensorBuffer tensor_buffer,
                                            bool* has_event);
    LiteRtStatus (*get_tensor_buffer_event)(LiteRtTensorBuffer tensor_buffer,
                                            LiteRtEvent* event);
    LiteRtStatus (*set_tensor_buffer_event)(LiteRtTensorBuffer tensor_buffer,
                                            LiteRtEvent event);

    LiteRtStatus (*create_managed_event)(LiteRtEnvironment env,
                                         LiteRtEventType event_type,
                                         LiteRtEvent* event);
    LiteRtStatus (*create_event_from_sync_fence_fd)(LiteRtEnvironment env,
                                                    int sync_fence_fd,
                                                    bool owns_fd,
                                                    LiteRtEvent* event);
    LiteRtStatus (*get_event_event_type)(LiteRtEvent event,
                                         LiteRtEventType* type);
    LiteRtStatus (*get_event_sync_fence_fd)(LiteRtEvent event,
                                            int* sync_fence_fd);
    LiteRtStatus (*create_event_from_opencl_event)(LiteRtEnvironment env,
                                                   LiteRtClEvent cl_event,
                                                   LiteRtEvent* event);
    LiteRtStatus (*get_event_opencl_event)(LiteRtEvent event,
                                           LiteRtClEvent* cl_event);
    LiteRtStatus (*set_custom_event)(LiteRtEvent event,
                                     LiteRtCustomEvent custom_event);
    LiteRtStatus (*get_custom_event)(LiteRtEvent event,
                                     LiteRtCustomEvent* custom_event);
    LiteRtStatus (*wait_event)(LiteRtEvent event, int64_t timeout_in_ms);
    LiteRtStatus (*external_litert_buffer_context_get_run_options)(
        LiteRtExternalLiteRtBufferContext context, LiteRtOptions* run_options);
    LiteRtStatus (*get_options_hardware_accelerators)(
        LiteRtOptions options, LiteRtHwAcceleratorSet* hardware_accelerators);
    LiteRtStatus (*append_metric)(LiteRtMetrics metrics,
                                  const LiteRtMetric* metric);
    LiteRtStatus (*create_tensor_buffer_requirements_with_alignment)(
        int num_supported_tensor_buffer_types,
        const LiteRtTensorBufferType* supported_tensor_buffer_types,
        size_t buffer_size, int num_strides, const uint32_t* strides,
        size_t alignment, LiteRtTensorBufferRequirements* requirements);
} LiteRtRuntimeContext;

#if defined(__SIZEOF_POINTER__) && __SIZEOF_POINTER__ == 8
static_assert(sizeof(LiteRtRuntimeContext) == 424,
              "LiteRtRuntimeContext size mismatch");
static_assert(offsetof(LiteRtRuntimeContext, create_tensor_buffer_requirements) == 8,
              "create_tensor_buffer_requirements offset mismatch");
static_assert(offsetof(LiteRtRuntimeContext, get_environment_options) == 104,
              "get_environment_options offset mismatch");
static_assert(offsetof(LiteRtRuntimeContext, get_environment_options_value) == 112,
              "get_environment_options_value offset mismatch");
static_assert(offsetof(LiteRtRuntimeContext, get_tensor_buffer_type) == 184,
              "get_tensor_buffer_type offset mismatch");
static_assert(offsetof(LiteRtRuntimeContext, get_tensor_buffer_tensor_type) == 192,
              "get_tensor_buffer_tensor_type offset mismatch");
static_assert(offsetof(LiteRtRuntimeContext, get_tensor_buffer_size) == 200,
              "get_tensor_buffer_size offset mismatch");
static_assert(offsetof(LiteRtRuntimeContext, get_tensor_buffer_offset) == 216,
              "get_tensor_buffer_offset offset mismatch");
static_assert(offsetof(LiteRtRuntimeContext, get_tensor_buffer_dma_buf_buffer) == 280,
              "get_tensor_buffer_dma_buf_buffer offset mismatch");
static_assert(offsetof(LiteRtRuntimeContext, create_tensor_buffer_requirements_with_alignment) == 416,
              "create_tensor_buffer_requirements_with_alignment offset mismatch");
#endif

typedef LiteRtStatus (*LiteRtDispatchInitializeT)(
    const LiteRtRuntimeContext* runtime_context, LiteRtEnvironment environment,
    LiteRtOptions options);
typedef LiteRtStatus (*LiteRtDispatchGetVendorIdT)(const char** vendor_id);
typedef LiteRtStatus (*LiteRtDispatchGetBuildIdT)(const char** build_id);
typedef LiteRtStatus (*LiteRtDispatchGetCapabilitiesT)(int* capabilities);
typedef LiteRtStatus (*LiteRtDispatchDeviceContextCreateT)(
    const LiteRtRuntimeContext* runtime_context, LiteRtOptions options,
    LiteRtDispatchDeviceContext* device_context);
typedef LiteRtStatus (*LiteRtDispatchDeviceContextDestroyT)(
    LiteRtDispatchDeviceContext device_context);
typedef LiteRtStatus (*LiteRtDispatchGetInputRequirementsT)(
    LiteRtDispatchInvocationContext invocation_context, int input_index,
    const LiteRtRankedTensorType* tensor_type,
    LiteRtTensorBufferRequirements* tensor_buffer_requirements);
typedef LiteRtStatus (*LiteRtDispatchGetOutputRequirementsT)(
    LiteRtDispatchInvocationContext invocation_context, int output_index,
    const LiteRtRankedTensorType* tensor_type,
    LiteRtTensorBufferRequirements* tensor_buffer_requirements);
typedef LiteRtStatus (*LiteRtDispatchRegisterTensorBufferT)(
    LiteRtDispatchDeviceContext device_context,
    LiteRtTensorBuffer tensor_buffer,
    LiteRtTensorBufferHandle* tensor_buffer_handle);
typedef LiteRtStatus (*LiteRtDispatchUnregisterTensorBufferT)(
    LiteRtDispatchDeviceContext device_context,
    LiteRtTensorBufferHandle handle);
typedef LiteRtStatus (*LiteRtDispatchInvocationContextCreateT)(
    const LiteRtRuntimeContext* runtime_context,
    LiteRtDispatchDeviceContext device_context,
    LiteRtDispatchExecutableType exec_type,
    const LiteRtMemBuffer* exec_bytecode_buffer, const char* function_name,
    int num_inputs, int num_outputs,
    LiteRtDispatchInvocationContext* invocation_context);
typedef LiteRtStatus (*LiteRtDispatchInvocationContextDestroyT)(
    LiteRtDispatchInvocationContext invocation_context);
typedef LiteRtStatus (*LiteRtDispatchInvocationContextSetSchedulingInfoT)(
    LiteRtDispatchInvocationContext invocation_context,
    const LiteRtSchedulingInfo* scheduling_info);
typedef LiteRtStatus (*LiteRtDispatchAttachInputT)(
    LiteRtDispatchInvocationContext invocation_context, int graph_input_index,
    LiteRtTensorBufferHandle tensor_buffer_handle);
typedef LiteRtStatus (*LiteRtDispatchAttachOutputT)(
    LiteRtDispatchInvocationContext invocation_context, int graph_output_index,
    LiteRtTensorBufferHandle tensor_buffer_handle);
typedef LiteRtStatus (*LiteRtDispatchDetachInputT)(
    LiteRtDispatchInvocationContext invocation_context, int graph_input_index,
    LiteRtTensorBufferHandle tensor_buffer_handle);
typedef LiteRtStatus (*LiteRtDispatchDetachOutputT)(
    LiteRtDispatchInvocationContext invocation_context, int graph_output_index,
    LiteRtTensorBufferHandle tensor_buffer_handle);
typedef LiteRtStatus (*LiteRtDispatchInvokeT)(
    LiteRtDispatchInvocationContext invocation_context);
typedef LiteRtStatus (*LiteRtDispatchStartMetricsCollectionT)(
    LiteRtDispatchInvocationContext invocation_context, int detail_level);
typedef LiteRtStatus (*LiteRtDispatchStopMetricsCollectionT)(
    LiteRtDispatchInvocationContext invocation_context,
    LiteRtDispatchMetrics* metrics);
typedef LiteRtStatus (*LiteRtDispatchGetNumMetricsT)(
    LiteRtDispatchMetrics metrics, int* num_metrics);
typedef LiteRtStatus (*LiteRtDispatchGetMetricT)(LiteRtDispatchMetrics metrics,
                                                 int metric_index,
                                                 LiteRtMetric* metric);
typedef LiteRtStatus (*LiteRtDispatchDestroyMetricsT)(
    LiteRtDispatchMetrics metrics);
typedef LiteRtStatus (*LiteRtDispatchCheckRuntimeCompatibilityT)(
    LiteRtApiVersion api_version, LiteRtEnvironmentOptions env,
    LiteRtOptions options);
typedef LiteRtStatus (*LiteRtDispatchInvocationContextSetOptionsT)(
    LiteRtDispatchInvocationContext invocation_context, LiteRtOptions options);
typedef LiteRtStatus (*LiteRtDispatchGetHooksT)(void* hooks);
typedef LiteRtStatus (*LiteRtDispatchAttachEdgeBufferT)(
    LiteRtDispatchInvocationContext invocation_context,
    LiteRtDispatchEdgeId edge_id,
    LiteRtTensorBufferHandle tensor_buffer_handle);
typedef LiteRtStatus (*LiteRtDispatchDetachEdgeBufferT)(
    LiteRtDispatchInvocationContext invocation_context,
    LiteRtDispatchEdgeId edge_id,
    LiteRtTensorBufferHandle tensor_buffer_handle);
typedef LiteRtStatus (*LiteRtDispatchDeviceContextSetExpectedFunctionsT)(
    LiteRtDispatchDeviceContext device_context,
    const char* const* function_names, int num_function_names);

typedef struct LiteRtDispatchInterface_V1 {
    LiteRtAbiHeader abi_header;

    LiteRtDispatchInitializeT initialize;
    LiteRtDispatchGetVendorIdT get_vendor_id;
    LiteRtDispatchGetBuildIdT get_build_id;
    LiteRtDispatchGetCapabilitiesT get_capabilities;
    LiteRtDispatchDeviceContextCreateT device_context_create;
    LiteRtDispatchDeviceContextDestroyT device_context_destroy;
    LiteRtDispatchGetInputRequirementsT get_input_requirements;
    LiteRtDispatchGetOutputRequirementsT get_output_requirements;
    LiteRtDispatchRegisterTensorBufferT register_tensor_buffer;
    LiteRtDispatchUnregisterTensorBufferT unregister_tensor_buffer;
    LiteRtDispatchInvocationContextCreateT invocation_context_create;
    LiteRtDispatchInvocationContextDestroyT invocation_context_destroy;
    LiteRtDispatchInvocationContextSetSchedulingInfoT invocation_context_set_scheduling_info;
    LiteRtDispatchAttachInputT attach_input;
    LiteRtDispatchAttachOutputT attach_output;
    LiteRtDispatchDetachInputT detach_input;
    LiteRtDispatchDetachOutputT detach_output;
    LiteRtDispatchInvokeT invoke;
    LiteRtDispatchStartMetricsCollectionT start_metrics_collection;
    LiteRtDispatchStopMetricsCollectionT stop_metrics_collection;
    LiteRtDispatchGetNumMetricsT get_num_metrics;
    LiteRtDispatchGetMetricT get_metric;
    LiteRtDispatchDestroyMetricsT destroy_metrics;
    LiteRtDispatchCheckRuntimeCompatibilityT check_runtime_compatibility;
    LiteRtDispatchInvocationContextSetOptionsT invocation_context_set_options;
    LiteRtDispatchGetHooksT get_hooks;
    LiteRtDispatchAttachEdgeBufferT attach_edge_buffer;
    LiteRtDispatchDetachEdgeBufferT detach_edge_buffer;
    LiteRtDispatchDeviceContextSetExpectedFunctionsT device_context_set_expected_functions;
} LiteRtDispatchInterface_V1;

static_assert(offsetof(LiteRtDispatchInterface_V1, abi_header) == 0,
              "LiteRtDispatchInterface_V1 abi_header mismatch");

OPENFLOW_LITERT_CAPI_EXPORT LiteRtStatus LiteRtDispatchQueryInterface(
    LiteRtDispatchInterfaceId interface_id,
    LiteRtApiVersion litert_runtime_version,
    LiteRtInterface* out_interface);

#ifdef __cplusplus
}
#endif

#endif  // OPENFLOW_LITERT_SAMSUNG_ABI_H_

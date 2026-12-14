cmake_minimum_required(VERSION 3.22.1)
project(openflow_llama_jni LANGUAGES CXX)

if(NOT DEFINED OPENFLOW_LLAMA_GEN_DIR OR "${OPENFLOW_LLAMA_GEN_DIR}" STREQUAL "")
    message(FATAL_ERROR "OPENFLOW_LLAMA_GEN_DIR must point to generated llama_hexagon directory")
endif()

set(LLAMA_INC_DIR "${OPENFLOW_LLAMA_GEN_DIR}/include/llama_cpp/include")
set(GGML_INC_DIR "${OPENFLOW_LLAMA_GEN_DIR}/include/llama_cpp/ggml/include")
set(PREBUILT_LIB_DIR "${OPENFLOW_LLAMA_GEN_DIR}/jniLibs/${ANDROID_ABI}")

if(EXISTS "${PREBUILT_LIB_DIR}/libllama.so")
    add_library(llama_prebuilt SHARED IMPORTED)
    set_target_properties(llama_prebuilt PROPERTIES IMPORTED_LOCATION "${PREBUILT_LIB_DIR}/libllama.so")

    add_library(ggml_prebuilt SHARED IMPORTED)
    set_target_properties(ggml_prebuilt PROPERTIES IMPORTED_LOCATION "${PREBUILT_LIB_DIR}/libggml.so")

    add_library(ggml_base_prebuilt SHARED IMPORTED)
    set_target_properties(ggml_base_prebuilt PROPERTIES IMPORTED_LOCATION "${PREBUILT_LIB_DIR}/libggml-base.so")

    add_library(openflow_llama_jni SHARED openflow_llama_jni.cpp)
    target_include_directories(openflow_llama_jni PRIVATE "${LLAMA_INC_DIR}" "${GGML_INC_DIR}")
    target_link_options(openflow_llama_jni PRIVATE "-Wl,-z,max-page-size=16384")
    target_link_libraries(openflow_llama_jni
        llama_prebuilt
        ggml_prebuilt
        ggml_base_prebuilt
        log
        dl
    )
else()
    # Non-arm64 ABI fallback stub when includeX86=true is passed locally
    add_library(openflow_llama_jni SHARED openflow_llama_jni.cpp)
    target_compile_definitions(openflow_llama_jni PRIVATE OPENFLOW_LLAMA_STUB_ONLY=1)
    target_link_options(openflow_llama_jni PRIVATE "-Wl,-z,max-page-size=16384")
    target_link_libraries(openflow_llama_jni log dl)
endif()

# Self-contained LiteRT v2.4.2 C-ABI dispatch library for Samsung Exynos AI LiteCore (ENN)
add_library(LiteRtDispatch_Samsung SHARED
    samsung_dispatch/enn_manager.cc
    samsung_dispatch/samsung_dispatch.cc
)
target_include_directories(LiteRtDispatch_Samsung PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/samsung_dispatch")
target_compile_options(LiteRtDispatch_Samsung PRIVATE -Os -fvisibility=hidden)
target_link_options(LiteRtDispatch_Samsung PRIVATE
    "-Wl,-soname=libLiteRtDispatch_Samsung.so"
    "-Wl,-z,max-page-size=16384"
)
target_link_libraries(LiteRtDispatch_Samsung log dl)

# SPDX-License-Identifier: Apache-2.0
# Copyright (c) 2026 Muse (灵犀) Project
#
# core/llama JNI 桥 CMakeLists.txt
# Phase F 实装:llama.cpp v0.4.0 + MuseLocalProvider JNI 接口
# 参考:llama.cpp 官方 examples/llama.android/lib/src/main/cpp/CMakeLists.txt
#
# 工作流:
#   1. add_subdirectory 拉 llama.cpp 源码(vendored 到 src/main/cpp/llama.cpp-0.4.0/)
#   2. 写我们的 JNI 桥 muse_llama_jni.cpp
#   3. 输出共享库 libmuse_llama.so(由 Gradle externalNativeBuild 编译)

cmake_minimum_required(VERSION 3.22.1)
project(muse_llama LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED true)

# llama.cpp 源码路径(vendored)
set(LLAMA_CPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp-0.4.0")

# Android 工具链检测(由 Gradle externalNativeBuild 设置 ANDROID_ABI)
if(DEFINED ANDROID_ABI)
    message(STATUS "Detected Android ABI: ${ANDROID_ABI}")
    if(ANDROID_ABI STREQUAL "arm64-v8a")
        set(GGML_SYSTEM_ARCH "ARM")
        set(GGML_CPU_KLEIDIAI ON)
        set(GGML_OPENMP ON)
    elseif(ANDROID_ABI STREQUAL "x86_64")
        set(GGML_SYSTEM_ARCH "X86")
        set(GGML_CPU_KLEIDIAI OFF)
        set(GGML_OPENMP OFF)
    else()
        message(FATAL_ERROR "Unsupported ABI: ${ANDROID_ABI}")
    endif()
else()
    message(WARNING "ANDROID_ABI not set; defaulting to ARM64")
    set(GGML_SYSTEM_ARCH "ARM")
    set(GGML_CPU_KLEIDIAI ON)
    set(GGML_OPENMP ON)
endif()

# llama.cpp 配置
set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON ON CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)

# 拉 llama.cpp 源码
add_subdirectory(${LLAMA_CPP_DIR} ${CMAKE_BINARY_DIR}/llama-build)

# Muse 的 JNI 桥
add_library(muse_llama SHARED
    muse_llama_jni.cpp
)

# 链接到 llama 主库 + Android log lib
# Sprint 44: ggml-cpu backend 不静态链接(没 libggml-cpu.a 静态库)
# 改用 muse_llama_jni.cpp nativeInit 阶段 dlopen("libggml-cpu-*.so") 加载 + 调 ggml_backend_cpu_init
target_link_libraries(muse_llama PRIVATE
    llama
    log
    android
)

# 头文件路径
target_include_directories(muse_llama PRIVATE
    ${LLAMA_CPP_DIR}/include
    ${LLAMA_CPP_DIR}/ggml/include
    ${CMAKE_BINARY_DIR}/llama-build/include
)

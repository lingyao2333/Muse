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
        # Sprint 46: KLEIDIAI=OFF —— ① llama.cpp v0.4.0 ggml-cpu 子模块会通过 FetchContent_Populate
        # 从 GitHub release 下载 kleidiai-v1.24.0-src.tar.gz,国内网络直连 GitHub SSL 握手失败
        # (curl 35 schannel error);② 与 build.gradle.kts 注释"关闭 KLEIDIAI 减少体积"对齐
        # ③ Muse 端侧推理不依赖 ARM SME/SVE2 微架构(需 ARMv9.2+ 才能发挥)
        # 若未来需要 KLEIDIAI 加速,改 vendor kleidiai-src 到 src/main/cpp/kleidiai-src/
        # 并在 wrapper 加 ${CMAKE_CURRENT_SOURCE_DIR}/kleidiai-src add_subdirectory
        set(GGML_CPU_KLEIDIAI OFF)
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
    # Sprint 46: 同上,KLEIDIAI 关闭避免网络依赖
    set(GGML_CPU_KLEIDIAI OFF)
    set(GGML_OPENMP ON)
endif()

# llama.cpp 配置
set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON ON CACHE BOOL "" FORCE)
# mtmd(多模态投影器:语音 ASR / 图片 VLM)挂在 tools/ 下,
# llama.cpp 只在 BUILD_TOOLS 开启时才 add_subdirectory(tools),
# 关掉它 mtmd 目标就不存在,链接报 -lmtmd not found。
set(LLAMA_BUILD_TOOLS ON CACHE BOOL "" FORCE)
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
    llama-common
    mtmd
    log
    android
)

# 头文件路径
target_include_directories(muse_llama PRIVATE
    ${LLAMA_CPP_DIR}/include
    ${LLAMA_CPP_DIR}/ggml/include
    ${LLAMA_CPP_DIR}/common
    ${LLAMA_CPP_DIR}/tools/mtmd
    ${CMAKE_BINARY_DIR}/llama-build/include
)

# SPDX-License-Identifier: Apache-2.0
# Copyright (c) 2026 Muse (灵犀) Project
#
# example-plugin CMakeLists.txt — Sprint 28.9+
#
# 目标:产出 libexample-plugin.so(real .so,emulator + 真机可 dlopen + 解析 6 个 C-ABI 符号)
#
# C-ABI 6 符号:
#   - muse_plugin_entry() → opaque plugin handle
#   - Plugin_Manifest(handle) → JSON manifest
#   - Plugin_Capabilities(handle) → JSON array
#   - Plugin_Init(handle, host_api_handle) → int
#   - Plugin_Shutdown(handle) → int
#   - Capability_Invoke(handle, cap_name, input_json) → output JSON
#
# 输出:arm64-v8a + x86_64(由 Gradle externalNativeBuild 配置)

cmake_minimum_required(VERSION 3.22.1)
project(example_plugin LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED true)
set(CMAKE_CXX_STANDARD_REQUIRED_DEFAULT ON)

# Sprint 28.9+:产出 shared library(per Plugin SPI v1.2 §4.4)
add_library(example_plugin SHARED
    example_plugin.cpp
)

# C-ABI 符号可见性:default(让 dlopen + dlsym 可见)
# 重要:不能 hidden(否则 JNA findSymbol 找不到)
set_target_properties(example_plugin PROPERTIES
    CXX_VISIBILITY_PRESET default
    C_VISIBILITY_PRESET default
    VISIBILITY_INLINES_HIDDEN OFF
)

# 链接器导出 6 个 C-ABI 符号(Sprint 28.9+:用 version-script 显式导出,避免 lld 不支持 --export-all-symbols)
target_link_options(example_plugin PRIVATE
    "-Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/exports.map"
)

# 简化依赖(无第三方)
target_link_libraries(example_plugin PRIVATE
    log  # android log lib
    android
)

target_include_directories(example_plugin PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}
)
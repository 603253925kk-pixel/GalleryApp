cmake_minimum_required(VERSION 3.22.1)
project(gallerywhisper)

# 16 KB page-size alignment for Android 15+ / 16 KB devices (e.g. Samsung W25)
add_link_options("-Wl,-z,max-page-size=16384" "-Wl,-z,common-page-size=16384")

if(NOT DEFINED WHISPER_DIR)
    message(FATAL_ERROR "WHISPER_DIR not set")
endif()

set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
# OpenMP off: its barrier spin-wait pins mobile cores at ~100%
# while idle-waiting; ggml's own threadpool parks properly.
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
# Quantized matmul needs dotprod/fp16 vector ops; the NDK default
# armv8-a baseline leaves them out and ggml falls back to slow
# NEON emulation (2-3x slower decode on modern SoCs).
# armv8.2-a+dotprod+fp16 is AArch64-only: applying it to the
# armeabi-v7a build breaks ggml-cpu compilation (CI run 81),
# so gate it to arm64-v8a and let 32-bit/x86 keep their defaults.
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)
endif()
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)

add_subdirectory(${WHISPER_DIR} whisper-build)

add_library(gallerywhisper SHARED whisper_jni.cpp)
target_compile_features(gallerywhisper PRIVATE cxx_std_17)
target_link_libraries(gallerywhisper PRIVATE whisper android log)

# libmpv fallback engine JNI (arm64 only; libmpv.so + headers are staged
# by CI from the mpv-android buildscripts prefix).
if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(MPV_LIB_DIR "${CMAKE_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}")
    set(MPV_INCLUDE_DIR "${CMAKE_SOURCE_DIR}/include")
    if(EXISTS "${MPV_LIB_DIR}/libmpv.so" AND EXISTS "${MPV_INCLUDE_DIR}/mpv/client.h")
        add_library(mpv SHARED IMPORTED)
        set_target_properties(mpv PROPERTIES IMPORTED_LOCATION "${MPV_LIB_DIR}/libmpv.so")
        add_library(mpvjni SHARED mpv_jni.c)
        target_include_directories(mpvjni PRIVATE "${MPV_INCLUDE_DIR}")
        target_link_libraries(mpvjni PRIVATE mpv android log dl)
    else()
        message(WARNING "libmpv not staged; fallback engine JNI skipped")
    endif()
endif()

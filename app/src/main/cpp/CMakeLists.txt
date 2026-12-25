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

# Real-ESRGAN super-resolution + RIFE interpolation JNI (ncnn).
# NCNN_DIR points at the extracted ncnn android-vulkan release root,
# staged by the Gradle download task and passed via -DNCNN_DIR=...;
# layout: ${NCNN_DIR}/${ANDROID_ABI}/lib/libncnn.a (+ glslang/SPIRV/
# GenericCodeGen/... static libs) and ${NCNN_DIR}/${ANDROID_ABI}/include.
# Without it the target is skipped (with a warning) so local builds with
# no ncnn staged still pass; the Kotlin side must then treat the missing
# libgalleryenhance.so as "enhance unavailable".
if(NOT DEFINED NCNN_DIR)
    set(NCNN_DIR "")
endif()

set(NCNN_ABI_DIR "${NCNN_DIR}/${ANDROID_ABI}")
if(NCNN_DIR AND EXISTS "${NCNN_ABI_DIR}/lib/libncnn.a"
        AND EXISTS "${NCNN_ABI_DIR}/include/ncnn/net.h")
    add_library(galleryenhance SHARED enhance_jni.cpp)
    target_compile_features(galleryenhance PRIVATE cxx_std_17)
    target_include_directories(galleryenhance PRIVATE "${NCNN_ABI_DIR}/include")
    # ncnn's Vulkan build depends on the glslang/SPIRV static libs shipped
    # in the same lib dir; link whichever are present. --start-group makes
    # the static link order between them a non-issue.
    set(NCNN_STATIC_LIBS "${NCNN_ABI_DIR}/lib/libncnn.a")
    foreach(_ncnn_dep glslang SPIRV GenericCodeGen MachineIndependent OSDependent)
        if(EXISTS "${NCNN_ABI_DIR}/lib/lib${_ncnn_dep}.a")
            list(APPEND NCNN_STATIC_LIBS "${NCNN_ABI_DIR}/lib/lib${_ncnn_dep}.a")
        endif()
    endforeach()
    # ncnn prebuilt is compiled with OpenMP; link libomp statically so
    # no extra .so ships (and no 16 KB alignment question for it).
    target_compile_options(galleryenhance PRIVATE -fopenmp)
    target_link_options(galleryenhance PRIVATE -fopenmp -static-openmp)
    target_link_libraries(galleryenhance PRIVATE
        -Wl,--start-group ${NCNN_STATIC_LIBS} -Wl,--end-group
        vulkan android log dl m)
else()
    message(WARNING "ncnn not staged (NCNN_DIR='${NCNN_DIR}'); galleryenhance JNI skipped")
endif()

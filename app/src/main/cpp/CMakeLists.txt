cmake_minimum_required(VERSION 3.22.1)
project(faceblur_whisper C CXX)

set(CMAKE_CXX_STANDARD 17)
set(WHISPER_DIR ${CMAKE_CURRENT_SOURCE_DIR}/whisper.cpp)
if (NOT EXISTS ${WHISPER_DIR}/include/whisper.h)
    message(FATAL_ERROR "whisper.cpp missing: run ci/fetch-whisper.sh")
endif()

# whisper.cpp + ggml, CPU only, built for the target (not the build machine).
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
if (ANDROID_ABI STREQUAL "arm64-v8a")
    # Several builds of ggml's CPU kernels, one library each (libggml-cpu-android_armv8.0_1.so, ..._armv8.2_2, ..._armv8.6_1,
    # ..._armv9.0_1), and whisper_jni.cpp loads the best one this phone can run (docs/specs/long-video.md, section 7). The
    # armv8.2_2 one (dot product, fp16 arithmetic) is what the app was before; armv8.0_1 runs on any arm64 phone; armv8.6_1 adds
    # i8mm; armv9.0_1 adds SVE2 (only the speed test picks it). The SME builds are made and left out of the APK (no kernel uses SME
    # without KleidiAI). whisper and ggml must be shared libraries for this.
    set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
    set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)
    set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)
    # Android 15+ devices may use 16 KB pages: every library, the ggml ones too.
    string(APPEND CMAKE_SHARED_LINKER_FLAGS " -Wl,-z,max-page-size=16384")
    string(APPEND CMAKE_MODULE_LINKER_FLAGS " -Wl,-z,max-page-size=16384")
else()
    set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
    if (ANDROID_ABI STREQUAL "x86_64")
        # The x86_64 Android ABI includes SSE4.2 (only the CI emulator runs this: one static CPU backend, the fallback path).
        set(GGML_SSE42 ON CACHE BOOL "" FORCE)
    endif()
endif()
# Speech recognition is unusable without optimization, so optimize debug builds too.
add_compile_options(-O3)
if (CMAKE_BUILD_TYPE STREQUAL "Debug")
    add_compile_definitions(NDEBUG)
endif()
add_subdirectory(${WHISPER_DIR} whisper)

if (ANDROID_ABI STREQUAL "arm64-v8a")
    # The CPU builds the app ships; the SME ones are built by ggml and left out (see above).
    set(ONIT_CPU_VARIANTS android_armv8.0_1 android_armv8.2_2 android_armv8.6_1 android_armv9.0_1)
    set(ONIT_GGML_TARGETS whisper ggml ggml-base)
    foreach (v ${ONIT_CPU_VARIANTS})
        if (NOT TARGET ggml-cpu-${v})
            message(FATAL_ERROR "ggml has no CPU variant ${v}: whisper.cpp changed, update ONIT_CPU_VARIANTS")
        endif()
        list(APPEND ONIT_GGML_TARGETS ggml-cpu-${v})
        list(APPEND ONIT_CPU_TARGETS ggml-cpu-${v})
    endforeach()
    foreach (t ${ONIT_GGML_TARGETS})
        # An APK holds only files named lib<name>.so: no version suffix (libggml-base.so.0 would not be packaged or found).
        # whisper.cpp writes its libraries to its own bin/ folder; Gradle packages the ones in the folder it gave this project.
        set_target_properties(${t} PROPERTIES VERSION "" SOVERSION "" LIBRARY_OUTPUT_DIRECTORY "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}")
    endforeach()
endif()

add_library(faceblur_whisper SHARED whisper_jni.cpp)
target_link_libraries(faceblur_whisper PRIVATE whisper log)
if (ANDROID_ABI STREQUAL "arm64-v8a")
    # Loaded at run time (dlopen), so nothing links them: make sure they are built and packaged with the app.
    add_dependencies(faceblur_whisper ${ONIT_CPU_TARGETS})
    target_link_libraries(faceblur_whisper PRIVATE ggml ${CMAKE_DL_LIBS})
    target_compile_definitions(faceblur_whisper PRIVATE ONIT_CPU_VARIANTS=1)
endif()
# 16 KB pages (Android 15+ devices may use them).
target_link_options(faceblur_whisper PRIVATE "-Wl,-z,max-page-size=16384")

# MP3 encoding ("video to MP3"): LAME 3.100's encoder (LGPL, sources in lame/).
file(GLOB LAME_SRC ${CMAKE_CURRENT_SOURCE_DIR}/lame/libmp3lame/*.c)
add_library(onit_mp3 SHARED mp3_jni.c ${LAME_SRC})
target_include_directories(onit_mp3 PRIVATE lame/include lame/libmp3lame)
# No autoconf here: the few things its config.h would say.
target_compile_definitions(onit_mp3 PRIVATE STDC_HEADERS=1 HAVE_STDINT_H=1 HAVE_LIMITS_H=1 HAVE_STRCHR=1 HAVE_MEMCPY=1 ieee754_float32_t=float)
target_compile_options(onit_mp3 PRIVATE -w)
target_link_libraries(onit_mp3 PRIVATE m)
target_link_options(onit_mp3 PRIVATE "-Wl,-z,max-page-size=16384")

# Subtitle translation (Bergamot), a library of its own: see translate/CMakeLists.txt.
add_subdirectory(translate)
# The small Arabic and Persian speech models: tinyasr (Apache-2.0), a Rust static library that ci/fetch-tinyasr.sh builds.
set(TINYASR_DIR ${CMAKE_CURRENT_SOURCE_DIR}/tinyasr)
if (NOT EXISTS ${TINYASR_DIR}/lib/${ANDROID_ABI}/libtinyasr.a)
    message(FATAL_ERROR "tinyasr missing for ${ANDROID_ABI}: run ci/fetch-tinyasr.sh")
endif()
add_library(onit_tinyasr SHARED tinyasr_jni.c)
target_include_directories(onit_tinyasr PRIVATE ${TINYASR_DIR}/include)
target_link_libraries(onit_tinyasr PRIVATE ${TINYASR_DIR}/lib/${ANDROID_ABI}/libtinyasr.a log m ${CMAKE_DL_LIBS})
target_link_options(onit_tinyasr PRIVATE "-Wl,-z,max-page-size=16384")

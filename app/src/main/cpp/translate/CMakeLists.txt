# Subtitle translation: Bergamot on Mozilla's Marian fork (sources fetched by ci/fetch-bergamot.sh),
# built as static libraries and linked into one library of its own, libonit_translate.so, which
# exports only the JNI functions of translate_jni.cpp (exports.map): nothing of it can clash with
# whisper's or OpenCV's libraries. A directory of its own because Marian's build files set
# compiler flags and options that must not reach the other libraries.
set(BERGAMOT_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../bergamot/inference)
if (NOT EXISTS ${BERGAMOT_DIR}/CMakeLists.txt)
    message(FATAL_ERROR "Bergamot missing: run ci/fetch-bergamot.sh")
endif()

# The sub-projects ask for old CMake versions: keep the variables set here over their option()s.
set(CMAKE_POLICY_DEFAULT_CMP0077 NEW)
set(BUILD_SHARED_LIBS OFF)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# The CPU: the ABI's baseline only. ruy (arm64) and intgemm (x86_64) pick faster kernels on the
# phone, at run time.
if (ANDROID_ABI STREQUAL "arm64-v8a")
    set(BUILD_ARCH armv8-a CACHE STRING "" FORCE)
    # Marian's ARM code is SSE code over simd_utils: these for the files outside its directory too.
    add_compile_definitions(ARM FMA SSE)
    add_compile_options(-flax-vector-conversions)
else()
    set(BUILD_ARCH x86-64 CACHE STRING "" FORCE)
    # No BLAS on Android: ruy for the float products, as on arm64.
    set(USE_RUY ON CACHE BOOL "" FORCE)
    set(USE_RUY_SGEMM ON CACHE BOOL "" FORCE)
    add_compile_definitions(USE_RUY_SGEMM=1)
    # faiss uses SSE types without including their header (without MKL nothing else does).
    add_compile_options("SHELL:-include xmmintrin.h")
endif()
set(COMPILE_CPU ON CACHE BOOL "" FORCE)
set(USE_MKL OFF CACHE BOOL "" FORCE)
set(SSPLIT_USE_INTERNAL_PCRE2 ON CACHE BOOL "" FORCE)
set(COMPILE_LIBRARY_ONLY ON CACHE BOOL "" FORCE)
set(SPM_BUILD_LIBRARY_ONLY ON CACHE BOOL "" FORCE)
set(SPM_ENABLE_TCMALLOC OFF CACHE BOOL "" FORCE)
set(GIT_SUBMODULE OFF CACHE BOOL "" FORCE)

# Marian replaces CMAKE_CXX_FLAGS, and the NDK's own flags with them: the ones that matter again,
# and optimization in debug builds too (translation is unusably slow without it).
add_compile_options(-O3 -fstack-protector-strong -D_FORTIFY_SOURCE=2
    -ffunction-sections -fdata-sections -fvisibility=hidden -w "SHELL:-include fenv.h")
add_compile_definitions(NDEBUG)
if (ANDROID)
    add_compile_definitions(ANDROID)
endif()

add_subdirectory(${BERGAMOT_DIR} bergamot EXCLUDE_FROM_ALL)

add_library(onit_translate SHARED translate_jni.cpp)
target_link_libraries(onit_translate PRIVATE bergamot-translator-source)
set_target_properties(onit_translate PROPERTIES LINK_DEPENDS ${CMAKE_CURRENT_SOURCE_DIR}/exports.map)
target_link_options(onit_translate PRIVATE
    "-Wl,-z,max-page-size=16384"
    "-Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/exports.map"
    "-Wl,--exclude-libs,ALL"
    "-Wl,--gc-sections")

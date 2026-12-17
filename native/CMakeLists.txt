# native/CMakeLists.txt — single source of truth for the native build.
# Android: driven by :shared's externalNativeBuild (this file).
# iOS: driven by ios/build-llama-xcframework.sh (same variables).
#
# Fork upgrade path: point llama.cpp submodule at
# github.com/PrismML-Eng/llama.cpp branch `prism` (pinned commit in PIN.md)
# and rebuild — no changes required here or in the bridge.
cmake_minimum_required(VERSION 3.22.1)
project(bonsai LANGUAGES C CXX)

set(LLAMA_DIR ${CMAKE_CURRENT_LIST_DIR}/llama.cpp)

if(NOT EXISTS ${LLAMA_DIR}/CMakeLists.txt)
    message(FATAL_ERROR
        "llama.cpp submodule missing at ${LLAMA_DIR}. "
        "Run: git submodule update --init --recursive")
endif()

# Build only what the app needs: the llama library + ggml backends.
set(LLAMA_BUILD        OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL         OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS  OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP        OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE     ON  CACHE BOOL "" FORCE)

add_subdirectory(${LLAMA_DIR} llama-build)

add_library(bonsai-bridge STATIC
    ${CMAKE_CURRENT_LIST_DIR}/bridge/bonsai_bridge.cpp)
target_include_directories(bonsai-bridge PUBLIC
    ${CMAKE_CURRENT_LIST_DIR}/bridge
    ${LLAMA_DIR}/include
    ${LLAMA_DIR}/ggml/include)
target_compile_features(bonsai-bridge PRIVATE cxx_std_17)
target_link_libraries(bonsai-bridge PUBLIC llama)

if(ANDROID)
    add_library(bonsai SHARED
        ${CMAKE_CURRENT_LIST_DIR}/jni/llama_jni.cpp)
    target_link_libraries(bonsai PRIVATE bonsai-bridge log)
    target_compile_options(bonsai PRIVATE -fvisibility=hidden)

    # Natural voice (Phonon). Separate .so so its JNI_OnLoad stays independent
    # of llama's; libptts_ffi.so itself is dlopen()ed at runtime, never linked,
    # so this builds and ships even when native/phonon/build-android.sh has not
    # produced it.
    add_library(bonsai-phonon SHARED
        ${CMAKE_CURRENT_LIST_DIR}/jni/phonon_jni.cpp)
    target_include_directories(bonsai-phonon PRIVATE ${CMAKE_CURRENT_LIST_DIR}/phonon)
    target_compile_features(bonsai-phonon PRIVATE cxx_std_17)
    target_link_libraries(bonsai-phonon PRIVATE log dl)
    target_compile_options(bonsai-phonon PRIVATE -fvisibility=hidden)
endif()

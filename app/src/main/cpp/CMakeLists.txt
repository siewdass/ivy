cmake_minimum_required(VERSION 3.22)
project(nexus_router C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# El motor de Needle solo existe para arm64: en el emulador (x86_64) se sigue
# usando llama.cpp para no romper el flujo de desarrollo.
if(ANDROID_ABI STREQUAL "arm64-v8a")
    add_library(needle STATIC IMPORTED)
    set_target_properties(needle PROPERTIES
        IMPORTED_LOCATION ${CMAKE_CURRENT_SOURCE_DIR}/needle/libneedle.a)

    add_library(nexus_needle SHARED needle_bridge.cpp)
    target_link_libraries(nexus_needle needle log)
else()
    set(LLAMA_SRC ${CMAKE_CURRENT_LIST_DIR}/../../../../third_party/llama.cpp)

    set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
    set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
    set(GGML_NATIVE OFF CACHE BOOL "" FORCE)

    add_subdirectory(${LLAMA_SRC} build-llama EXCLUDE_FROM_ALL)

    add_library(nexus_llama SHARED llama_bridge.cpp)
    target_link_libraries(nexus_llama llama log)
endif()

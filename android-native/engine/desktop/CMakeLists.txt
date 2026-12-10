# Desktop (Linux x86_64) build of libboar_engine.so for the desktop runner (DesktopRunner in engine/src/test):
# the same sources as ../src/main/cpp/CMakeLists.txt (boar_jni.cpp, boar_sqlite.cpp, boar_leads.cpp, the pinned llama.cpp, SQLite and
# zstd), built for the host CPU. The Android build doesn't use this file. Build with ./build.sh.
cmake_minimum_required(VERSION 3.22)
project(boar_engine_desktop C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
if(NOT CMAKE_BUILD_TYPE)
    set(CMAKE_BUILD_TYPE Release)
endif()

# jni.h from the JDK named by JAVA_HOME (build.sh passes it). Not find_package(JNI): CMake 3.22's FindJNI also wants
# AWT, which a headless JDK doesn't have, and this library links neither AWT nor the JVM.
set(JNI_INCLUDE_DIRS ${JAVA_HOME}/include ${JAVA_HOME}/include/linux)
if(NOT EXISTS ${JAVA_HOME}/include/jni.h OR NOT EXISTS ${JAVA_HOME}/include/linux/jni_md.h)
    message(FATAL_ERROR "no jni.h under JAVA_HOME=${JAVA_HOME}: set it to a JDK 17")
endif()

set(CPP ${CMAKE_CURRENT_LIST_DIR}/../src/main/cpp)

# One CPU backend built for this machine (the phone picks among ARM variants at run time instead).
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE ON CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP ON CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON ON CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

set(LLAMA_SRC ${CPP}/llama.cpp)
add_subdirectory(${LLAMA_SRC} build-llama)
# BOAR's build-time patches to llama.cpp (copies in the build folder; the submodule stays as pinned).
include(${CPP}/llama-patches.cmake)

add_library(boar_sqlite STATIC ${CPP}/sqlite/sqlite3.c)
target_compile_definitions(boar_sqlite PRIVATE
    SQLITE_ENABLE_FTS5 SQLITE_ENABLE_FTS4 SQLITE_ENABLE_FTS3_PARENTHESIS SQLITE_ENABLE_MATH_FUNCTIONS
    SQLITE_THREADSAFE=1 SQLITE_DEFAULT_MEMSTATUS=0 SQLITE_DQS=0 SQLITE_OMIT_DEPRECATED SQLITE_MAX_EXPR_DEPTH=0)
target_compile_options(boar_sqlite PRIVATE -O2 -w)

set(ZSTD_LIB ${CPP}/zstd/lib)
file(GLOB ZSTD_SRC ${ZSTD_LIB}/common/*.c ${ZSTD_LIB}/decompress/*.c)
add_library(boar_zstd STATIC ${ZSTD_SRC})
target_include_directories(boar_zstd PUBLIC ${ZSTD_LIB} ${ZSTD_LIB}/common)
target_compile_definitions(boar_zstd PRIVATE ZSTD_DISABLE_ASM ZSTD_MULTITHREAD=0)
target_compile_options(boar_zstd PRIVATE -O2 -w)

add_library(boar_engine SHARED ${CPP}/boar_jni.cpp ${CPP}/boar_sqlite.cpp ${CPP}/boar_leads.cpp)
target_include_directories(boar_engine PRIVATE
    ${CMAKE_CURRENT_LIST_DIR}/include ${JNI_INCLUDE_DIRS}
    ${LLAMA_SRC}/include ${LLAMA_SRC}/common ${LLAMA_SRC}/ggml/include ${LLAMA_SRC}/vendor
    ${CPP}/sqlite ${ZSTD_LIB})
target_compile_options(boar_engine PRIVATE -O3)
target_link_libraries(boar_engine llama llama-common ggml boar_sqlite boar_zstd)

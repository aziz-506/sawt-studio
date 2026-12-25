cmake_minimum_required(VERSION 3.22.1)
project(sawt_jni LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

find_library(log-lib log)

# Locate pre-built transcribe.cpp + ggml static libraries for arm64-v8a
set(TRANSCRIBE_PREBUILT_DIR "/tmp/transcribe_android_arm64" CACHE PATH "Path to arm64 transcribe.cpp build dir")
set(TRANSCRIBE_INCLUDE_DIR "/tmp/transcribe_src/include" CACHE PATH "Path to transcribe.cpp include dir")

set(TRANSCRIBE_LIB_A "${TRANSCRIBE_PREBUILT_DIR}/src/libtranscribe.a")
if(NOT EXISTS "${TRANSCRIBE_LIB_A}")
    set(TRANSCRIBE_LIB_A "${TRANSCRIBE_PREBUILT_DIR}/libtranscribe.a")
endif()

if(EXISTS "${TRANSCRIBE_LIB_A}" AND EXISTS "${TRANSCRIBE_INCLUDE_DIR}/transcribe.h")
    message(STATUS "Linking real on-device transcribe.cpp ARM64 static libraries from ${TRANSCRIBE_PREBUILT_DIR}")
    file(GLOB_RECURSE GGML_STATIC_LIBS "${TRANSCRIBE_PREBUILT_DIR}/*.a")
    list(REMOVE_ITEM GGML_STATIC_LIBS "${TRANSCRIBE_LIB_A}")

    add_library(sawt_jni SHARED sawt_jni.cpp)
    target_compile_definitions(sawt_jni PRIVATE SAWT_HAS_TRANSCRIBE_CPP=1)
    target_include_directories(sawt_jni PRIVATE "${TRANSCRIBE_INCLUDE_DIR}")
    target_link_options(sawt_jni PRIVATE "-Wl,-z,max-page-size=16384")
    target_link_libraries(
        sawt_jni
        "${TRANSCRIBE_LIB_A}"
        ${GGML_STATIC_LIBS}
        ${log-lib}
    )
else()
    message(WARNING "transcribe.cpp ARM64 static libs not found at ${TRANSCRIBE_PREBUILT_DIR}; building JNI bridge without native static link.")
    add_library(sawt_jni SHARED sawt_jni.cpp)
    target_compile_definitions(sawt_jni PRIVATE SAWT_HAS_TRANSCRIBE_CPP=0)
    target_link_options(sawt_jni PRIVATE "-Wl,-z,max-page-size=16384")
    target_link_libraries(sawt_jni ${log-lib})
endif()

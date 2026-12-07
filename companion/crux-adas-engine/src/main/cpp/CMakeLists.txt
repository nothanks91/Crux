cmake_minimum_required(VERSION 3.22.1)
project("crux_adas_engine" LANGUAGES CXX)

add_library(crux_adas_engine SHARED
    adas_jni.cpp
    uvc_isoc.cpp
)

target_compile_features(crux_adas_engine PRIVATE cxx_std_17)

# Optional F-Droid reproducible vendored backends (drop source trees under third_party/):
#   third_party/ncnn/CMakeLists.txt
#   third_party/litert/CMakeLists.txt
#   third_party/libuvc/CMakeLists.txt
set(CRUX_THIRD_PARTY_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party")

# Option A: Prebuilt official Tencent NCNN Android SDK (third_party/ncnn-android/<ABI>/lib/cmake/ncnn)
set(CRUX_NCNN_PREBUILT_DIR "${CRUX_THIRD_PARTY_DIR}/ncnn-android/${ANDROID_ABI}/lib/cmake/ncnn")
if(EXISTS "${CRUX_NCNN_PREBUILT_DIR}/ncnnConfig.cmake")
    set(ncnn_DIR "${CRUX_NCNN_PREBUILT_DIR}")
    find_package(ncnn REQUIRED)
    target_compile_definitions(crux_adas_engine PRIVATE CRUX_HAS_NCNN=1)
    target_link_libraries(crux_adas_engine PRIVATE ncnn)
elseif(EXISTS "${CRUX_THIRD_PARTY_DIR}/ncnn/CMakeLists.txt")
    option(NCNN_BUILD_TOOLS "" OFF)
    option(NCNN_BUILD_EXAMPLES "" OFF)
    option(NCNN_BUILD_BENCHMARK "" OFF)
    add_subdirectory("${CRUX_THIRD_PARTY_DIR}/ncnn" ncnn_build EXCLUDE_FROM_ALL)
    target_compile_definitions(crux_adas_engine PRIVATE CRUX_HAS_NCNN=1)
    target_link_libraries(crux_adas_engine PRIVATE ncnn)
endif()

if(EXISTS "${CRUX_THIRD_PARTY_DIR}/litert/CMakeLists.txt")
    add_subdirectory("${CRUX_THIRD_PARTY_DIR}/litert" litert_build EXCLUDE_FROM_ALL)
    target_compile_definitions(crux_adas_engine PRIVATE CRUX_HAS_LITERT=1)
    target_link_libraries(crux_adas_engine PRIVATE litert)
endif()

if(EXISTS "${CRUX_THIRD_PARTY_DIR}/libuvc/CMakeLists.txt")
    add_subdirectory("${CRUX_THIRD_PARTY_DIR}/libuvc" libuvc_build EXCLUDE_FROM_ALL)
    target_compile_definitions(crux_adas_engine PRIVATE CRUX_HAS_LIBUVC=1)
    target_link_libraries(crux_adas_engine PRIVATE uvc)
endif()

find_library(log-lib log)
find_library(android-lib android)

target_link_libraries(crux_adas_engine
    PRIVATE
    ${log-lib}
    ${android-lib}
)
